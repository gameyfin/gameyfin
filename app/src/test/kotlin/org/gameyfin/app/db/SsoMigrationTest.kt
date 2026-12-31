package org.gameyfin.app.db

import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.gameyfin.app.users.entities.User
import org.gameyfin.app.users.persistence.UserRepository
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.dao.DuplicateKeyException
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.annotation.EnableTransactionManagement

class SsoMigrationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = [UserRepository::class])
    @Import(ApplicationJpaTestConfig::class)
    class MigrationConfig

    @Test
    fun `upgrade marks only existing SSO accounts for issuer migration`() {
        val source = DriverManagerDataSource("jdbc:h2:mem:${UUID.randomUUID()}", "sa", "")
        val jdbc = JdbcTemplate(source)
        val contexts = Contexts()
        val labels = LabelExpression()
        val changelog = "db/changelog/db.changelog-master.yaml"
        Liquibase(changelog, ClassLoaderResourceAccessor(), JdbcConnection(source.connection)).use { migration ->
            val before = migration.listUnrunChangeSets(contexts, labels).indexOfFirst { it.id == "oidc-issuer-subject" }
            check(before > 0)
            migration.update(before, contexts, labels)
            jdbc.update(
                """INSERT INTO users (id, username, email_confirmed, enabled, oidc_provider_id)
                   VALUES (1, 'local', false, true, null), (2, 'linked', false, true, 'sub')"""
            )
            migration.update(1, contexts, labels)
            val issuers = jdbc.queryForList("SELECT oidc_issuer FROM users ORDER BY id", String::class.java)
            assertEquals(listOf(null, "pending-migration"), issuers)
        }
    }

    @Test
    fun `legacy subject is pinned once and cannot follow a provider change`() {
        AnnotationConfigApplicationContext(MigrationConfig::class.java).use { context ->
            val users = context.getBean(UserRepository::class.java)
            val legacy = users.save(User(username = "legacy", email = null,
                oidcIssuer = "pending-migration", oidcProviderId = "sub"))
            assertEquals(1, users.migrateLegacyIssuer("https://original"))
            assertEquals(0, users.migrateLegacyIssuer("https://replacement"))
            assertEquals(legacy.id, users.findByOidcIssuerAndOidcProviderId("https://original", "sub")?.id)
            assertNull(users.findByOidcIssuerAndOidcProviderId("https://replacement", "sub"))
        }
    }

    @Test
    fun `subject is unique within issuer and local users need neither claim`() {
        val jdbc = JdbcTemplate(ApplicationJpaTestConfig().dataSource())
        fun insert(id: Long, issuer: String?, subject: String?) {
            jdbc.update(
                "INSERT INTO users (id, username, email_confirmed, enabled, oidc_issuer, oidc_provider_id) " +
                    "VALUES (?, ?, false, true, ?, ?)", id, "user$id", issuer, subject
            )
        }
        insert(1, null, null)
        insert(2, null, null)
        insert(3, "https://one", "sub")
        insert(4, "https://two", "sub")
        assertFailsWith<DuplicateKeyException> { insert(5, "https://one", "sub") }
    }
}
