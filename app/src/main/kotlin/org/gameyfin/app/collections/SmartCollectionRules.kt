package org.gameyfin.app.collections

import jakarta.persistence.criteria.CriteriaBuilder
import jakarta.persistence.criteria.CriteriaQuery
import jakarta.persistence.criteria.Expression
import jakarta.persistence.criteria.Predicate
import jakarta.persistence.criteria.Root
import org.gameyfin.app.collections.dto.SmartField
import org.gameyfin.app.collections.dto.SmartMatch
import org.gameyfin.app.collections.dto.SmartOperator
import org.gameyfin.app.collections.dto.SmartRule
import org.gameyfin.app.games.dto.GameField
import org.gameyfin.app.games.entities.Company
import org.gameyfin.app.games.entities.Game
import org.gameyfin.pluginapi.gamemetadata.Genre
import org.gameyfin.pluginapi.gamemetadata.Platform
import org.gameyfin.pluginapi.gamemetadata.Theme
import org.springframework.data.jpa.domain.Specification
import java.util.*

internal object SmartCollectionRules {
    private const val SERIES_MARKS = "™©®"

    fun normalizeSeriesName(value: String): String =
        value.filter { it !in SERIES_MARKS }.trim().lowercase(Locale.ROOT)

    fun validate(root: SmartRule) {
        var count = 0
        fun validate(rule: SmartRule, depth: Int) {
            require(depth <= 5 && ++count <= 50) { "Use at most 50 rules and groups, up to five levels deep" }
            if (rule.match != null) {
                require(rule.field == null && rule.operator == null && rule.value == null) { "Invalid rule group" }
                val children = rule.rules.orEmpty()
                require(children.isNotEmpty()) { "Add at least one rule to each group" }
                children.forEach { validate(it, depth + 1) }
                return
            }

            val field = requireNotNull(rule.field) { "Choose a rule field" }
            val operator = requireNotNull(rule.operator) { "Choose a rule operator" }
            val input = rule.value.orEmpty()
            if (operator == SmartOperator.IS_EMPTY) {
                require(field == SmartField.SERIES && rule.rules == null && rule.value == null) {
                    "Is empty supports only series and takes no value"
                }
                return
            }
            require(rule.rules == null && input.length <= 255 && input.isNotBlank()) {
                "Enter a rule value of 1–255 characters"
            }
            val value = input.trim()
            when (field) {
                SmartField.TITLE, SmartField.DEVELOPER, SmartField.PUBLISHER, SmartField.KEYWORD,
                SmartField.SERIES -> Unit
                else -> {
                    require(operator == SmartOperator.EQUALS || operator == SmartOperator.NOT_EQUALS) {
                        "This field supports only equals and does not equal"
                    }
                    when (field) {
                        SmartField.GENRE -> enumValueOf<Genre>(value)
                        SmartField.THEME -> enumValueOf<Theme>(value)
                        SmartField.PLATFORM -> enumValueOf<Platform>(value)
                        SmartField.LIBRARY -> require((value.toLongOrNull() ?: 0) > 0) { "Choose a library" }
                    }
                }
            }
        }
        require(root.match != null) { "Rules must start with a group" }
        validate(root, 1)
    }

    private val fieldMappings = mapOf(
        SmartField.TITLE to GameField.TITLE,
        SmartField.DEVELOPER to GameField.DEVELOPERS,
        SmartField.PUBLISHER to GameField.PUBLISHERS,
        SmartField.GENRE to GameField.GENRES,
        SmartField.THEME to GameField.THEMES,
        SmartField.KEYWORD to GameField.KEYWORDS,
        SmartField.SERIES to GameField.SERIES,
        SmartField.PLATFORM to GameField.PLATFORMS,
        SmartField.LIBRARY to GameField.LIBRARY_ID
    )

    val supportedGameFields = fieldMappings.values.toSet()

    fun gameFields(rule: SmartRule): Set<GameField> = if (rule.match != null) {
        rule.rules.orEmpty().flatMap(::gameFields).toSet()
    } else {
        setOf(fieldMappings.getValue(requireNotNull(rule.field)))
    }

    fun specification(root: SmartRule): Specification<Game> = Specification { game, query, cb ->
        fun predicate(rule: SmartRule): Predicate {
            val match = rule.match
            if (match != null) {
                val predicates = rule.rules.orEmpty().map(::predicate).toTypedArray()
                return when (match) {
                    SmartMatch.ALL -> cb.and(*predicates)
                    SmartMatch.ANY -> cb.or(*predicates)
                    SmartMatch.NONE -> cb.not(cb.or(*predicates))
                }
            }

            return conditionPredicate(rule, game, query, cb)
        }

        predicate(root)
    }

    private fun conditionPredicate(
        rule: SmartRule,
        game: Root<Game>,
        query: CriteriaQuery<*>,
        cb: CriteriaBuilder
    ): Predicate {
        if (rule.operator == SmartOperator.IS_EMPTY) return cb.isEmpty(game.get<List<String>>("series"))
        val value = requireNotNull(rule.value).trim()
        val suppliedOperator = requireNotNull(rule.operator)
        val operator = when (suppliedOperator) {
            SmartOperator.NOT_EQUALS -> SmartOperator.EQUALS
            SmartOperator.NOT_CONTAINS -> SmartOperator.CONTAINS
            SmartOperator.NOT_STARTS_WITH -> SmartOperator.STARTS_WITH
            SmartOperator.NOT_STARTS_WITH_WORD -> SmartOperator.STARTS_WITH_WORD
            else -> suppliedOperator
        }
        val positive = when (requireNotNull(rule.field)) {
            SmartField.TITLE -> text(cb, game.get("title"), operator, value)
            SmartField.LIBRARY -> cb.equal(game.get<Any>("library").get<Long>("id"), value.toLong())
            SmartField.GENRE -> cb.isMember(enumValueOf<Genre>(value), game.get("genres"))
            SmartField.THEME -> cb.isMember(enumValueOf<Theme>(value), game.get("themes"))
            SmartField.PLATFORM -> cb.isMember(enumValueOf<Platform>(value), game.get("platforms"))
            SmartField.DEVELOPER, SmartField.PUBLISHER, SmartField.KEYWORD, SmartField.SERIES -> {
                // A separate EXISTS per condition lets different values satisfy different rules.
                val subquery = query.subquery(Int::class.javaObjectType)
                val owner = subquery.correlate(game)
                val attribute: Expression<String> = when (rule.field) {
                    SmartField.DEVELOPER -> owner.join<Game, Company>("developers").get<String>("name")
                    SmartField.PUBLISHER -> owner.join<Game, Company>("publishers").get<String>("name")
                    SmartField.SERIES -> owner.join<Game, String>("series")
                    else -> owner.join<Game, String>("keywords")
                }
                val condition = if (rule.field == SmartField.SERIES && operator == SmartOperator.EQUALS) {
                    val name = SERIES_MARKS.fold(attribute) { path, mark ->
                        cb.function("replace", String::class.java, path, cb.literal(mark.toString()), cb.literal(""))
                    }
                    cb.equal(cb.lower(cb.trim(name)), normalizeSeriesName(value))
                } else {
                    text(cb, attribute, operator, value)
                }
                cb.exists(subquery.select(cb.literal(1)).where(condition))
            }
        }
        return if (operator != suppliedOperator) cb.not(positive) else positive
    }

    private fun text(cb: CriteriaBuilder, path: Expression<String>, operator: SmartOperator, value: String): Predicate {
        // COALESCE gives missing titles a definite false result for positive text conditions.
        val lowerPath = cb.lower(cb.coalesce(path, ""))
        val lowerValue = value.lowercase(Locale.ROOT)
        if (operator == SmartOperator.EQUALS) return cb.equal(lowerPath, lowerValue)

        val literal = lowerValue.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        if (operator == SmartOperator.STARTS_WITH_WORD) {
            val boundaries = listOf(" ", ":", "-", "–", "—", "\t", "™", "©", "®")
                .map { cb.like(lowerPath, "$literal$it%", '!') }
            return cb.or(cb.equal(lowerPath, lowerValue), *boundaries.toTypedArray())
        }
        val pattern = if (operator == SmartOperator.CONTAINS) "%$literal%" else "$literal%"
        return cb.like(lowerPath, pattern, '!')
    }
}
