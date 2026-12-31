package org.gameyfin.app.core.security

import io.mockk.every
import io.mockk.mockk
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.users.entities.User
import org.gameyfin.app.users.extensions.toExtendedUserInfoDto
import org.gameyfin.app.users.persistence.UserRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import java.util.Optional
import kotlin.test.*

class SsoLinkEndpointTest {
    private val users = mockk<UserRepository>()
    private val passwords = mockk<PasswordEncoder>()
    private val security = mockk<SecurityConfig>()
    private val config = mockk<ConfigService>()
    private val request = MockHttpServletRequest("POST", "/connect/SsoLinkEndpoint/start")
    private val response = MockHttpServletResponse()
    private val endpoint = SsoLinkEndpoint(security, config, users, passwords, request, response)

    init {
        val user = User(7, "alice", "hash", email = null, enabled = true)
        val principal = org.springframework.security.core.userdetails.User("alice", "hash", emptyList())
        SecurityContextHolder.getContext().authentication = LiveUserAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, emptyList()),
            user.toExtendedUserInfoDto(), mockk()
        )
        every { users.findById(7) } returns Optional.of(user)
        every { config.get(ConfigProperties.SSO.OIDC.Enabled) } returns true
    }

    @AfterEach
    fun cleanup() = SecurityContextHolder.clearContext()

    @Test
    fun `wrong local password never starts authorization`() {
        every { passwords.matches("wrong", "hash") } returns false
        assertNull(endpoint.start("wrong"))
        assertNull(request.getSession(false)?.getAttribute(PendingSsoLink.KEY))
    }

    @Test
    fun `local proof starts fresh login with Spring authorization state`() {
        val registration = ClientRegistration.withRegistrationId("oidc")
            .clientId("client").clientSecret("secret").scope("openid")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .authorizationUri("https://idp/auth").tokenUri("https://idp/token")
            .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}").build()
        every { security.registrations } returns InMemoryClientRegistrationRepository(registration)
        every { passwords.matches("correct", "hash") } returns true
        val url = assertNotNull(endpoint.start("correct"))
        val pending = request.session.getAttribute(PendingSsoLink.KEY) as PendingSsoLink
        assertEquals(7, pending.userId)
        assertContains(url, "prompt=login")
        request.setParameter("state", pending.state)
        val stored = HttpSessionOAuth2AuthorizationRequestRepository().removeAuthorizationRequest(request, response)
        assertEquals(pending.state, stored?.state)
        assertEquals("http://localhost/login/oauth2/code/oidc", stored?.redirectUri)
    }
}
