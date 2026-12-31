package org.gameyfin.app.core.security

import com.vaadin.hilla.Endpoint
import jakarta.annotation.security.PermitAll
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.users.persistence.UserRepository
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository
import java.time.Instant

class PendingSsoLink(
    val userId: Long,
    val passwordHash: String,
    val state: String,
    val expires: Instant = Instant.now().plusSeconds(300)
) {
    val expired: Boolean get() = !Instant.now().isBefore(expires)

    companion object {
        const val KEY = "gameyfin.sso.pendingLink"
    }
}

@Endpoint
class SsoLinkEndpoint(
    private val security: SecurityConfig,
    private val config: ConfigService,
    private val users: UserRepository,
    private val passwords: PasswordEncoder,
    private val request: HttpServletRequest,
    private val response: HttpServletResponse
) {
    @PermitAll
    fun enabled() = config.get(ConfigProperties.SSO.OIDC.Enabled) == true

    @PermitAll
    fun start(password: String): String? {
        val auth = getCurrentAuth() as? LiveUserAuthentication
        if (!enabled() || auth?.isAuthenticated != true || auth.sessionPrincipal !is UserDetails) {
            return null
        }
        val user = users.findById(auth.userId).orElse(null) ?: return null
        val hash = user.password ?: return null
        if (!user.enabled || user.oidcProviderId != null || password.isBlank() || !passwords.matches(password, hash)) {
            return null
        }

        val resolver = DefaultOAuth2AuthorizationRequestResolver(security.registrations, "/oauth2/authorization")
        resolver.setAuthorizationRequestCustomizer { builder ->
            builder.additionalParameters { it["prompt"] = "login" }
        }
        val authorization = resolver.resolve(request, SecurityConfig.SSO_PROVIDER_KEY) ?: return null
        HttpSessionOAuth2AuthorizationRequestRepository().saveAuthorizationRequest(authorization, request, response)
        request.session.setAttribute(PendingSsoLink.KEY, PendingSsoLink(auth.userId, hash, requireNotNull(authorization.state)))
        return authorization.authorizationRequestUri
    }
}
