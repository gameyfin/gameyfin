package org.gameyfin.app.core.security

import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.gameyfin.app.api.security.ApiCredential
import org.gameyfin.app.api.security.ApiCredentialRepository
import org.gameyfin.app.api.security.CredentialKind
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.MatchUsersBy
import org.gameyfin.app.core.Role
import org.gameyfin.app.core.token.Token
import org.gameyfin.app.core.token.TokenRepository
import org.gameyfin.app.core.token.TokenType
import org.gameyfin.app.users.entities.User
import org.gameyfin.app.users.extensions.toExtendedUserInfoDto
import org.gameyfin.app.users.persistence.UserRepository
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.*

class SsoLinkTest {
    private val users = mockk<UserRepository>()
    private val tokens = mockk<TokenRepository>()
    private val credentials = mockk<ApiCredentialRepository>()
    private val config = mockk<ConfigService>()
    private val service = SsoLinkService(users, tokens, credentials, config)
    private val local = User(7, "alice", "hash", email = "local@example.org", enabled = true, roles = listOf(Role.USER))
    private val pending = PendingSsoLink(7, "hash", "state")

    init {
        every { users.findForUpdate(7) } returns local
    }

    private fun link(request: PendingSsoLink?, username: String = "alice", email: String? = "alice@example.org") =
        service.link(7, request, "https://idp", "subject", username, email, listOf(Role.ADMIN))

    @Test
    fun `proof is bound to the same active account`() {
        assertFalse(link(PendingSsoLink(8, "hash", "state")))
        local.enabled = false
        assertFalse(link(pending))
        every { users.findForUpdate(7) } returns null
        assertFalse(link(pending))
        assertNull(local.oidcProviderId)
    }

    @Test
    fun `identity or profile conflicts leave the local account unchanged`() {
        every { users.findByOidcIssuerAndOidcProviderId("https://idp", "subject") } returns
            User(8, "other", email = null, oidcIssuer = "https://idp", oidcProviderId = "subject")
        assertFalse(link(pending))
        every { users.findByOidcIssuerAndOidcProviderId("https://idp", "subject") } returns null
        every { users.existsByUsername("other") } returns true
        assertFalse(link(pending, username = "other"))
        every { users.existsByEmail("alice@example.org") } returns true
        assertFalse(link(pending))
        assertNull(local.oidcIssuer)
        assertEquals("alice", local.username)
        assertEquals("local@example.org", local.email)
        assertEquals(listOf(Role.USER), local.roles)
        verify { listOf(tokens, credentials) wasNot Called }
    }

    @Test
    fun `link without provider email preserves local address and clears outstanding account tokens`() {
        val reset = Token(type = TokenType.PasswordReset, creator = local)
        val confirmation = Token(type = TokenType.EmailConfirmation, creator = local)
        every { users.findByOidcIssuerAndOidcProviderId("https://idp", "subject") } returns null
        every { users.existsByUsername("renamed") } returns false
        every { tokens.findByCreatorAndType(local, TokenType.PasswordReset) } returns reset
        every { tokens.findByCreatorAndType(local, TokenType.EmailConfirmation) } returns confirmation
        every { tokens.delete(any()) } returns Unit
        val revoked = ApiCredential(kind = CredentialKind.PERSONAL, name = "old", secretDigest = "old",
            owner = local, revokedAt = Instant.EPOCH)
        val serviceKey = ApiCredential(kind = CredentialKind.SERVICE, name = "service", secretDigest = "service")
        every { credentials.findAllByOwnerIdOrderByCreatedAtDesc(7) } returns listOf(revoked, serviceKey)

        assertTrue(link(pending, username = "renamed", email = null))
        assertEquals("renamed", local.username)
        assertEquals("local@example.org", local.email)
        assertFalse(local.emailConfirmed)
        assertEquals(Instant.EPOCH, revoked.revokedAt)
        assertNull(serviceKey.revokedAt)
        verify {
            tokens.delete(reset)
            tokens.delete(confirmation)
        }
    }

    @Test
    fun `expired or changed account cannot be linked`() {
        assertFalse(link(PendingSsoLink(7, "hash", "state", Instant.EPOCH)))
        assertFalse(link(PendingSsoLink(7, "old-hash", "state")))
        local.oidcProviderId = "another-subject"
        assertFalse(link(pending))
        assertEquals("hash", local.password)
        assertEquals(listOf(Role.USER), local.roles)
    }

    @Test
    fun `link preserves password but revokes existing browser and token access`() {
        val auth = LiveUserAuthentication(
            org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                org.springframework.security.core.userdetails.User("alice", "hash", emptyList()), null, emptyList()
            ), local.toExtendedUserInfoDto(), mockk()
        )
        val key = ApiCredential(kind = CredentialKind.PERSONAL, name = "test", secretDigest = "digest", owner = local)
        every { users.findByOidcIssuerAndOidcProviderId("https://idp", "subject") } returns null
        every { users.existsByEmail("alice@example.org") } returns false
        every { tokens.findByCreatorAndType(local, TokenType.PasswordReset) } returns null
        every { tokens.findByCreatorAndType(local, TokenType.EmailConfirmation) } returns null
        every { credentials.findAllByOwnerIdOrderByCreatedAtDesc(7) } returns listOf(key)

        assertTrue(link(pending))
        auth.refresh(local.toExtendedUserInfoDto())
        assertFalse(auth.isAuthenticated)
        assertTrue(auth.authorities.isEmpty())
        assertNotNull(key.revokedAt)
        assertEquals("hash", local.password)
        val fresh = LiveUserAuthentication(
            org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                org.springframework.security.core.userdetails.User("alice", "", emptyList()), null, emptyList()
            ), local.toExtendedUserInfoDto(), mockk()
        )
        fresh.refresh(local.toExtendedUserInfoDto())
        assertTrue(fresh.isAuthenticated)
        assertEquals("https://idp", local.oidcIssuer)
        assertEquals("subject", local.oidcProviderId)
        assertEquals(listOf(Role.ADMIN), local.roles)
        assertFalse(link(pending))
    }

    private fun enableAutomaticLinking(matchBy: MatchUsersBy) {
        every { config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) } returns true
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns matchBy
        every { users.findByOidcIssuerAndOidcProviderId("https://idp", "subject") } returns null
        every { tokens.findByCreatorAndType(local, TokenType.PasswordReset) } returns null
        every { tokens.findByCreatorAndType(local, TokenType.EmailConfirmation) } returns null
        every { credentials.findAllByOwnerIdOrderByCreatedAtDesc(7) } returns emptyList()
    }

    @Test
    fun `automatic linking rechecks configuration and the selected match under lock`() {
        every { config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) } returns false
        assertFalse(link(null))
        enableAutomaticLinking(MatchUsersBy.username)
        assertFalse(link(null, username = "renamed"))
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.email
        assertFalse(link(null, email = null))
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns null
        assertFalse(link(null))
        assertNull(local.oidcProviderId)
    }

    @Test
    fun `automatic username linking allows a different email and retains the password`() {
        enableAutomaticLinking(MatchUsersBy.username)
        every { users.existsByEmail("alice@example.org") } returns false
        assertTrue(link(null))
        assertEquals("hash", local.password)
    }

    @Test
    fun `automatic email linking requires a matching address without confirmation`() {
        enableAutomaticLinking(MatchUsersBy.email)
        assertFalse(link(null))
        local.email = "alice@example.org"
        local.emailConfirmed = false
        assertTrue(link(null))
    }
}
