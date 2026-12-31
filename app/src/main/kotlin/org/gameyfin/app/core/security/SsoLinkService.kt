package org.gameyfin.app.core.security

import org.gameyfin.app.api.security.ApiCredentialRepository
import org.gameyfin.app.api.security.CredentialKind
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.config.MatchUsersBy
import org.gameyfin.app.core.Role
import org.gameyfin.app.core.token.TokenRepository
import org.gameyfin.app.core.token.TokenType
import org.gameyfin.app.users.entities.User
import org.gameyfin.app.users.persistence.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class SsoLinkService(
    private val users: UserRepository,
    private val tokens: TokenRepository,
    private val credentials: ApiCredentialRepository,
    private val config: ConfigService
) {
    @Transactional
    fun link(
        userId: Long, pending: PendingSsoLink?, issuer: String, subject: String,
        username: String, email: String?, roles: List<Role>
    ): Boolean {
        val user = users.findForUpdate(userId) ?: return false
        if (!user.enabled || user.oidcProviderId != null) return false
        if (pending != null) {
            if (pending.userId != userId || pending.passwordHash != user.password || pending.expired) return false
        } else if (!matchesAutomaticLink(user, username, email)) {
            return false
        }

        if (users.findByOidcIssuerAndOidcProviderId(issuer, subject) != null ||
            (username != user.username && users.existsByUsername(username)) ||
            (email != null && email != user.email && users.existsByEmail(email))
        ) return false

        tokens.findByCreatorAndType(user, TokenType.PasswordReset)?.let(tokens::delete)
        tokens.findByCreatorAndType(user, TokenType.EmailConfirmation)?.let(tokens::delete)
        credentials.findAllByOwnerIdOrderByCreatedAtDesc(userId)
            .filter { it.kind == CredentialKind.PERSONAL && it.revokedAt == null }
            .forEach { it.revokedAt = Instant.now() }

        user.oidcIssuer = issuer
        user.oidcProviderId = subject
        user.username = username
        if (email != null) {
            user.email = email
            user.emailConfirmed = true
        }
        user.roles = roles
        return true
    }

    // Recheck the match under the row lock in case the profile changed during sign-in.
    private fun matchesAutomaticLink(user: User, username: String, email: String?): Boolean {
        if (config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) != true) return false
        return when (config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy)) {
            MatchUsersBy.username -> username == user.username
            MatchUsersBy.email -> email != null && email == user.email
            null -> false
        }
    }
}
