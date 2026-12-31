package org.gameyfin.app.core.security

import com.vaadin.flow.spring.security.VaadinSecurityConfigurer
import com.vaadin.hilla.route.RouteUtil
import jakarta.servlet.DispatcherType
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.core.Role
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.core.env.Environment
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.session.SessionRegistry
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler


@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val environment: Environment,
    private val config: ConfigService,
    private val ssoAuthenticationSuccessHandler: SsoAuthenticationSuccessHandler,
    private val sessionRegistry: SessionRegistry,
    private val users: org.gameyfin.app.users.persistence.UserRepository,
    private val roleHierarchy: org.springframework.security.access.hierarchicalroles.RoleHierarchy
) {

    companion object {
        const val SSO_PROVIDER_KEY = "oidc"
        const val LOGIN_URL = "/login"
    }

    @Order(1)
    @Bean
    fun actuatorFilterChain(http: HttpSecurity): SecurityFilterChain {
        http.securityMatcher("/actuator/**")
            .authorizeHttpRequests { auth -> auth.anyRequest().permitAll() }
            .csrf { csrf -> csrf.disable() }
        return http.build()
    }

    @Order(2)
    @Bean
    fun filterChain(http: HttpSecurity, routeUtil: RouteUtil): SecurityFilterChain {
        // Config values are encrypted. Freeze the pre-upgrade issuer before accepting requests.
        // Missing issuer leaves legacy accounts unbound, even if a provider is configured later.
        users.migrateLegacyIssuer(config.get(ConfigProperties.SSO.OIDC.IssuerUrl).orEmpty())
        http.addFilterBefore(
            LiveUserSecurityFilter(users, roleHierarchy),
            org.springframework.security.web.access.intercept.AuthorizationFilter::class.java
        )
        // Apply Vaadin configuration first to properly configure CSRF and request matchers
        if (config.get(ConfigProperties.SSO.OIDC.Enabled) == true) {
            http.with(VaadinSecurityConfigurer.vaadin()) { configurer ->
                // Redirect to SSO provider on logout
                configurer.loginView(LOGIN_URL, config.get(ConfigProperties.SSO.OIDC.LogoutUrl))
            }

            // Use custom success handler to handle user registration
            http.oauth2Login { oauth2Login ->
                oauth2Login.clientRegistrationRepository(registrations)
                oauth2Login.successHandler(ssoAuthenticationSuccessHandler)
            }
            // Prevent unnecessary redirects
            http.logout { logout -> logout.logoutSuccessHandler((HttpStatusReturningLogoutSuccessHandler(HttpStatus.OK))) }

        } else {
            // Use default Vaadin login URLs
            http.with(VaadinSecurityConfigurer.vaadin()) { configurer ->
                configurer.loginView(LOGIN_URL)
            }
        }

        http.logout { logout ->
            logout.addLogoutHandler { _, _, authentication -> (authentication as? LiveUserAuthentication)?.refresh(null) }
        }

        // Both login modes use the same gateway for setup and provider selection.
        http.exceptionHandling { it.authenticationEntryPoint(CustomAuthenticationEntryPoint()) }

        http.authorizeHttpRequests { auth ->
            // A canceled stream can dispatch to /error after the response is committed.
            // Allow container error handling without trying to authorize a second response.
            auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            auth.requestMatchers("/login/success", "/collections/*/manage").authenticated()
                .requestMatchers("/setup/plugins", "/setup/plugins/**")
                .hasAnyAuthority(Role.Names.ADMIN, Role.Names.SUPERADMIN)
            // Set default security policy that permits Hilla internal requests and denies all other
            auth.requestMatchers(routeUtil::isRouteAllowed).permitAll()
                // Gameyfin static resources and public endpoints
                .requestMatchers(
                    LOGIN_URL,
                    "/login/sso-error",
                    "/loginredirect",
                    "/setup",
                    "/reset-password",
                    "/accept-invitation",
                    "/public/**",
                    "/images/**",
                    "/favicon.ico",
                    "/favicon.svg"
                ).permitAll()
                // Restoring a backup is allowed during the initial setup (checked in BackupController)
                .requestMatchers("/backups/setup/**").permitAll()
                // Backup downloads/uploads (admin role is checked in BackupController)
                .requestMatchers("/backups/**").authenticated()
                .requestMatchers("/game-media/**").authenticated()
                .requestMatchers("/game-uploads", "/game-uploads/**").authenticated()
                // Task run log downloads (admin role is checked in TaskRunLogController)
                .requestMatchers("/task-runs/**").authenticated()
                // Client-side SPA routes - these need to pass through to serve index.html
                // Authentication will be handled by Hilla on the client side
                .requestMatchers(
                    "/administration/**",
                    "/settings/**"
                ).permitAll()
                // Dynamic public access for certain endpoints
                .requestMatchers(
                    "/",
                    "/game/**",
                    "/library/**",
                    "/collection/**",
                    "/collections",
                    "/search/**",
                    "/requests/**",
                    "/download/**",
                    "/discover/**"
                ).access(DynamicPublicAccessAuthorizationManager(config))
        }

        http.sessionManagement { sessionManagement ->
            sessionManagement
                .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                .maximumSessions(3)
                .sessionRegistry(sessionRegistry)
        }

        // Not needed since the frontend is served by the backend
        http.cors { cors -> cors.disable() }



        if ("dev" in environment.activeProfiles) {
            http.authorizeHttpRequests { auth -> auth.requestMatchers("/h2-console/**").permitAll() }
        }

        return http.build()
    }

    val registrations by lazy { clientRegistrationRepository() }

    private fun clientRegistrationRepository(): ClientRegistrationRepository {
        val clientRegistration = ClientRegistration.withRegistrationId(SSO_PROVIDER_KEY)
            .clientId(
                config.get(ConfigProperties.SSO.OIDC.ClientId)
                    ?: error("SSO client ID is not configured")
            )
            .clientSecret(config.get(ConfigProperties.SSO.OIDC.ClientSecret))
            .scope(config.get(ConfigProperties.SSO.OIDC.OAuthScopes)?.toList())
            .userNameAttributeName(config.get(ConfigProperties.SSO.OIDC.UsernameClaim))
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .issuerUri(config.get(ConfigProperties.SSO.OIDC.IssuerUrl))
            .authorizationUri(config.get(ConfigProperties.SSO.OIDC.AuthorizeUrl))
            .tokenUri(
                config.get(ConfigProperties.SSO.OIDC.TokenUrl)
                    ?: error("Token URL is not configured")
            )
            .userInfoUri(config.get(ConfigProperties.SSO.OIDC.UserInfoUrl))
            .jwkSetUri(config.get(ConfigProperties.SSO.OIDC.JwksUrl))
            .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
            .build()

        return InMemoryClientRegistrationRepository(clientRegistration)
    }
}
