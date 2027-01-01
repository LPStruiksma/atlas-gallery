package nl.atlas.gallery.featuresearch

/*
 * GROUPS-1C (#2519): the word lists that let Search read a sentence about people, in English and Dutch.
 * They only say what words mean the same; who is somebody's mother is what the owner wrote down.
 */

/** Parts of a surname that nobody searches for by themselves: "Lotte van Dijk" is also "Lotte Dijk". */
private val NAME_PARTICLES = ("van von de der den het ten ter te t zu zum zur du des da das di do dos del della la le " +
    "el al bin ibn").split(' ').toSet()

internal fun isNameParticle(word: String): Boolean = word in NAME_PARTICLES

/** Words that hold a sentence together. At the edge of a name they are no part of what is looked for. */
private val CONNECTORS = ("a an the de het een my our mijn m'n onze ons and en & + with met or of van from uit " +
    "in at on op bij to naar te near by is are zijn").split(' ').toSet()

internal fun isConnector(word: String): Boolean = word in CONNECTORS

internal val MINE = setOf("my", "our", "mijn", "m'n", "onze", "ons")
internal val INDEFINITE = setOf("a", "an", "een")
internal val ARTICLES = INDEFINITE + setOf("the", "de", "het")
/** What follows is a place, not a person: "in Paris". */
internal val INTO = setOf("in", "to", "naar", "te")
internal val AT = setOf("at", "near", "bij", "op", "on")
internal val EITHER_WORDS = setOf("or", "of")
internal val WITHOUT = setOf("without", "not", "no", "except", "zonder", "niet", "geen", "behalve")
internal val EVERYONE = setOf("people", "everyone", "everybody", "anyone", "mensen", "iedereen")
internal val FROM = setOf("from", "of", "at", "in", "van", "uit", "bij")

/** "Photos of Lotte": the kind of thing, which Search shows anyway. */
internal val PICTURES = ("photo photos picture pictures pic pics image images foto foto's fotos afbeelding afbeeldingen " +
    "show me all every alle toon zoek find search").split(' ').toSet()
internal val VIDEOS = setOf("video", "videos", "video's", "clip", "clips", "filmpje", "filmpjes")

/** "University friends", "studievrienden": the friends are the people of that association. */
internal val FRIENDS = ("friend friends vriend vrienden vriendin vriendinnen").split(' ').toSet()
internal val COMPANY = FRIENDS + ("mates buddies people gang crew group members member mensen groep leden lid club")
    .split(' ')
internal val FRIENDS_ENDINGS = listOf("vriendinnen", "vrienden")

/** One idea under all its words; its first word names it. */
private val SAME = listOf(
    "mother mothers mom moms mum mums mommy mummy mama moeder moeders mam",
    "father fathers dad dads daddy papa vader vaders",
    "sister sisters sis zus zussen zusje zusjes zuster",
    "brother brothers bro broer broers broertje broertjes",
    "daughter daughters dochter dochters",
    "son sons zoon zoons zonen",
    "grandmother grandmothers grandma gran granny oma oma's grootmoeder",
    "grandfather grandfathers grandpa granddad opa opa's grootvader",
    "aunt aunts auntie tante tantes",
    "uncle uncles oom ooms",
    "cousin cousins neef neven nicht nichten",
    "partner partners",
    "wife vrouw echtgenote",
    "husband man echtgenoot",
    "friend friends vriend vrienden vriendin vriendinnen",
    "colleague colleagues coworker coworkers collega collega's",
    "family families familie gezin relatives familieleden",
    "work werk",
    "university uni universiteit",
    "school",
    "study studies studie"
).map { it.split(' ') }
private val SAME_AS: Map<String, String> = SAME.flatMap { words -> words.map { it to words.first() } }.toMap()

/** One word for several roles. */
private val SEVERAL: Map<String, Set<String>> = listOf(
    "parents ouders" to "mother father",
    "grandparents grootouders" to "grandmother grandfather",
    "children kids kinderen" to "son daughter",
    "siblings" to "sister brother"
).flatMap { (words, ideas) -> words.split(' ').map { it to ideas.split(' ').toSet() } }.toMap()

/** Words for somebody, never for a place or a thing. */
private val SOMEBODY = SAME.take(17).mapTo(HashSet()) { it.first() }

/** These also say what is in the picture ("man on a horse"): they mean the owner's own only after "my". */
internal val NEEDS_MINE = setOf("man", "vrouw", "kids", "children", "kinderen")

/** The idea behind a stored label or a typed phrase, already folded by [plainSearchText]. */
internal fun ideaOf(folded: String): String = SAME_AS[folded]
    ?: folded.takeIf { it.length > 3 && it.endsWith("s") && !it.endsWith("ss") }?.dropLast(1)
    ?: folded

/** Every idea a typed phrase stands for: "parents" is mother and father, and a label "Parents" too. */
internal fun ideasOf(folded: String): Set<String> = SEVERAL[folded].orEmpty() + ideaOf(folded)

internal fun isSomebody(idea: String): Boolean = idea in SOMEBODY

/** The other words for [idea], for finding it while typing. */
internal fun wordsFor(idea: String): List<String> = SAME.firstOrNull { it.first() == idea }.orEmpty()

/** "Parents" and the like, each with its ideas, in their English word. */
internal val SEVERAL_OFFERED: List<Pair<String, Set<String>>> =
    listOf("Parents", "Grandparents", "Children", "Siblings").map { it to SEVERAL.getValue(it.lowercase()) }
