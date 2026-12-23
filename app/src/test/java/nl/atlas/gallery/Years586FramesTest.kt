package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featuredesign.*
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.*
import nl.atlas.gallery.featurestories.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** YEARS-1 (#586) design frames. Throwaway: not part of the app's tests. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rGB-$JVM_SCREENSHOT_QUALIFIERS")
class Years586FramesTest {
    @get:Rule val compose = createComposeRule()
    private val root = File("/tmp/claude-0/-home-user/8f19c15b-c0e5-5ec5-a73f-6e8f369e294c/scratchpad/y586")
    private class Pic(val aspect: Float, vararg val box: Float) { val face get() = YearsFace(box[0], box[1], box[2], box[3]) }
    private val pics = mapOf(
        "y18" to Pic(1.3333f, 0.4346f, 0.2692f, 0.6462f, 0.6128f), "tight" to Pic(1.1500f, 0.3152f, 0.3375f, 0.7065f, 0.8875f), "y20" to Pic(0.92f, 0.3587f, 0.2300f, 0.7500f, 0.6700f),
        "y22" to Pic(1.3333f, 0.3538f, 0.2692f, 0.5654f, 0.6128f), "y24" to Pic(0.7500f, 0.4111f, 0.2917f, 0.8111f, 0.6583f),
        "y26" to Pic(0.8000f, 0.3942f, 0.2692f, 0.7404f, 0.6077f), "y16" to Pic(0.9600f, 0.2396f, 0.2300f, 0.6146f, 0.6700f),
        "y19" to Pic(1.0270f, 0.2789f, 0.2297f, 0.5684f, 0.5919f), "hat" to Pic(1.3333f, 0.43f, 0.2f, 0.62f, 0.5f))
    private val names = listOf("y18", "y20", "y22", "y24", "y26", "y16", "y19", "hat", "lake", "field", "sun", "sanne", "dusk",
        "canoe", "daan", "noor", "eva", "joris", "fien", "bo", "mumdad", "coast", "falls", "hills", "odaanlake", "odaandusk", "odaanmist", "odaan", "tight")
    private val shots = HashMap<String, Bitmap>()
    private fun pic(name: String) = shots.getOrPut(name) { checkNotNull(BitmapFactory.decodeFile(File(root, "pics/$name.jpg").path)) { name } }
    /** id = place in the list * 100 + index in [names]. */
    private fun uri(n: Int, name: String) = "content://media/external_primary/images/media/${n * 100 + names.indexOf(name)}"
    private val zone = ZoneId.of("Europe/Amsterdam")
    private fun at(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    @OptIn(DelicateCoilApi::class) @Before fun pictures() {
        java.util.Locale.setDefault(java.util.Locale.UK)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(Interceptor { chain ->
                val id = chain.request.data.toString().substringAfterLast('/').toInt()
                SuccessResult(pic(names[id % 100]).asImage(), chain.request, DataSource.MEMORY)
            })
        }.build())
    }
    @OptIn(DelicateCoilApi::class) @After fun done() = SingletonImageLoader.reset()

    private var counter = 0
    private fun year(y: Int, best: String, second: String) = listOf(best to .9f, second to .7f, best to .2f, second to .1f)
        .mapIndexed { i, (name, q) -> YearsCandidate(uri(++counter, name), at(y, 3 + i * 2, 11), true, q,
            face = pics.getValue(name).face, aspect = pics.getValue(name).aspect) }
    private fun story(born: LocalDate? = null, from: Int = 2018): YearsStory = YearsStoryPlanner.plan(
        listOfNotNull(if (from <= 2016) year(2016, "y16", "y18") else null).flatten() + year(2018, "y18", "hat") + year(2020, "y20", "y19") +
            year(2022, "y22", "y16") + year(2024, "y24", "y20") + year(2026, "y26", "y24"), zone, at(2026, 12, 20), born)!!
    private fun longStory(born: LocalDate?): YearsStory = YearsStoryPlanner.plan((2009..2026).flatMap { y ->
        val n = listOf("y16", "y18", "y19", "y20", "y22", "y24"); year(y, n[y % 6], n[(y + 2) % 6]) }, zone, at(2026, 12, 20), born)!!

    private var dark by mutableStateOf(false)
    private var screen by mutableStateOf<@Composable () -> Unit>({})
    private var started = false
    private fun shot(name: String, top: Int = 24, before: () -> Unit = {}, content: @Composable () -> Unit) {
        for (d in listOf(false, true)) {
            dark = d
            if (started) { compose.runOnIdle { screen = {} }; compose.waitForIdle() }
            screen = { key(d) { AtlasGalleryTheme(dark = d) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize().padding(top = top.dp)) { content() } } } } }
            if (!started) { started = true; compose.setContent { screen() } }
            // The photo grid lays itself out off the main thread.
            repeat(6) { compose.waitForIdle(); Thread.sleep(120) }
            before(); repeat(2) { compose.waitForIdle(); Thread.sleep(60) }
            capture(name, d)
        }
    }
    @OptIn(ExperimentalRoborazziApi::class) private fun capture(name: String, d: Boolean) {
        val f = File(root, "frames/$name-${if (d) "dark" else "light"}.png"); f.parentFile!!.mkdirs(); f.delete()
        captureScreenRoboImage(f.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        check(f.length() > 0)
    }

    private fun items(set: List<String>, n: Int, everyDays: Long): List<MediaRecord> = (0 until n).map { i ->
        val name = set[i % set.size]; val b = pic(name); val id = (i + 500) * 100L + names.indexOf(name)
        MediaRecord(id = id, uri = "content://media/external_primary/images/media/$id", name = "IMG_$i.jpg", relativePath = "DCIM/Camera/",
            sizeBytes = 2_000_000L, takenAtMillis = at(2026, 12, 18) - i / 3 * everyDays * 86_400_000L, isVideo = false,
            volumeName = "external_primary", widthPixels = b.width * 6, heightPixels = b.height * 6) }
    private val mila = listOf("y26", "lake", "field", "hat", "sun", "sanne", "y24", "canoe", "dusk", "y22", "y20")

    @Composable private fun Face(name: String) {
        val p = pics[name]
        if (p == null) Image(pic(name).asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            alignment = when (name) { "daan" -> androidx.compose.ui.BiasAlignment(0f, -.4f); else -> Alignment.Center })
        else YearsPhoto(YearsFrame(uri(1, name), 1, LocalDate.of(2026, 1, 1), null, p.face, p.aspect, true), emptyList(), Modifier.fillMaxSize(), .5f)
    }

    @Composable private fun Person(name: String, story: YearsStory?, records: List<MediaRecord>, face: String, same: Boolean = false,
                                   ignored: Boolean = false, birth: Boolean = false) {
        PersonPageScreen(PersonPageUi(name, records, hidden = false, mayHide = true, ignored = ignored, hasBirthDate = birth),
            rememberLazyGridState(), 1L, portrait = { Face(face) }, onBack = {}, onOpen = {}, onDialog = {}, nameDialog = {}, mergePicker = {},
            onHide = {}, selectedUris = null, onSelectionChange = {}, onRemoveSelected = null, confirmMerge = {}, hostedSelection = true,
            samePerson = if (same) ({ SamePersonCard(38, { Face("y16") }) {} }) else null,
            onChangePortrait = {}, onSort = {}, years = story?.let { { YearsRow(it, {}) } }, onBirthDate = {}, onIgnore = {})
    }

    @Composable private fun Player(story: YearsStory, index: Int, playing: Boolean = false) {
        val years = PersonYears("Mila", story)
        val card = StoryCard("years:mila", "Mila", story.range, StoryKind.PERSON_YEARS,
            story.frames.map { StoryMedia(it.uri, it.takenAtMillis) }, years = years)
        val state = remember { StoryPlaybackState().apply { position = StoryPlaybackPosition("g", "r", card.key, index, playing) } }
        AtlasStoriesScreen(StoryDeck("g", "r", listOf(card)), "g", "r", onBack = {}, onOpenMedia = {}, playback = state)
    }
    private val born = LocalDate.of(2002, 8, 20)
    private fun best(s: YearsStory, y: Int) = s.frames.indexOfFirst { it.year == y && it.bestOfYear }

    @Test fun personPage() {
        val s = story(); val r = items(mila, 140, 3)
        shot("01-person-page") { Person("Mila", s, r, "y26") }
        shot("13-person-without-story") { Person("Daan", null, items(listOf("daan", "odaanlake", "odaandusk", "odaanmist", "odaan"), 31, 1), "daan") }
        shot("14-uncertain-not-counted") { Person("Mila", s, r, "y26", same = true) }
        shot("15-uncertain-after-yes") { Person("Mila", story(from = 2016), items(mila, 178, 3), "y26") }
    }
    @Test fun menus() {
        val s = story(); val r = items(mila, 140, 3); val open = { compose.onNodeWithTag("atlas-header-more").performClick(); Unit }
        shot("04-person-menu", before = open) { Person("Mila", s, r, "y26") }
        shot("19-ignored-person-menu", before = open) { Person("Mila", null, r, "y26", ignored = true, birth = true) }
    }
    @Test fun menuLarge() {
        RuntimeEnvironment.setFontScale(2f)
        shot("05-person-menu-200", before = { compose.onNodeWithTag("atlas-header-more").performClick() }) { Person("Mila", story(), items(mila, 140, 3), "y26") }
    }
    @Test fun pageLarge() { RuntimeEnvironment.setFontScale(2f); shot("01b-person-page-200") { Person("Mila", story(), items(mila, 140, 3), "y26") } }
    @Test fun player() {
        val plain = story(); val aged = story(born)
        shot("02-story-year") { Player(plain, best(plain, 2022)) }
        shot("03-story-age") { Player(aged, best(aged, 2026)) }
        shot("21-story-many-years") { longStory(LocalDate.of(2002, 8, 20)).let { Player(it, 9) } }
    }
    @Test fun playingLight() = playing(false)
    @Test fun playingDark() = playing(true)
    private fun playing(d: Boolean) {
        compose.mainClock.autoAdvance = false
        val s = story(born)
        compose.setContent { AtlasGalleryTheme(dark = d) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().padding(top = 24.dp)) { Player(s, best(s, 2018), playing = true) } } } }
        compose.mainClock.advanceTimeBy(600)
        capture("02b-story-playing", d)
    }
    @Test fun playerLarge() { RuntimeEnvironment.setFontScale(2f); story(born).let { s -> shot("17-story-200") { Player(s, best(s, 2024)) } } }
    @Test @Config(qualifiers = "w780dp-h360dp-land-480dpi")
    fun playerLandscape() { story(born).let { s -> shot("16-story-landscape", top = 0) { Player(s, best(s, 2020)) } } }
    @Test @Config(qualifiers = "w780dp-h360dp-land-480dpi")
    fun playerLandscapeLarge() { RuntimeEnvironment.setFontScale(2f); story(born).let { s -> shot("16b-story-landscape-200", top = 0) { Player(s, best(s, 2020)) } } }

    @Test @Config(qualifiers = "w780dp-h360dp-land-480dpi")
    fun pageLandscape() { shot("01c-person-page-landscape", top = 0) { Person("Mila", story(), items(mila, 140, 3), "y26") } }

    /** The sheet as it stands over the page; the phone's own number keyboard is drawn, not real. */
    @Composable private fun Editor(saved: LocalDate?) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.padding(top = 24.dp)) { Person("Mila", story(), items(mila, 140, 3), "y26") }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .32f)))
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(MaterialTheme.colorScheme.background)) {
                Box(Modifier.padding(vertical = 14.dp).size(32.dp, 4.dp).align(Alignment.CenterHorizontally)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .4f), RoundedCornerShape(2.dp)))
                BirthDateSheetContent("Mila", saved, LocalDate.of(2026, 12, 20), {}, {}, focus = false)
                Keyboard()
            }
        }
    }
    @Composable private fun Keyboard() {
        val d = LocalAtlasDark.current
        Column(Modifier.fillMaxWidth().background(if (d) Color(0xFF1C1D22) else Color(0xFFE4E6EB)).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("123", "456", "789", " 0>").forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { c -> Box(Modifier.weight(1f).height(46.dp).background(if (c == ' ') Color.Transparent else if (d) Color(0xFF33353D) else Color.White,
                    RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    Text(if (c == '>') "Done" else c.toString(), fontSize = if (c == '>') 15.sp else 22.sp, color = if (d) Color.White else Color(0xFF20222A)) } } } }
        }
    }
    private fun type(tag: String, text: String) { compose.onNodeWithTag("atlas-birth-date-$tag").performTextInput(text) }
    @Test fun birthDate() {
        shot("06-birth-date", top = 0, before = { type("day", "20"); type("month", "8"); type("year", "2002") }) { Editor(null) }
        shot("07-birth-date-wrong", top = 0, before = { type("day", "31"); type("month", "2"); type("year", "2002") }) { Editor(null) }
        shot("08-birth-date-edit", top = 0) { Editor(born) }
    }
    @Test fun birthDateLarge() { RuntimeEnvironment.setFontScale(2f); shot("06b-birth-date-200", top = 0) { Editor(born) } }

    private fun album(n: Int, name: String) = NativePersonAlbum(PersonKey("synthetic-$name"), name,
        listOf(NativeFaceObservationId(n.toString(16).padStart(32, '0'))), emptyList())
    @Test fun ignoredPeople() {
        shot("10-ignored-people") { HiddenPeopleScreen(listOf(album(1, "Mila"), album(2, "Joris")),
            { Face(if (it.name == "Mila") "y26" else "joris") }, {}, {}, ignored = true) }
        shot("11-ignored-people-empty") { HiddenPeopleScreen(emptyList(), {}, {}, {}, ignored = true) }
    }

    private val people = listOf("Mila" to listOf("y26", "lake", "field", "hat"), "Daan" to listOf("daan", "odaanlake", "odaandusk", "odaanmist"),
        "Lotte" to listOf("canoe", "sanne", "dusk", "sun"), "Noor" to listOf("noor"), "Eva" to listOf("eva"))
    @Composable private fun People(who: List<Pair<String, List<String>>>, message: String?) {
        val profiles = who.mapIndexed { i, (n, p) -> (if (p.size == 1) 1 else 140 - people.indexOfFirst { it.first == n } * 37).let { c -> PeopleProfileUi(i + 1L, n, c, c) } }
        Box(Modifier.fillMaxSize()) {
            PeopleHomeScreen(state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED, processed = 12305,
                eligible = 12305, observedPermissionEpoch = "g"), profiles = profiles),
                actions = PeopleActionAvailability(mayStartScan = true, mayOpenReview = false), onOpenProfile = {}, currentPermissionEpoch = "g",
                onStartDiscovery = {}, onScanNow = {}, onOpenReview = {},
                menuItems = listOf(AtlasHeaderMenuItem("Hidden", "atlas-people-hidden-open", onClick = {}),
                    AtlasHeaderMenuItem("Ignored people", "atlas-people-ignored-open", onClick = {})),
                onOpenLibraryStatus = {}, helpQueues = PeopleHelpQueues(),
                importedPhotoRows = who.withIndex().associate { (i, p) -> i + 1L to items(p.second, p.second.size, 1) },
                photoPreview = { photo, m -> Image(pic(names[(photo.id % 100).toInt()]).asImageBitmap(), null, m, contentScale = ContentScale.Crop) })
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                if (message != null) AtlasMessage(message, AtlasMessageAction("Undo") {}, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {})
            }
        }
    }
    @Test fun peopleMenu() {
        shot("09-people-menu", before = { compose.onNodeWithTag("atlas-header-more").performClick() }) { People(people, null) }
        shot("12-ignored-undo") { People(people.drop(1), "Mila is ignored") }
    }
    @Test fun peopleMenuLarge() { RuntimeEnvironment.setFontScale(2f)
        shot("09b-people-menu-200", before = { compose.onNodeWithTag("atlas-header-more").performClick() }) { People(people, null) } }

    @Test fun overview() {
        fun card(kind: StoryKind, title: String, caption: String, vararg p: String) = StoryCard(title, title, caption, kind,
            p.mapIndexed { i, n -> StoryMedia(uri(900 + i, n), at(2026, 11, 20 - i)) })
        val s = story()
        val cards = listOf(card(StoryKind.ON_THIS_DAY, "On this day", "Through the years", "coast", "falls", "hills"),
            card(StoryKind.LAST_MONTH, "November", "Recently", "lake", "bo", "sun", "canoe"),
            StoryCard("years:mila", "Mila", s.range, StoryKind.PERSON_YEARS,
                s.frames.reversed().map { StoryMedia(it.uri, it.takenAtMillis) }, years = PersonYears("Mila", s)),
            card(StoryKind.MANUAL, "A walk in the hills", "Your collection", "hills", "falls", "coast", "bo"))
        shot("20-stories-overview") { AtlasStoriesScreen(StoryDeck("g", "r", cards), "g", "r", onBack = {}, onOpenMedia = {}) }
    }

    /** Proof of the alignment: the five photos as they are, and the same five as the Story shows them. */
    @Test fun alignment() {
        val s = story(born); val odd = YearsFrame(uri(99, "tight"), 1, LocalDate.of(2021, 1, 1), null, pics.getValue("tight").face, 1.15f, false)
        val five = s.stops.map { it.best } + odd
        shot("18-alignment-before-after") {
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("As taken", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { five.forEach { f ->
                    Box { val h = 96.dp; Image(pic(names[f.uri.substringAfterLast('/').toInt() % 100]).asImageBitmap(), null, Modifier.height(h).aspectRatio(f.aspect!!))
                        val b = f.face!!; val w = h * f.aspect
                        Box(Modifier.offset(w * b.left, h * b.top).size(w * (b.right - b.left), h * (b.bottom - b.top)).border(1.5.dp, Color(0xFFFF5A36))) } } }
                Text("In the Story", style = MaterialTheme.typography.titleMedium)
                five.chunked(3).forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { f -> Column(Modifier.weight(1f)) {
                        Box(Modifier.fillMaxWidth().height(134.dp)) { YearsPhoto(f, s.frames, Modifier.fillMaxSize())
                            // The same cross in every one: the middle of the frame, 42 % down.
                            Box(Modifier.fillMaxHeight().width(1.dp).align(Alignment.TopCenter).background(Color(0xFFFF5A36)))
                            Box(Modifier.padding(top = 134.dp * .42f).fillMaxWidth().height(1.dp).background(Color(0xFFFF5A36))) }
                        Text(if (f == odd) "No room below" else f.year.toString(), style = MaterialTheme.typography.labelLarge) } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) } } }
            }
        }
    }
}
