package org.gameyfin.app.core.security

import io.mockk.*
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.config.MatchUsersBy
import org.gameyfin.app.core.Role
import org.gameyfin.app.users.RoleService
import org.gameyfin.app.users.UserService
import org.gameyfin.app.users.entities.User
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.security.access.hierarchicalroles.RoleHierarchy
import org.springframework.security.core.Authentication
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.mock.web.MockHttpSession
import kotlin.test.assertEquals

class SsoAuthenticationSuccessHandlerTest {

    private lateinit var userService: UserService
    private lateinit var roleService: RoleService
    private lateinit var config: ConfigService
    private lateinit var roleHierarchy: RoleHierarchy
    private val links = mockk<SsoLinkService>()
    private lateinit var handler: SsoAuthenticationSuccessHandler

    private lateinit var request: HttpServletRequest
    private lateinit var response: HttpServletResponse
    private lateinit var authentication: Authentication
    private lateinit var securityContext: SecurityContext

    @BeforeEach
    fun setup() {
        userService = mockk(relaxed = true)
        roleService = mockk(relaxed = true)
        config = mockk()
        roleHierarchy = mockk(relaxed = true)

        handler = SsoAuthenticationSuccessHandler(userService, roleService, config, roleHierarchy, links)
        every { userService.getByEmail(any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) } returns false

        request = mockk()
        val session = MockHttpSession()
        every { request.getSession(false) } returns session
        every { request.getSession(true) } returns session
        response = mockk(relaxed = true)
        authentication = mockk()
        securityContext = mockk(relaxed = true)

        mockkStatic(SecurityContextHolder::class)
        every { SecurityContextHolder.getContext() } returns securityContext

        // Default: no continue parameter → redirect to "/"
        every { request.getParameter("continue") } returns null

        // Default role resolution
        every { roleService.extractGrantedAuthorities(any()) } returns emptyList()
        every { roleService.authoritiesToRoles(any()) } returns listOf(Role.USER)
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
        clearAllMocks()
    }

    // ── helper to build a minimal OidcUser mock ───────────────────────────────

    private fun oidcUser(
        subject: String = "sub-1",
        preferredUsername: String? = "alice",
        email: String = "alice@example.com",
        extraClaims: Map<String, String?> = emptyMap()
    ): OidcUser = mockk {
        every { idToken.getClaimAsString("iss") } returns "https://idp"
        every { this@mockk.subject } returns subject
        every { getClaim<String>("preferred_username") } returns preferredUsername
        every { getClaim<String>("name") } returns null
        every { getClaim<String>("email") } returns email
        extraClaims.forEach { (key, value) -> every { getClaim<String>(key) } returns value }
        every { authorities } returns emptyList()
        every { this@mockk.email } returns email
    }

    // ── Username resolution: configured attribute ─────────────────────────────

    @Test
    fun `uses configured username attribute when claim is present`() {
        val oidcUser = mockk<OidcUser> {
            every { idToken.getClaimAsString("iss") } returns "https://idp"
            every { subject } returns "sub-1"
            every { getClaim<String>("upn") } returns "alice@corp"
            every { getClaim<String>("preferred_username") } returns "fallback"
            every { getClaim<String>("name") } returns null
            every { getClaim<String>("email") } returns "alice@example.com"
            every { authorities } returns emptyList()
            every { email } returns "alice@example.com"
        }

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "upn"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns null
        every { userService.getByUsername("alice@corp") } returns null
        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals("alice@corp", savedSlot.captured.username)
    }

    @Test
    fun `falls back to preferred_username when configured attribute is absent`() {
        val oidcUser = mockk<OidcUser> {
            every { idToken.getClaimAsString("iss") } returns "https://idp"
            every { subject } returns "sub-2"
            every { getClaim<String>("upn") } returns null
            every { getClaim<String>("preferred_username") } returns "alice"
            every { getClaim<String>("name") } returns null
            every { getClaim<String>("email") } returns "alice@example.com"
            every { authorities } returns emptyList()
            every { email } returns "alice@example.com"
        }

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "upn"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-2") } returns null
        every { userService.getByUsername("alice") } returns null
        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals("alice", savedSlot.captured.username)
    }

    @Test
    fun `falls back to sub when all claims are absent`() {
        val oidcUser = mockk<OidcUser> {
            every { idToken.getClaimAsString("iss") } returns "https://idp"
            every { subject } returns "sub-99"
            every { getClaim<String>(any()) } returns null
            every { authorities } returns emptyList()
            every { email } returns "sub99@example.com"
        }

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-99") } returns null
        every { userService.getByUsername("sub-99") } returns null
        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals("sub-99", savedSlot.captured.username)
    }

    @Test
    fun `uses preferred_username fallback when UsernameAttribute config is null`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns null
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns null
        every { userService.getByUsername("alice") } returns null
        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals("alice", savedSlot.captured.username)
    }

    // ── New user registration ─────────────────────────────────────────────────

    @Test
    fun `registers new user when not found by provider ID or username`() {
        val oidcUser = oidcUser(subject = "sub-new", preferredUsername = "newuser")

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-new") } returns null
        every { userService.getByUsername("newuser") } returns null
        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify(exactly = 1) { userService.registerOrUpdateUser(any()) }
        assertEquals("newuser", savedSlot.captured.username)
        assertEquals("sub-new", savedSlot.captured.oidcProviderId)
        assertEquals("https://idp", savedSlot.captured.oidcIssuer)
    }

    @Test
    fun `registers new user when not found by provider ID or email`() {
        val oidcUser = oidcUser(subject = "sub-new2", preferredUsername = "newuser2", email = "new@example.com")

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.email
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-new2") } returns null
        every { userService.getByEmail("new@example.com") } returns null
        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals("newuser2", savedSlot.captured.username)
    }

    // ── Existing user update ──────────────────────────────────────────────────

    @Test
    fun `updates existing user found by provider ID with resolved username`() {
        val oidcUser =
            oidcUser(subject = "sub-existing", preferredUsername = "updated-name", email = "updated@example.com")
        val existingUser = User(
            id = 1L,
            username = "old-name",
            email = "old@example.com",
            oidcProviderId = "sub-existing",
            enabled = true
        )

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-existing") } returns existingUser
        every { userService.registerOrUpdateUser(existingUser) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals("updated-name", existingUser.username)
        assertEquals("updated@example.com", existingUser.email)
        assertEquals(true, existingUser.emailConfirmed)
        assertEquals("sub-existing", existingUser.oidcProviderId)
    }

    @Test
    fun `links and updates existing user found by username match`() {
        val oidcUser = oidcUser(subject = "sub-link", preferredUsername = "existinguser")
        val existingUser = User(
            id = 2L,
            username = "existinguser",
            email = "existing@example.com",
            enabled = true
        )

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-link") } returns null
        every { userService.getByUsername("existinguser") } returns existingUser
        every { config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) } returns true
        val subject = oidcUser.subject!!
        every { links.link(existingUser.id!!, null, "https://idp", subject, any(), any(), any()) } returns true

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { links.link(existingUser.id!!, null, "https://idp", subject, any(), any(), any()) }
    }

    @Test
    fun `links and updates existing user found by email match`() {
        val oidcUser =
            oidcUser(subject = "sub-email-link", preferredUsername = "renamed", email = "matched@example.com")
        val existingUser = User(
            id = 3L,
            username = "oldusername",
            email = "matched@example.com",
            enabled = true
        )

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.email
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-email-link") } returns null
        every { userService.getByEmail("matched@example.com") } returns existingUser
        every { config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) } returns true
        val subject = oidcUser.subject!!
        every { links.link(existingUser.id!!, null, "https://idp", subject, any(), any(), any()) } returns true

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { links.link(existingUser.id!!, null, "https://idp", subject, any(), any(), any()) }
    }

    // ── Role assignment ───────────────────────────────────────────────────────

    @Test
    fun `assigns USER role when no roles extracted from SSO`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { roleService.extractGrantedAuthorities(any()) } returns emptyList()
        every { roleService.authoritiesToRoles(any()) } returns emptyList() // empty → should default to USER

        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals(listOf(Role.USER), savedSlot.captured.roles)
    }

    @Test
    fun `assigns ADMIN role when SSO provides it`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        val adminAuthority = SimpleGrantedAuthority(Role.Names.ADMIN)
        every { roleService.extractGrantedAuthorities(any()) } returns listOf(adminAuthority)
        every { roleService.authoritiesToRoles(listOf(adminAuthority)) } returns listOf(Role.ADMIN)

        val savedSlot = slot<User>()
        every { userService.registerOrUpdateUser(capture(savedSlot)) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals(listOf(Role.ADMIN), savedSlot.captured.roles)
    }

    // ── Redirect behaviour ────────────────────────────────────────────────────

    @Test
    fun `redirects through shared login success when no continue parameter`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null
        every { request.getParameter("continue") } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { userService.registerOrUpdateUser(any()) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { response.sendRedirect("/login/success") }
    }

    @Test
    fun `retains session destination for shared login success after OIDC callback`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null
        LoginReturnUrl.save(request, "/collection/games")

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { userService.registerOrUpdateUser(any()) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { response.sendRedirect("/login/success") }
        assertEquals("/collection/games", LoginReturnUrl.consume(request))
    }

    @Test
    fun `ignores continue URL that does not start with slash`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null
        every { request.getParameter("continue") } returns "https://evil.example.com"

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { userService.registerOrUpdateUser(any()) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { response.sendRedirect("/login/success") }
    }

    // ── Unknown MatchExistingUsersBy ──────────────────────────────────────────

    @Test
    fun `throws when MatchExistingUsersBy has unknown value`() {
        val oidcUser = oidcUser()

        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns null
        every { authentication.principal } returns oidcUser
        every { authentication.credentials } returns null

        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null

        assertThrows<IllegalStateException> {
            handler.onAuthenticationSuccess(request, response, authentication)
        }
    }

    // ── Additional error / branch coverage ────────────────────────────────────

    private fun userWithoutEmail(subject: String? = "sub-1"): OidcUser = mockk {
        every { idToken.getClaimAsString("iss") } returns "https://idp"
        every { this@mockk.subject } returns subject
        every { getClaim<String>("preferred_username") } returns "alice"
        every { getClaim<String>("name") } returns null
        every { getClaim<String>("email") } returns null
        every { authorities } returns emptyList()
        every { email } returns null
    }

    @Test
    fun `rejects OIDC user without a subject`() {
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { authentication.principal } returns userWithoutEmail(subject = null)

        handler.onAuthenticationSuccess(request, response, authentication)
        verify { response.sendRedirect("/login/sso-error?reason=missing-identity") }
    }

    @Test
    fun `rejects unlinked OIDC user without email when required`() {
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { userService.emailRequired } returns true
        every { authentication.principal } returns userWithoutEmail()
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { response.sendRedirect("/login/sso-error?reason=missing-email") }
        verify(exactly = 0) { userService.registerOrUpdateUser(any()) }
    }

    @Test
    fun `registers OIDC user without email and skips matching by email in optional mode`() {
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.email
        every { userService.emailRequired } returns false
        every { authentication.principal } returns userWithoutEmail()
        every { authentication.credentials } returns null
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        val saved = slot<User>()
        every { userService.registerOrUpdateUser(capture(saved)) } answers { firstArg() }

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals(null, saved.captured.email)
        assertEquals(false, saved.captured.emailConfirmed)
        verify(exactly = 0) { userService.getByEmail(any()) }
    }

    @Test
    fun `linked OIDC user keeps access without an email claim and keeps their stored address`() {
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { userService.emailRequired } returns true
        every { authentication.principal } returns userWithoutEmail()
        every { authentication.credentials } returns null
        val linked = User(username = "alice", email = null, oidcProviderId = "sub-1")
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns linked
        every { userService.registerOrUpdateUser(linked) } returns linked

        handler.onAuthenticationSuccess(request, response, authentication)
        assertEquals(null, linked.email)
        assertEquals(false, linked.emailConfirmed)

        linked.email = "alice@example.com"
        linked.emailConfirmed = true
        handler.onAuthenticationSuccess(request, response, authentication)
        assertEquals("alice@example.com", linked.email)
        assertEquals(true, linked.emailConfirmed)
        verify(exactly = 2) { response.sendRedirect("/login/success") }
    }

    @Test
    fun `updates security context when principal and credentials are present`() {
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser()
        every { authentication.credentials } returns "credentials"
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { userService.registerOrUpdateUser(any()) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { securityContext.authentication = any() }
    }

    @Test
    fun `redirects through shared login success when continue parameter is blank`() {
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { authentication.principal } returns oidcUser()
        every { authentication.credentials } returns null
        every { request.getParameter("continue") } returns "  "
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", any()) } returns null
        every { userService.getByUsername(any()) } returns null
        every { userService.registerOrUpdateUser(any()) } returns mockk(relaxed = true)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { response.sendRedirect("/login/success") }
    }

    @Test
    fun `local match cannot inherit SSO roles by default`() {
        val local = User(7, "alice", "hash", email = "alice@example.com", enabled = true)
        val principal = oidcUser()
        every { authentication.principal } returns principal
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.username
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns null
        every { userService.getByUsername("alice") } returns local
        every { roleService.authoritiesToRoles(any()) } returns listOf(Role.ADMIN)

        handler.onAuthenticationSuccess(request, response, authentication)

        verify { response.sendRedirect("/login/sso-error?reason=account-conflict") }
        verify { links wasNot Called }
        verify(exactly = 0) { userService.registerOrUpdateUser(any()) }
        assertEquals(null, local.oidcProviderId)
    }

    @Test
    fun `profile link is bound to the initiating state`() {
        val principal = oidcUser()
        every { authentication.principal } returns principal
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns null
        every { request.getParameter("state") } returns "other"
        request.getSession(true)!!.setAttribute(PendingSsoLink.KEY, PendingSsoLink(7, "hash", "state"))
        handler.onAuthenticationSuccess(request, response, authentication)
        verify { response.sendRedirect("/login/sso-error?reason=invalid-request") }
        verify { links wasNot Called }
        verify(exactly = 0) { userService.registerOrUpdateUser(any()) }
    }

    @Test
    fun `profile link uses authenticated local id even with different provider name`() {
        val principal = oidcUser()
        val pending = PendingSsoLink(7, "hash", "state")
        every { authentication.principal } returns principal
        every { authentication.credentials } returns null
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns null
        every { request.getParameter("state") } returns pending.state
        val session = request.getSession(true)!!
        session.setAttribute(PendingSsoLink.KEY, pending)
        every { links.link(7, pending, "https://idp", "sub-1", "alice", "alice@example.com", listOf(Role.USER)) } returns true

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals(null, session.getAttribute(PendingSsoLink.KEY))
        verify { response.sendRedirect("/login/success") }
        verify(exactly = 0) { userService.registerOrUpdateUser(any()) }
    }

    @Test
    fun `already linked identity clears the session and shows the conflict page`() {
        val principal = oidcUser()
        val existing = User(8, "existing", email = null, oidcIssuer = "https://idp", oidcProviderId = "sub-1")
        every { authentication.principal } returns principal
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns existing
        every { request.getParameter("state") } returns "state"
        val session = request.getSession(true) as MockHttpSession
        session.setAttribute(PendingSsoLink.KEY, PendingSsoLink(7, "hash", "state"))

        handler.onAuthenticationSuccess(request, response, authentication)

        assertEquals(true, session.isInvalid)
        verify { response.sendRedirect("/login/sso-error?reason=already-linked") }
        verify { links wasNot Called }
        verify(exactly = 0) { userService.registerOrUpdateUser(any()) }
    }

    @Test
    fun `automatic linking accepts an unverified provider email`() {
        val local = User(7, "alice", "hash", email = "alice@example.com", emailConfirmed = true, enabled = true)
        val principal = oidcUser()
        every { principal.emailVerified } returns false
        every { authentication.principal } returns principal
        every { config.get(ConfigProperties.SSO.OIDC.UsernameClaim) } returns "preferred_username"
        every { config.get(ConfigProperties.SSO.OIDC.MatchExistingUsersBy) } returns MatchUsersBy.email
        every { config.get(ConfigProperties.SSO.OIDC.AutomaticLinking) } returns true
        every { userService.findByOidcIssuerAndOidcProviderId("https://idp", "sub-1") } returns null
        every { userService.getByEmail("alice@example.com") } returns local
        every { authentication.credentials } returns null
        every { links.link(7, null, "https://idp", "sub-1", "alice", "alice@example.com", any()) } returns true
        handler.onAuthenticationSuccess(request, response, authentication)
        verify { links.link(7, null, "https://idp", "sub-1", "alice", "alice@example.com", any()) }
    }
}
