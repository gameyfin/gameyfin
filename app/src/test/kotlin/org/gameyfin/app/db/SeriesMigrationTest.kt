package org.gameyfin.app.db

import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.util.UUID
import kotlin.test.*

class SeriesMigrationTest {
    @Test
    fun `series upgrade and rollback preserve existing games`() {
        val source = DriverManagerDataSource("jdbc:h2:mem:series-${UUID.randomUUID()};DB_CLOSE_DELAY=-1", "sa", "")
        val jdbc = JdbcTemplate(source)
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(source.connection))
        Liquibase("db/changelog/db.changelog-master.yaml", ClassLoaderResourceAccessor(), database).use { liquibase ->
            val contexts = Contexts()
            val labels = LabelExpression()
            val beforeSeries = liquibase.listUnrunChangeSets(contexts, labels).indexOfFirst { it.id == "2.8.0-game-series" }
            assertTrue(beforeSeries > 0)
            liquibase.update(beforeSeries, contexts, labels)
            jdbc.update("INSERT INTO GAME (ID, TITLE, CREATED_AT, UPDATED_AT) VALUES (1, 'Existing game', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)")
            liquibase.update(1, contexts, labels)
            assertEquals("Existing game", jdbc.queryForObject("SELECT TITLE FROM GAME WHERE ID = 1", String::class.java))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM GAME_SERIES", Int::class.java))
            jdbc.update("INSERT INTO GAME_SERIES (GAME_ID, SERIES) VALUES (1, 'A series')")
            liquibase.rollback(1, contexts, labels)
            assertEquals("Existing game", jdbc.queryForObject("SELECT TITLE FROM GAME WHERE ID = 1", String::class.java))
            liquibase.update(1, contexts, labels)
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM GAME_SERIES", Int::class.java))
        }
    }
}
