package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.featurealbums.albumDisplayName
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.SearchStartChoice
import nl.atlas.gallery.featuresearch.describeSearchDateWindow
import nl.atlas.gallery.featuresearch.notLabel
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/** One picked person in a rule: the confirmed People key, plus the name it had when picked (label only). */
data class LivingRulePerson(val key: String, val nameWhenPicked: String)

/**
 * Slice 2: one folder (where a photo's file lives) in a rule, exactly as a
 * Search album chip holds it: the provider volume and relative folder, or,
 * when Search picked it for every volume, no volume.
 */
data class LivingRuleFolder(val relativePath: String, val volumeName: String? = null) {
    init { require(relativePath.isNotBlank()) { "Living rule folder is blank" } }
}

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
    val unsupported: List<String> = emptyList(),
    /** Slice 2: folders, any of them (OR), like Search's album (folder) chips. */
    val folders: List<LivingRuleFolder> = emptyList(),
    /** Slice 2: one category, as Search holds one (Favourites, Screenshots, ...). */
    val category: SearchQuickFacet? = null,
    /** Slice 2: photos only or videos only; ALL means both. */
    val mediaKind: SearchMediaKind = SearchMediaKind.ALL,
    /** SAVED-1A (#2363): people left out; any photo showing one of them is dropped. */
    val excludedPeople: List<LivingRulePerson> = emptyList(),
    /** SAVED-1A (#2363): folders left out, by provider volume and relative folder. */
    val excludedFolders: List<LivingRuleFolder> = emptyList()
) {
    init {
        require(excludedFolders.all { !it.volumeName.isNullOrBlank() }) {
            "Excluded living rule folder must name a volume"
        }
    }

    /** At least one condition this Atlas can check. Save stays off until this holds. */
    val hasCondition: Boolean get() = people.isNotEmpty() || dateWindow != null ||
        folders.isNotEmpty() || category != null || mediaKind != SearchMediaKind.ALL ||
        excludedPeople.isNotEmpty() || excludedFolders.isNotEmpty()

    val personKeys: Set<String> get() = LinkedHashSet<String>(people.size + excludedPeople.size).apply {
        people.forEach { add(it.key) }
        excludedPeople.forEach { add(it.key) }
    }

    fun withPerson(person: LivingRulePerson): LivingRule =
        if (people.any { it.key == person.key }) this else copy(people = people + person,
            excludedPeople = excludedPeople.filterNot { it.key == person.key })

    fun withoutPerson(key: String): LivingRule = copy(people = people.filterNot { it.key == key })

    fun withFolder(folder: LivingRuleFolder): LivingRule =
        if (folder in folders) this else copy(folders = folders + folder, excludedFolders = excludedFolders - folder)

    fun withoutFolder(folder: LivingRuleFolder): LivingRule = copy(folders = folders - folder)

    /** The same rule with [name] as the kept name of everybody in it, picked or left out. */
    fun withPeopleNamed(name: (LivingRulePerson) -> String): LivingRule = copy(
        people = people.map { it.copy(nameWhenPicked = name(it)) },
        excludedPeople = excludedPeople.map { it.copy(nameWhenPicked = name(it)) })

    /**
     * The search engine's view of this rule. Mode only matters with two or
     * more people. Every chip lands in the same field a Search chip uses, so
     * a rule and a search with the same chips mean the same photos.
     */
    fun toSearchFacets(): LocalSearchFacets = LocalSearchFacets(
        nativePersonKeys = people.mapTo(LinkedHashSet()) { it.key },
        dateWindow = dateWindow,
        peopleMode = if (people.size >= 2) peopleMode else SearchPeopleMode.TOGETHER,
        albumLocations = folders.mapNotNullTo(LinkedHashSet()) { folder ->
            folder.volumeName?.let { SearchAlbumLocation(it, folder.relativePath) }
        },
        albumPaths = folders.filter { it.volumeName == null }.mapTo(LinkedHashSet()) { it.relativePath },
        quickFacet = category,
        kind = mediaKind,
        excludedAlbumLocations = excludedFolders.mapTo(LinkedHashSet()) { folder ->
            SearchAlbumLocation(requireNotNull(folder.volumeName), folder.relativePath)
        },
        excludedNativePersonKeys = excludedPeople.mapTo(LinkedHashSet()) { it.key }
    )

    companion object {
        const val VERSION = 1
    }
}

/** One chip as the album header and the rule sheet show it. */
data class LivingRuleChip(val kind: Kind, val label: String, val key: String?, val folder: LivingRuleFolder? = null,
    /** #578: the name alone where [label] says it is left out; null on a chip that says what is shown. */
    val leftOut: String? = null) {
    enum class Kind { PEOPLE, PERSON, DATE, FOLDER, CATEGORY, MEDIA, UNSUPPORTED }
}

/** The words Search uses for a category (its Search start label). */
fun livingCategoryLabel(category: SearchQuickFacet): String = when (category) {
    SearchQuickFacet.FAVOURITES -> SearchStartChoice.FAVOURITES.label
    SearchQuickFacet.SCREENSHOTS -> SearchStartChoice.SCREENSHOTS.label
    SearchQuickFacet.THIS_MONTH_EARLIER_YEARS -> SearchStartChoice.THIS_MONTH_EARLIER_YEARS.label
    SearchQuickFacet.LARGEST_FILES -> SearchStartChoice.LARGEST_FILES.label
}

fun livingMediaKindLabel(kind: SearchMediaKind): String = when (kind) {
    SearchMediaKind.ALL -> "Photos and videos"
    SearchMediaKind.PHOTOS -> "Photos"
    SearchMediaKind.VIDEOS -> "Videos"
}

/**
 * The chips of [rule], in rule order: people first, then the date, and last who and what is left out. On the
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
    rule.folders.forEach { chips.add(LivingRuleChip(LivingRuleChip.Kind.FOLDER, albumDisplayName(it.relativePath), null, it)) }
    rule.category?.let { chips.add(LivingRuleChip(LivingRuleChip.Kind.CATEGORY, livingCategoryLabel(it), it.name)) }
    if (rule.mediaKind != SearchMediaKind.ALL)
        chips.add(LivingRuleChip(LivingRuleChip.Kind.MEDIA, livingMediaKindLabel(rule.mediaKind), rule.mediaKind.name))
    rule.excludedPeople.forEach { person ->
        val name = nameOf(person.key) ?: person.nameWhenPicked
        chips.add(LivingRuleChip(LivingRuleChip.Kind.PERSON, notLabel(name), person.key, leftOut = name))
    }
    rule.excludedFolders.forEach { folder ->
        val name = albumDisplayName(folder.relativePath)
        chips.add(LivingRuleChip(LivingRuleChip.Kind.FOLDER, notLabel(name), null, folder, leftOut = name))
    }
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
            if (rule.folders.isNotEmpty()) array.put(JSONObject().apply {
                put("kind", "folders")
                put("folders", JSONArray().also { list ->
                    rule.folders.forEach { folder ->
                        list.put(JSONObject().put("path", folder.relativePath).also { o ->
                            folder.volumeName?.let { o.put("volume", it) }
                        })
                    }
                })
            })
            rule.category?.let { array.put(JSONObject().put("kind", "category").put("id", CATEGORY_IDS.getValue(it))) }
            if (rule.mediaKind != SearchMediaKind.ALL)
                array.put(JSONObject().put("kind", "media").put("media", rule.mediaKind.name.lowercase()))
            if (rule.excludedPeople.isNotEmpty()) array.put(JSONObject().apply {
                put("kind", "not-people")
                put("people", JSONArray().also { list ->
                    rule.excludedPeople.forEach { list.put(JSONObject().put("key", it.key).put("name", it.nameWhenPicked)) }
                })
            })
            if (rule.excludedFolders.isNotEmpty()) array.put(JSONObject().apply {
                put("kind", "not-folders")
                put("folders", JSONArray().also { list ->
                    rule.excludedFolders.forEach { folder ->
                        list.put(JSONObject().put("path", folder.relativePath).also { o ->
                            folder.volumeName?.let { o.put("volume", it) }
                        })
                    }
                })
            })
            rule.unsupported.forEach { array.put(JSONObject(it)) }
        })
    }

    /** Stable ids in the stored JSON, never enum names that a rename could change. */
    private val CATEGORY_IDS = mapOf(
        SearchQuickFacet.FAVOURITES to "favourites",
        SearchQuickFacet.SCREENSHOTS to "screenshots",
        SearchQuickFacet.THIS_MONTH_EARLIER_YEARS to "this-month-earlier-years",
        SearchQuickFacet.LARGEST_FILES to "largest-files"
    )

    fun encodeText(rule: LivingRule): String = encode(rule).toString()

    /** Whole rule or an exception with the reason; a damaged rule is never half read. */
    fun decode(json: JSONObject): LivingRule {
        val version = json.optInt("v", -1)
        require(version >= 1) { "Living rule has no valid version (v=$version)" }
        val conditions = json.getJSONArray("conditions")
        var people = emptyList<LivingRulePerson>()
        var mode = SearchPeopleMode.EITHER
        var window: SearchDateWindow? = null
        var folders: List<LivingRuleFolder>? = null
        var category: SearchQuickFacet? = null
        var media: SearchMediaKind? = null
        var excludedPeople: List<LivingRulePerson>? = null
        var excludedFolders: List<LivingRuleFolder>? = null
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
                "folders" -> {
                    require(folders == null) { "Living rule repeats the folders condition" }
                    val list = condition.getJSONArray("folders")
                    folders = (0 until list.length()).map {
                        val folder = list.getJSONObject(it)
                        val path = folder.getString("path")
                        require(path.isNotBlank()) { "Living rule folder ${it + 1} is blank" }
                        LivingRuleFolder(path, folder.optString("volume").takeIf { v -> v.isNotBlank() })
                    }.distinct()
                }
                "category" -> {
                    require(category == null) { "Living rule repeats the category condition" }
                    val id = condition.getString("id")
                    // A category this Atlas does not know yet (from a newer export)
                    // is kept whole and makes the rule unavailable, never "anything".
                    val known = CATEGORY_IDS.entries.firstOrNull { it.value == id }?.key
                    if (known == null) unsupported.add(condition.toString()) else category = known
                }
                "media" -> {
                    require(media == null) { "Living rule repeats the media condition" }
                    media = when (val text = condition.getString("media")) {
                        "photos" -> SearchMediaKind.PHOTOS
                        "videos" -> SearchMediaKind.VIDEOS
                        else -> null.also { unsupported.add(condition.toString()) }
                    }
                }
                "not-people" -> {
                    require(excludedPeople == null) { "Living rule repeats the not-people condition" }
                    val list = condition.getJSONArray("people")
                    excludedPeople = (0 until list.length()).map {
                        val person = list.getJSONObject(it)
                        LivingRulePerson(person.getString("key").also { key ->
                            require(key.isNotBlank()) { "Living rule excluded person ${it + 1} has a blank key" }
                        }, person.optString("name"))
                    }.distinctBy { it.key }
                }
                "not-folders" -> {
                    require(excludedFolders == null) { "Living rule repeats the not-folders condition" }
                    val list = condition.getJSONArray("folders")
                    excludedFolders = (0 until list.length()).map {
                        val folder = list.getJSONObject(it)
                        val path = folder.getString("path")
                        require(path.isNotBlank()) { "Living rule excluded folder ${it + 1} is blank" }
                        val volume = folder.optString("volume")
                        require(volume.isNotBlank()) { "Living rule excluded folder ${it + 1} has no volume" }
                        LivingRuleFolder(path, volume)
                    }.distinct()
                }
                else -> {
                    require(kind.isNotBlank()) { "Living rule condition ${index + 1} has a blank kind" }
                    unsupported.add(condition.toString())
                }
            }
        }
        return LivingRule(
            people, mode, window, unsupported, folders.orEmpty(), category, media ?: SearchMediaKind.ALL,
            excludedPeople.orEmpty(), excludedFolders.orEmpty()
        )
    }

    fun decodeText(text: String): LivingRule = decode(JSONObject(text))
}

/**
 * ORG-LIVE slice 3: the living rule that means exactly what the search with
 * [facets] shows, or null when the search holds something a rule cannot say
 * (typed words, people from the older reviewed catalogue, a face count,
 * reserved group or category ids, a place). Then "Save as living album" is not
 * offered, rather than saving a rule that would show other photos.
 *
 * [scope] is the person a scoped search runs inside (a person page): the page
 * only holds their photos, so they join the rule's people, Together.
 */
fun livingRuleFromSearch(
    facets: LocalSearchFacets,
    nameOf: (String) -> String?,
    scope: LivingRulePerson? = null
): LivingRule? {
    if (facets.text.isNotBlank() || facets.confirmedPersonIds.isNotEmpty() ||
        facets.anyConfirmedPersonIds.isNotEmpty() || facets.anyNativePersonKeys.isNotEmpty() ||
        facets.onlyTheseIndexedFaces || facets.groupIds.isNotEmpty() ||
        facets.placeIds.isNotEmpty() || facets.categoryIds.isNotEmpty()) return null
    // FAV-1 (#1189): a rule holds one category, so Favourites plus Screenshots can't be one.
    if (facets.favouritesOnly && facets.quickFacet != null &&
        facets.quickFacet != SearchQuickFacet.FAVOURITES) return null
    val picked = facets.nativePersonKeys.sorted().map { LivingRulePerson(it, nameOf(it).orEmpty()) }
    val either = facets.peopleMode == SearchPeopleMode.EITHER && picked.size >= 2
    // "Daan's page, then Mila or Bo" is Daan AND (Mila OR Bo): one rule can't say that.
    if (scope != null && either) return null
    val people = (listOfNotNull(scope) + picked).distinctBy { it.key }
    val folders = facets.albumLocations.sortedWith(compareBy({ it.relativePath }, { it.volumeName }))
        .map { LivingRuleFolder(it.relativePath, it.volumeName) } +
        facets.albumPaths.sorted().map { LivingRuleFolder(it, null) }
    val excludedPeople = facets.excludedNativePersonKeys.sorted().map { LivingRulePerson(it, nameOf(it).orEmpty()) }
    val excludedFolders = facets.excludedAlbumLocations.sortedWith(compareBy({ it.relativePath }, { it.volumeName }))
        .map { LivingRuleFolder(it.relativePath, it.volumeName) }
    val rule = LivingRule(
        people = people,
        peopleMode = if (either) SearchPeopleMode.EITHER else SearchPeopleMode.TOGETHER,
        dateWindow = facets.dateWindow,
        folders = folders.distinct(),
        category = if (facets.favouritesOnly) SearchQuickFacet.FAVOURITES else facets.quickFacet,
        mediaKind = facets.kind,
        excludedPeople = excludedPeople,
        excludedFolders = excludedFolders.distinct()
    )
    return rule.takeIf { it.hasCondition }
}

/** A name to start from when a search becomes a living album: its chips in words. */
fun livingAlbumNameFor(rule: LivingRule, nameOf: (String) -> String?, timeZone: TimeZone = TimeZone.getDefault()): String =
    livingRuleChips(rule, nameOf, combinePeople = true, timeZone).joinToString(" · ") { it.label }.take(60).trim()
