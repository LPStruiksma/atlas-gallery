package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.describeSearchDateWindow
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/** One picked person in a rule: the confirmed People key, plus the name it had when picked (label only). */
data class LivingRulePerson(val key: String, val nameWhenPicked: String)

/**
 * ORG-LIVE (#1788): the rule of a living album, stored as data in the ledger.
 *
 * Same meaning as a search with the same chips (FIND-COMBO #1757/#1919): one
 * kind ANDs with another, values of one kind OR, and two or more people are
 * explicitly Together (all of them) or Either (any of them). Evaluation goes
 * through the one search engine ([toSearchFacets]), never a copy of it.
 *
 * A part this Atlas cannot evaluate (a newer rule kind, read from a newer
 * export) is kept verbatim in [unsupported] and makes the rule unavailable:
 * it never silently matches everything, and it is written back unchanged.
 */
data class LivingRule(
    val people: List<LivingRulePerson> = emptyList(),
    val peopleMode: SearchPeopleMode = SearchPeopleMode.EITHER,
    /** Absolute local-calendar window fixed when chosen; null means any date. */
    val dateWindow: SearchDateWindow? = null,
    /** Rule parts from a newer Atlas, kept as their original JSON text. */
    val unsupported: List<String> = emptyList()
) {
    /** At least one condition this Atlas can check. Save stays off until this holds. */
    val hasCondition: Boolean get() = people.isNotEmpty() || dateWindow != null

    val personKeys: Set<String> get() = people.mapTo(LinkedHashSet()) { it.key }

    fun withPerson(person: LivingRulePerson): LivingRule =
        if (people.any { it.key == person.key }) this else copy(people = people + person)

    fun withoutPerson(key: String): LivingRule = copy(people = people.filterNot { it.key == key })

    /** The search engine's view of this rule. Mode only matters with two or more people. */
    fun toSearchFacets(): LocalSearchFacets = LocalSearchFacets(
        nativePersonKeys = personKeys,
        dateWindow = dateWindow,
        peopleMode = if (people.size >= 2) peopleMode else SearchPeopleMode.TOGETHER
    )

    companion object {
        const val VERSION = 1
    }
}

/** One chip as the album header and the rule sheet show it. */
data class LivingRuleChip(val kind: Kind, val label: String, val key: String?) {
    enum class Kind { PEOPLE, PERSON, DATE, UNSUPPORTED }
}

/**
 * The chips of [rule], in rule order: people first, then the date. On the
 * album header two or more people read as one chip ("Mila or Daan", "Mila and
 * Daan"), so the logic is in the words; the rule sheet shows them one by one
 * with the Either / Together switch.
 */
fun livingRuleChips(
    rule: LivingRule,
    nameOf: (String) -> String?,
    combinePeople: Boolean,
    timeZone: TimeZone = TimeZone.getDefault()
): List<LivingRuleChip> {
    val chips = ArrayList<LivingRuleChip>()
    val names = rule.people.map { nameOf(it.key) ?: it.nameWhenPicked }
    if (combinePeople && names.size >= 2) {
        chips.add(LivingRuleChip(LivingRuleChip.Kind.PEOPLE, joinPeople(names, rule.peopleMode), null))
    } else rule.people.forEachIndexed { index, person ->
        chips.add(LivingRuleChip(LivingRuleChip.Kind.PERSON, names[index], person.key))
    }
    rule.dateWindow?.let { chips.add(LivingRuleChip(LivingRuleChip.Kind.DATE, describeSearchDateWindow(it, timeZone), null)) }
    rule.unsupported.forEach { _ -> chips.add(LivingRuleChip(LivingRuleChip.Kind.UNSUPPORTED, "Newer rule", null)) }
    return chips
}

/** "Mila or Daan", "Mila, Daan and Bo". */
fun joinPeople(names: List<String>, mode: SearchPeopleMode): String {
    val word = if (mode == SearchPeopleMode.TOGETHER) "and" else "or"
    return when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " $word " + names.last()
    }
}

/**
 * The rule's JSON, version [LivingRule.VERSION]. Readers ignore fields they do
 * not know; a newer rule kind is kept whole in `unsupported`. The same object
 * is written into the `atlas-collections` export.
 */
object LivingRuleCodec {
    fun encode(rule: LivingRule): JSONObject = JSONObject().apply {
        put("v", LivingRule.VERSION)
        put("conditions", JSONArray().also { array ->
            if (rule.people.isNotEmpty()) array.put(JSONObject().apply {
                put("kind", "people")
                put("mode", if (rule.peopleMode == SearchPeopleMode.TOGETHER) "together" else "either")
                put("people", JSONArray().also { list ->
                    rule.people.forEach { list.put(JSONObject().put("key", it.key).put("name", it.nameWhenPicked)) }
                })
            })
            rule.dateWindow?.let { window ->
                array.put(JSONObject().apply {
                    put("kind", "dates")
                    put("startMillis", window.startInclusiveMillis)
                    put("endMillis", window.endExclusiveMillis)
                })
            }
            rule.unsupported.forEach { array.put(JSONObject(it)) }
        })
    }

    fun encodeText(rule: LivingRule): String = encode(rule).toString()

    /** Whole rule or an exception with the reason; a damaged rule is never half read. */
    fun decode(json: JSONObject): LivingRule {
        val version = json.optInt("v", -1)
        require(version >= 1) { "Living rule has no valid version (v=$version)" }
        val conditions = json.getJSONArray("conditions")
        var people = emptyList<LivingRulePerson>()
        var mode = SearchPeopleMode.EITHER
        var window: SearchDateWindow? = null
        val unsupported = ArrayList<String>()
        for (index in 0 until conditions.length()) {
            val condition = conditions.getJSONObject(index)
            when (val kind = condition.getString("kind")) {
                "people" -> {
                    require(people.isEmpty()) { "Living rule repeats the people condition" }
                    mode = when (val text = condition.getString("mode")) {
                        "together" -> SearchPeopleMode.TOGETHER
                        "either" -> SearchPeopleMode.EITHER
                        else -> throw IllegalArgumentException("Unknown people mode \"$text\"")
                    }
                    val list = condition.getJSONArray("people")
                    people = (0 until list.length()).map {
                        val person = list.getJSONObject(it)
                        LivingRulePerson(person.getString("key").also { key ->
                            require(key.isNotBlank()) { "Living rule person ${it + 1} has a blank key" }
                        }, person.optString("name"))
                    }.distinctBy { it.key }
                }
                "dates" -> {
                    require(window == null) { "Living rule repeats the dates condition" }
                    window = SearchDateWindow(condition.getLong("startMillis"), condition.getLong("endMillis"))
                }
                else -> {
                    require(kind.isNotBlank()) { "Living rule condition ${index + 1} has a blank kind" }
                    unsupported.add(condition.toString())
                }
            }
        }
        return LivingRule(people, mode, window, unsupported)
    }

    fun decodeText(text: String): LivingRule = decode(JSONObject(text))
}
