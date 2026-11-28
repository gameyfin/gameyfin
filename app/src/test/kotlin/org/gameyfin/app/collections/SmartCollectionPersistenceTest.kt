package org.gameyfin.app.collections

import io.mockk.mockk
import jakarta.persistence.EntityManager
import liquibase.integration.spring.SpringLiquibase
import org.gameyfin.app.collections.dto.*
import org.gameyfin.app.collections.entities.Collection
import org.gameyfin.app.collections.repositories.CollectionRepository
import org.gameyfin.app.core.sync.EntityChange
import org.gameyfin.app.games.CompanyScanRecord
import org.gameyfin.app.games.dto.GameField
import org.gameyfin.app.games.entities.*
import org.gameyfin.app.games.repositories.GameRepository
import org.gameyfin.app.libraries.entities.Library
import org.gameyfin.pluginapi.gamemetadata.Genre
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.TestInstance
import org.springframework.core.io.DefaultResourceLoader
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory
import com.zaxxer.hikari.HikariDataSource
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.SharedEntityManagerCreator
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypesScanner
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SmartCollectionPersistenceTest {
    private lateinit var source: HikariDataSource
    private lateinit var factory: LocalContainerEntityManagerFactoryBean
    private lateinit var em: EntityManager
    private lateinit var transaction: TransactionTemplate
    private lateinit var games: GameRepository
    private lateinit var collections: CollectionRepository
    private lateinit var smart: SmartCollectionService
    private lateinit var suggestions: SmartCollectionSuggestions
    private var portal = 0L
    private var sequel = 0L
    private var unrelated = 0L
    private var missing = 0L

    @BeforeAll
    fun setup() {
        source = HikariDataSource().apply {
            jdbcUrl = "jdbc:h2:mem:smart-${UUID.randomUUID()};DB_CLOSE_DELAY=-1"
            username = "sa"
            password = ""
            maximumPoolSize = 2
        }
        SpringLiquibase().apply {
            dataSource = source
            changeLog = "classpath:/db/changelog/db.changelog-master.yaml"
            resourceLoader = DefaultResourceLoader()
            afterPropertiesSet()
        }
        factory = LocalContainerEntityManagerFactoryBean().apply {
            setDataSource(source)
            val classes = PersistenceManagedTypesScanner(DefaultResourceLoader()).scan("org.gameyfin.app")
                .managedClassNames.filterNot { it == CompanyScanRecord::class.java.name }
            setManagedTypes(PersistenceManagedTypes.of(classes, emptyList()))
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(mapOf(
                "hibernate.hbm2ddl.auto" to "validate",
                "hibernate.implicit_naming_strategy" to "org.springframework.boot.hibernate.SpringImplicitNamingStrategy",
                "hibernate.physical_naming_strategy" to "org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl"
            ))
            afterPropertiesSet()
        }
        val emf = factory.`object`!!
        val manager = JpaTransactionManager(emf)
        transaction = TransactionTemplate(manager)
        em = SharedEntityManagerCreator.createSharedEntityManager(emf)
        val repositories = JpaRepositoryFactory(em)
        games = repositories.getRepository(GameRepository::class.java)
        collections = repositories.getRepository(CollectionRepository::class.java)
        smart = SmartCollectionService(collections, games, mockk(), em, tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build(), manager)
        suggestions = SmartCollectionSuggestions(games, collections, smart, tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build())
        transaction.executeWithoutResult {
            val library = Library(name = "Test")
            em.persist(library)
            val nintendo = Company(name = "Nintendo", type = CompanyType.PUBLISHER).also(em::persist)
            val sega = Company(name = "Sega", type = CompanyType.PUBLISHER).also(em::persist)
            fun game(title: String?, publishers: List<Company>, series: List<String> = emptyList()): Long {
                val game = Game(Path.of("/games/${UUID.randomUUID()}"), library).apply {
                    this.title = title
                    this.publishers = publishers.toMutableList()
                    this.series = series
                }
                em.persist(game)
                return game.id!!
            }
            portal = game("Portal", listOf(nintendo, sega), listOf("Portal"))
            sequel = game("Portal 2", listOf(nintendo))
            unrelated = game("Portalcraft", listOf(sega))
            missing = game(null, emptyList())
            em.find(Game::class.java, portal).apply { keywords = listOf("100%_fun"); genres = listOf(Genre.ACTION) }
        }
    }

    @AfterAll
    fun cleanup() {
        factory.destroy()
        source.close()
    }

    private fun condition(field: SmartField, operator: SmartOperator, value: String? = null) =
        SmartRule(field = field, operator = operator, value = value)

    private fun group(vararg rules: SmartRule, match: SmartMatch = SmartMatch.ALL) =
        SmartRule(match = match, rules = rules.toList())

    private fun ids(rule: SmartRule): Set<Long> {
        SmartCollectionRules.validate(rule)
        return smart.matchingIds(rule)
    }

    @Test
    fun `negation excludes entire multivalued fields and includes missing values`() = transaction.executeWithoutResult {
        assertEquals(setOf(unrelated, missing), ids(group(condition(SmartField.PUBLISHER, SmartOperator.NOT_EQUALS, "Nintendo"))))
        assertEquals(setOf(unrelated, missing), ids(group(condition(SmartField.PUBLISHER, SmartOperator.NOT_CONTAINS, "nint"))))
        assertEquals(setOf(unrelated, missing), ids(group(condition(SmartField.PUBLISHER, SmartOperator.NOT_STARTS_WITH, "Nin"))))
        assertEquals(setOf(unrelated, missing), ids(group(condition(SmartField.TITLE, SmartOperator.NOT_STARTS_WITH_WORD, "Portal"))))
        assertEquals(setOf(missing), ids(group(condition(SmartField.TITLE, SmartOperator.NOT_STARTS_WITH, "Portal"))))
        assertEquals(setOf(sequel, unrelated, missing), ids(group(condition(SmartField.GENRE, SmartOperator.NOT_EQUALS, "ACTION"))))
        assertEquals(setOf(sequel, unrelated, missing), ids(group(condition(SmartField.KEYWORD, SmartOperator.NOT_CONTAINS, "%_"))))
        assertEquals(setOf(portal), ids(group(condition(SmartField.KEYWORD, SmartOperator.CONTAINS, "%_"))))
        assertEquals(setOf(sequel, unrelated, missing), ids(group(condition(SmartField.SERIES, SmartOperator.IS_EMPTY))))
        assertEquals(setOf(missing), ids(group(
            group(condition(SmartField.PUBLISHER, SmartOperator.EQUALS, "Sega"),
                condition(SmartField.PUBLISHER, SmartOperator.EQUALS, "Nintendo"), match = SmartMatch.ANY),
            match = SmartMatch.NONE
        )))
    }

    @Test
    fun `official series retain trademark spelling variants`() = transaction.executeWithoutResult { status ->
        em.find(Game::class.java, portal).series = listOf("Portal™")
        em.find(Game::class.java, sequel).series = listOf("Portal")
        em.flush()
        assertEquals(2, suggestions.suggestions().single().matching)
        status.setRollbackOnly()
    }

    @Test
    fun `suggestions share the saved matcher and reconcile metadata changes`() {
        var collectionId = 0L
        transaction.executeWithoutResult {
            assertTrue(suggestions.suggestions().isEmpty(), "An untagged sequel cannot qualify an official suggestion")
            em.find(Game::class.java, sequel).series = listOf("Portal")
            em.flush()
            val suggestion = suggestions.suggestions().single()
            assertEquals("Portal", suggestion.name)
            assertEquals(SmartSuggestionSource.OFFICIAL, suggestion.source)
            assertEquals(condition(SmartField.SERIES, SmartOperator.EQUALS, "Portal"), suggestion.rule.rules!!.single())
            assertEquals(2, suggestion.matching)
            assertEquals(listOf("Portal", "Portal 2"), suggestion.examples)
            val collection = Collection(name = "Portal series").also(em::persist)
            smart.enable(collection, suggestion.rule)
            assertEquals(setOf(portal, sequel), collection.games.map { it.id }.toSet())
            collectionId = collection.id!!
            em.flush()
            assertTrue(suggestions.suggestions().isEmpty(), "Equivalent curated rules must be suppressed")
        }
        transaction.executeWithoutResult {
            em.find(Game::class.java, sequel).series = listOf("Different official series")
        }
        smart.reconcileGameChanges(mapOf(sequel to EntityChange<GameField>().apply { fields.add(GameField.SERIES) }), emptySet())
        transaction.executeWithoutResult {
            assertEquals(setOf(portal), collections.findById(collectionId).get().games.map { it.id }.toSet())
            em.remove(collections.findById(collectionId).get())
            em.find(Game::class.java, sequel).series = emptyList()
        }
    }
}
