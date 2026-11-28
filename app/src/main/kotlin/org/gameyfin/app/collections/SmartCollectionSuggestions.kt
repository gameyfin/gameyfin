package org.gameyfin.app.collections

import org.gameyfin.app.collections.dto.*
import org.gameyfin.app.collections.repositories.CollectionRepository
import org.gameyfin.app.games.repositories.GameRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.Locale

@Service
class SmartCollectionSuggestions(
    private val games: GameRepository,
    private val collections: CollectionRepository,
    private val smartCollections: SmartCollectionService,
    private val json: ObjectMapper
) {
    @Transactional(readOnly = true)
    fun suggestions(): List<SmartCollectionSuggestion> {
        val metadata = games.findSmartSuggestionMetadata().groupBy { it.id }.map { (id, rows) ->
            SeriesGame(id, rows.first().title, rows.mapNotNull { it.developer }.toSet(),
                rows.mapNotNull { it.publisher }.toSet(), rows.mapNotNull { it.series }.toSet())
        }
        val titles = metadata.associate { it.id to it.title }
        val existing = collections.findCuratedSmartRules()
            .map { SeriesSuggestions.fingerprint(json.readValue(it, SmartRule::class.java)) }.toSet()
        return SeriesSuggestions.candidates(metadata).mapNotNull { candidate ->
            if (SeriesSuggestions.fingerprint(candidate.rule) in existing) return@mapNotNull null
            SmartCollectionRules.validate(candidate.rule)
            val matching = smartCollections.matchingIds(candidate.rule)
            val examples = matching.mapNotNull(titles::get).distinctBy(SeriesSuggestions::normalize)
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
            if (examples.size < 2) null else SmartCollectionSuggestion(
                candidate.name, candidate.rule, candidate.source, matching.size, examples.take(3)
            )
        }.sortedWith(compareBy<SmartCollectionSuggestion> { it.source.ordinal }
            .thenByDescending { it.matching }.thenBy { SeriesSuggestions.normalize(it.name) })
    }
}

internal data class SeriesGame(
    val id: Long,
    val title: String,
    val developers: Set<String> = emptySet(),
    val publishers: Set<String> = emptySet(),
    val series: Set<String> = emptySet()
)

internal data class SeriesCandidate(val name: String, val rule: SmartRule, val source: SmartSuggestionSource)

internal object SeriesSuggestions {
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val sequel = Regex("(?:[0-9]+|[ivxlcdm]+)", RegexOption.IGNORE_CASE)
    private val articles = setOf("a", "an", "the")

    fun normalize(value: String): String = SmartCollectionRules.normalizeSeriesName(value)

    fun candidates(games: List<SeriesGame>): List<SeriesCandidate> {
        val official = games.flatMap { it.series }.map(String::trim)
            .filter { normalize(it).isNotEmpty() }.associateBy(::normalize)
        val result = official.values.map { name ->
            SeriesCandidate(name, group(SmartMatch.ALL, listOf(rule(SmartField.SERIES, name))), SmartSuggestionSource.OFFICIAL)
        }
        return result + inferred(games).filter { normalize(it.name) !in official }
    }

    private data class Prefix(val name: String, val company: SmartRule, val games: MutableList<SeriesGame>)

    private fun inferred(games: List<SeriesGame>): List<SeriesCandidate> {
        val prefixes = linkedMapOf<Pair<String, SmartRule>, Prefix>()
        games.forEach { game ->
            val title = game.title.filter { it !in "™©®" }.trim()
            val tokens = words.findAll(title).toList()
            val companies = game.developers.map { rule(SmartField.DEVELOPER, it.trim()) } +
                    game.publishers.map { rule(SmartField.PUBLISHER, it.trim()) }
            tokens.forEach prefix@ { token ->
                val name = title.substring(0, token.range.last + 1)
                if (name.length > 255 || sequel.matches(token.value) || normalize(name) in articles) return@prefix
                companies.filter { !it.value.isNullOrBlank() && it.value.length <= 255 }.forEach { company ->
                    val key = normalize(name) to company.copy(value = normalize(requireNotNull(company.value)))
                    prefixes.getOrPut(key) { Prefix(name, company, mutableListOf()) }.games.add(game)
                }
            }
        }
        val qualifying = prefixes.values.filter { prefix ->
            val titles = prefix.games.map { normalize(it.title) }.distinct()
            titles.size >= 2 && (words.findAll(prefix.name).count() > 1 || titles.any { title ->
                val suffix = title.removePrefix(normalize(prefix.name)).trimStart(' ', ':', '-', '–', '—')
                words.find(suffix)?.value?.let(sequel::matches) == true
            })
        }.sortedByDescending { it.name.length }
        // A longer qualifying prefix owns an identical set of titles for the same company.
        val selected = mutableListOf<Prefix>()
        qualifying.forEach { prefix ->
            val ids = prefix.games.map { it.id }.toSet()
            if (selected.none { it.company == prefix.company && it.games.map { game -> game.id }.toSet() == ids }) {
                selected.add(prefix)
            }
        }
        return selected.groupBy { normalize(it.name) }.values.mapNotNull { entries ->
            val companies = entries.map { it.company }.distinct()
            // Keep generated trees within the editor's existing 50-node limit.
            if (companies.size > 40) return@mapNotNull null
            val name = entries.first().name
            val conditions = listOf(
                SmartRule(field = SmartField.SERIES, operator = SmartOperator.IS_EMPTY),
                rule(SmartField.TITLE, name, SmartOperator.STARTS_WITH_WORD),
                group(SmartMatch.ANY, companies)
            )
            SeriesCandidate(name, group(SmartMatch.ALL, conditions), SmartSuggestionSource.INFERRED)
        }
    }

    private fun rule(field: SmartField, value: String, operator: SmartOperator = SmartOperator.EQUALS) =
        SmartRule(field = field, operator = operator, value = value)

    private fun group(match: SmartMatch, rules: List<SmartRule>) = SmartRule(match = match, rules = rules)

    /** Child order and text case do not change the meaning of the generated rules. */
    fun fingerprint(rule: SmartRule): String = if (rule.match != null) {
        val children = rule.rules.orEmpty().map(::fingerprint).distinct().sorted()
        if (rule.match != SmartMatch.NONE && children.size == 1) children.single()
        else "${rule.match}[${children.joinToString("") { "${it.length}:$it" }}]"
    } else {
        val value = if (rule.field == SmartField.SERIES &&
            rule.operator in setOf(SmartOperator.EQUALS, SmartOperator.NOT_EQUALS)
        ) normalize(rule.value.orEmpty()) else rule.value.orEmpty().trim().lowercase(Locale.ROOT)
        "${rule.field}/${rule.operator}/${value.length}:$value"
    }
}
