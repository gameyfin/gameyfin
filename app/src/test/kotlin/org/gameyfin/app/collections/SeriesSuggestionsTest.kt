package org.gameyfin.app.collections

import org.gameyfin.app.collections.dto.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class SeriesSuggestionsTest {
    @Test
    fun `official series supports unrelated titles without company overlap`() {
        val games = listOf(
            SeriesGame(1, "An Unexpected Journey", series = setOf("The Adventures")),
            SeriesGame(2, "The Return", series = setOf("The Adventures"))
        )
        val result = SeriesSuggestions.candidates(games).single()
        assertEquals("The Adventures", result.name)
        assertEquals(SmartSuggestionSource.OFFICIAL, result.source)
        assertEquals(SmartField.SERIES, result.rule.rules!!.single().field)
        SmartCollectionRules.validate(result.rule)
    }

    @Test
    fun `sequels require shared company and meaningful prefixes`() {
        fun candidates(vararg titles: String) = SeriesSuggestions.candidates(titles.mapIndexed { i, title ->
            SeriesGame(i.toLong(), title, developers = setOf("Valve"))
        })
        assertEquals("Portal", candidates("Portal", "Portal 2").single().name)
        assertTrue(candidates("Portal", "Portalcraft").isEmpty())
        assertTrue(candidates("The Forest", "The Witness").isEmpty())
        assertTrue(candidates("Portal", "Portal").isEmpty())
        assertTrue(SeriesSuggestions.candidates(listOf(
            SeriesGame(1, "Portal", developers = setOf("Valve")),
            SeriesGame(2, "Portal 2", developers = setOf("Other"))
        )).isEmpty())
        assertEquals("Red Dead", candidates("Red Dead Redemption", "Red Dead Revolver").single().name)
    }

    @Test
    fun `official suggestion uses one series rule even when titles and publishers agree`() {
        val games = listOf(
            SeriesGame(1, "Star Wars Jedi Knight", publishers = setOf("LucasArts"), series = setOf("Star Wars Jedi")),
            SeriesGame(2, "Star Wars Jedi Academy", publishers = setOf("LucasArts"))
        )
        val result = SeriesSuggestions.candidates(games).single()
        assertEquals("Star Wars Jedi", result.name)
        assertEquals(SmartSuggestionSource.OFFICIAL, result.source)
        assertEquals(SmartRule(field = SmartField.SERIES, operator = SmartOperator.EQUALS, value = result.name),
            result.rule.rules!!.single())
        SmartCollectionRules.validate(result.rule)
    }

    @Test
    fun `equivalent child order and text case have the same fingerprint`() {
        val rule = SeriesSuggestions.candidates(listOf(
            SeriesGame(1, "Portal", developers = setOf("Valve")),
            SeriesGame(2, "Portal 2", developers = setOf("Valve"))
        )).single().rule
        val reordered = rule.copy(rules = rule.rules!!.reversed().map {
            if (it.value == null) it else it.copy(value = it.value.uppercase())
        })
        assertEquals(SeriesSuggestions.fingerprint(rule), SeriesSuggestions.fingerprint(reordered))
        val leaf = SmartRule(field = SmartField.SERIES, operator = SmartOperator.EQUALS, value = "Portal")
        assertEquals(SeriesSuggestions.fingerprint(leaf), SeriesSuggestions.fingerprint(
            SmartRule(match = SmartMatch.ALL, rules = listOf(SmartRule(match = SmartMatch.ANY, rules = listOf(leaf))))
        ))
    }

    @Test
    fun `legacy rule JSON and new negation round trip`() {
        val json = tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()
        val legacy = json.readValue("""{"match":"ALL","rules":[{"field":"TITLE","operator":"CONTAINS","value":"Portal"}]}""", SmartRule::class.java)
        SmartCollectionRules.validate(legacy)
        val negated = legacy.copy(match = SmartMatch.NONE)
        assertEquals(negated, json.readValue(json.writeValueAsString(negated), SmartRule::class.java))
        assertFailsWith<IllegalArgumentException> {
            SmartCollectionRules.validate(SmartRule(match = SmartMatch.ALL, rules = listOf(
                SmartRule(field = SmartField.TITLE, operator = SmartOperator.IS_EMPTY)
            )))
        }
    }
}
