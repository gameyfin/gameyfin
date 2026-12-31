package org.gameyfin.app.core.security

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.config.MatchUsersBy
import org.gameyfin.app.core.Role
import org.gameyfin.app.users.RoleService
import org.gameyfin.app.users.UserService
import org.gameyfin.app.users.entities.User
import org.gameyfin.app.users.parseEmailAddress
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.hierarchicalroles.RoleHierarchy
import org.springframework.security.access.hierarchicalroles.RoleHierarchyAuthoritiesMapper
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.web.authentication.AuthenticationSuccessHandler
import org.springframework.stereotype.Component

@Component
class SsoAuthenticationSuccessHandler(
    private val userService: UserService,
    private val roleService: RoleService,
    private val config: ConfigService,
    roleHierarchy: RoleHierarchy,
    private val links: SsoLinkService,
) : AuthenticationSuccessHandler {

    private val authoritiesMapper = RoleHierarchyAuthoritiesMapper(roleHierarchy)

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication
    ) {
        try {
            completeSignIn(request, response, authentication)
        } catch (_: DataIntegrityViolationException) {
            rejectSignIn(request, response, "account-conflict")
        } catch (failure: Exception) {
            // Spring saves the OAuth session before invoking this handler.
            clearSession(request)
            throw failure
        }
    }

    private fun completeSignIn(
        request: HttpServletRequest, response: HttpServletResponse, authentication: Authentication
    ) {
        val oidcUser = authentication.principal as OidcUser

        val issuer = oidcUser.idToken.getClaimAsString("iss")
        val subject = oidcUser.subject
        if (issuer.isNullOrBlank() || subject.isNullOrBlank()) return rejectSignIn(request, response, "missing-identity")

        val usernameClaim = config.get(ConfigProperties.SSO.OIDC.UsernameClaim) ?: "preferred_username"
        val resolvedUsername = oidcUser.resolvedUsername(usernameClaim)
        val session = request.getSession(false)
        val pending = session?.getAttribute(PendingSsoLink.KEY) as? PendingSsoLink
        session?.removeAttribute(PendingSsoLink.KEY)
        val matchedUser = userService.findByOidcIssuerAndOidcProviderId(issuer, subject)
        val email = try {
            parseEmailAddress(oidcUser.email)
        } catch (_: IllegalArgumentException) {
            rejectSignIn(request, response, "invalid-email")
            return
        }
        if (matchedUser == null && email == null && userService.emailRequired) {
            rejectSignIn(request, response, "missing-email")
            return
        }

        val grantedAuthorities = roleService.extractGrantedAuthorities(oidcUser.authorities)
        val roles = roleService.authoritiesToRoles(grantedAuthorities).ifEmpty { listOf(Role.USER) }
        if (pending != null) {
            if (pending.state != request.getParameter("state") || pending.expired) {
                return rejectSignIn(request, response, "invalid-request")
            }
            if (matchedUser != null) {
                return rejectSignIn(request, response, "already-linked")
            }
            if (!links.link(pending.userId, pending, issuer, subject, resolvedUsername, email, roles)) {
                return rejectSignIn(request, response, "link-failed")
            }
        } else if (matchedUser != null) {
            matchedUser.username = resolvedUsername
            if (email != null) {
                matchedUser.email = email
                matchedUser.emailConfirmed = true
            }
            matchedUser.roles = roles
            userService.registerOrUpdateUser(matchedUser)
        } else {
            val byName = userService.getByUsername(resolvedUsername)
            val byEmail = email?.let(userService::getByEmail)
            val candidate = when (config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy)) {
                MatchUsersBy.username -> byName
                MatchUsersBy.email -> byEmail
                else -> error("Unknown 'match users by' configuration")
            }
            if (byName == null && byEmail == null) {
                userService.registerOrUpdateUser(User(oidcUser, resolvedUsername, email).apply { this.roles = roles })
            } else if (config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) != true ||
                candidate == null || candidate.oidcProviderId != null ||
                !links.link(candidate.id!!, null, issuer, subject, resolvedUsername, email, roles)
            ) {
                return rejectSignIn(request, response, "account-conflict")
            }
        }

        // Update SecurityContext with expanded authorities through RoleHierarchy
        val mappedAuthorities = authoritiesMapper.mapAuthorities(grantedAuthorities)

        val authPrincipal = authentication.principal
        val authCredentials = authentication.credentials

        if (authPrincipal != null && authCredentials != null) {
            val newAuth = UsernamePasswordAuthenticationToken(authPrincipal, authCredentials, mappedAuthorities)
            SecurityContextHolder.getContext().authentication = newAuth
        }

        // Share the onboarding and validated-destination decision with local login.
        response.sendRedirect("/login/success")
    }

    private fun rejectSignIn(request: HttpServletRequest, response: HttpServletResponse, reason: String) {
        clearSession(request)
        response.sendRedirect("/login/sso-error?reason=$reason")
    }

    private fun clearSession(request: HttpServletRequest) {
        SecurityContextHolder.clearContext()
        request.getSession(false)?.invalidate()
    }
}
