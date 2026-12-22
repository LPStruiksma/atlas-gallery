package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.scene.Panel
import nl.atlas.gallery.featuresearch.scene.SceneFeedbackUi
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.SceneSearchSession
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featuresearch.scene.mergeSceneResults
import nl.atlas.gallery.featuresearch.searchWithFacets
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackLedger
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackPersistence
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * NLS-3C (#248) journey on the emulator, synthetic data only: the real Search
 * controls, the real scene host (session, explicit language-file download,
 * feedback notes) and SceneSearchEffects, over an in-memory visual index whose
 * text "encoder" points along fixed axes. It proves the UI wiring, not model
 * quality: axis 0 = "child on shoulders", axis 1 = the reversed relation.
 * Covers: card without download, Download only on tap, combined person chip +
 * description ranked inside the chip set, reversed relation, video moment,
 * feedback consent/mark/missing/clear, revoke and lexical fallback.
 */
@RunWith(AndroidJUnit4::class)
class SceneSearchJourneyTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private val mila = SearchPerson("p-mila", "Mila")

    private fun photo(id: Long, video: Boolean = false) = MediaRecord(id, "content://synthetic/$id",
        if (video) "VID_$id.mp4" else "IMG_$id.jpg", "DCIM/Camera/", 100,
        1_690_000_000_000L + id * 86_400_000L, video, durationMillis = if (video) 60_000L else 0L)

    private val library = (1L..12L).map { photo(it, video = it == 3L) }
    // Mila is in 1..6; 7..12 are other people.
    private val milaUris = mapOf(mila.key to library.filter { it.id <= 6 }.map { it.uri }.toSet())

    private fun vector(a: Float, b: Float) = FloatArray(768).also {
        it[0] = a; it[1] = b; it[2] = sqrt(1f - a * a - b * b)
    }
    // id 9 is the best "shoulders" match overall, but Mila is not in it.
    private val scores = mapOf(1L to (.30f to .80f), 2L to (.70f to .20f), 4L to (.55f to .10f),
        5L to (.20f to .10f), 6L to (.40f to .30f), 9L to (.95f to .05f), 10L to (.10f to .10f))
    private val rows = buildList {
        scores.forEach { (id, s) -> add(row("k$id", vector(s.first, s.second), null)) }
        add(row("k3", vector(.20f, .10f), 2_000L))
        add(row("k3", vector(.85f, .10f), 42_000L))
    }
    private fun row(key: String, v: FloatArray, frame: Long?) = VisualIndexedVector(
        VisualMedia(key, "r", frame), version, v, VisualVectorCursor("epoch", version, key, frame))

    private inner class Index : VisualVectorSource {
        override val modelVersion = version
        override fun page(after: VisualVectorCursor?, limit: Int) =
            rows.sortedWith(compareBy({ it.media.key }, { it.media.frameMs ?: -1L }))
                .filter { after == null || it.media.key > after.mediaKey ||
                    (it.media.key == after.mediaKey && (it.media.frameMs ?: -1L) > (after.frameMs ?: -1L)) }
                .take(limit)
        override fun lookup(media: VisualMedia) = rows.firstOrNull { it.media == media }?.vector
    }

    private class Memory : SceneFeedbackPersistence {
        var bytes: ByteArray? = null
        override fun read() = bytes
        override fun write(bytes: ByteArray) { this.bytes = bytes }
        override fun erase() { bytes = null }
    }

    @Test fun describeAMomentWithAPersonChip() {
        val target = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(target.cacheDir, "scene-journey-tokenizer").apply { deleteRecursively(); mkdirs() }
        val synthetic = "synthetic tokenizer bytes".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(synthetic).joinToString("") { "%02x".format(it) }
        val fetches = AtomicInteger()
        val encodes = AtomicInteger()
        val tokenizer = GemmaTokenizerSetup(dir, synthetic.size.toLong(), digest) { part, progress ->
            fetches.incrementAndGet()
            part.writeBytes(synthetic)
            progress(synthetic.size.toLong())
        }
        val port = object : SceneSearchPort {
            override fun liveScope() = scopeNow
            override fun scopeCurrent(scope: String) = scope == scopeNow
            override fun source(scope: String) = if (scopeCurrent(scope)) Index() else null
            override fun mediaKey(record: MediaRecord) = "k${record.id}"
            override fun authorizedUri(scope: String, media: VisualMedia) =
                if (scopeCurrent(scope)) "content://synthetic/${media.key.removePrefix("k")}" else null
            override fun tokenizerReady() = tokenizer.verifiedModel() != null
            override val encoder = SceneTextEncoder { text, _ ->
                encodes.incrementAndGet()
                // The reversed relation ("dad on Mila's shoulders") points along axis 1.
                FloatArray(768).also { it[if (text.startsWith("dad on")) 1 else 0] = 1f }
            }
        }
        val session = SceneSearchSession(port)
        val ledger = SceneFeedbackLedger(Memory())
        var dark by mutableStateOf(false)

        compose.setContent {
            // Same scope as production (rememberSceneSearchHost): the composition's own,
            // which the test rule drives. A free Dispatchers.Main scope left the search
            // on "Looking for…" for 30 s on CI (PR #2083, shard 3).
            val hostScope = rememberCoroutineScope()
            val host = remember { SceneSearchHost(hostScope, session, tokenizer, ledger) }
            var filters by remember { mutableStateOf(LocalSearchFacets()) }
            var submits by remember { mutableIntStateOf(0) }
            val state by session.state.collectAsState()
            val lexical = remember(filters) {
                if (filters == LocalSearchFacets()) emptyList()
                else searchWithFacets(library, emptyList(), filters,
                    mediaVolumeOf = { it.volumeName }, nativePersonUris = milaUris)
            }
            val sceneResults = (state as? SceneSearchState.Results)?.takeIf { it.query == filters.text.trim() }
            val shown = mergeSceneResults(lexical, sceneResults?.tiles.orEmpty())
            SceneSearchEffects(host, submits, true, filters, library, emptyList(), "grant-1", milaUris)
            AtlasGalleryTheme(dark = dark) {
                Scaffold(containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = { AtlasGalleryNavigation(AtlasDestination.SEARCH, onSelect = {}) }) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(top = 12.dp)) {
                        LocalSearchControls(
                            filters = filters, people = emptyList(), history = EphemeralSearchHistory(),
                            onlyTheseFacesAvailable = false, onFiltersChange = { filters = it },
                            onSubmittedQuery = { submits++ }, onClearHistory = {},
                            currentPermissionEpoch = "grant-1", namedPeople = listOf(mila),
                            hasResults = shown.isNotEmpty())
                        host.Panel(granted = true, epoch = 1L, indexProgress = null, onOpenLibraryStatus = {})
                        val marking = host.feedback as? SceneFeedbackUi.Marking
                        LazyVerticalGrid(GridCells.Fixed(3), Modifier.testTag("scene-journey-grid"),
                            contentPadding = PaddingValues(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(shown, key = { it.uri }) { record ->
                                val moment = sceneResults?.startPositions?.get(record.uri)
                                Box(Modifier.aspectRatio(1f).background(tileColor(record.id), RoundedCornerShape(4.dp))
                                    .then(if (marking != null && record.uri in marking.marked)
                                        Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                                        else Modifier)
                                    .clickable(enabled = marking != null) { host.toggleMark(record.uri) }
                                    .testTag("scene-tile-${record.id}")) {
                                    Text(if (moment != null) "#${record.id} \u25B6 0:${moment / 1000}" else "#${record.id}",
                                        Modifier.align(Alignment.BottomStart).padding(6.dp), color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Mila chip + a description, then the Search key.
        compose.typeText(hasTestTag("atlas-search-field"), "Mila", KeyboardAfter.Hidden)
        shows(hasTestTag("atlas-search-person-suggestion"))
        compose.tap(hasTestTag("atlas-search-person-suggestion"))
        shows(hasTestTag("atlas-search-person-chip"))
        compose.typeText(hasTestTag("atlas-search-field"), "on dad\u2019s shoulders at the beach", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-search-field").performImeAction()

        // The card shows; nothing downloads and nothing is encoded until Download.
        shows(hasTestTag("atlas-scene-language-file"))
        compose.waitForIdle()
        assertEquals(0, fetches.get())
        assertEquals(0, encodes.get())
        evidence("scene-248-language-file")

        compose.tap(hasText("Download"))
        shows(hasTestTag("atlas-scene-results-line"))
        assertEquals(1, fetches.get())

        // Ranked inside Mila's photos: 9 (best overall, no Mila) is absent; the
        // video's best moment (0:42) beats the photos below it.
        val first = (session.state.value as SceneSearchState.Results)
        assertEquals(listOf(3L, 2L, 4L, 6L, 1L, 5L), first.tiles.map { it.record.id })
        assertTrue(first.tiles.none { it.record.id == 9L })
        assertEquals(mapOf("content://synthetic/3" to 42_000L), first.startPositions)
        compose.onNodeWithTag("scene-tile-9").assertDoesNotExist()
        evidence("scene-248-results")

        // The reversed relation changes the answer.
        compose.onNodeWithTag("atlas-search-field").performTextClearance()
        compose.typeText(hasTestTag("atlas-search-field"), "dad on Mila\u2019s shoulders", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-search-field").performImeAction()
        waitUntil("reversed results") {
            (session.state.value as? SceneSearchState.Results)?.query == "dad on Mila\u2019s shoulders"
        }
        assertEquals(1L, (session.state.value as SceneSearchState.Results).tiles.first().record.id)
        evidence("scene-248-reversed")

        // Feedback: consent first, then mark a tile, then "missing", then clear.
        compose.tap(hasTestTag("atlas-scene-feedback"))
        shows(hasTestTag("atlas-scene-feedback-consent"))
        evidence("scene-248-feedback-consent")
        compose.tap(hasText("Turn on"))
        shows(hasTestTag("atlas-scene-feedback-choices"))
        compose.tap(hasTestTag("atlas-scene-mark-wrong"))
        shows(hasTestTag("atlas-scene-marking"))
        compose.tap(hasTestTag("scene-tile-2"))
        shows(hasText("1 marked"))
        evidence("scene-248-marking")
        compose.tap(hasText("Done"))
        shows(hasText("Noted 1 photo that didn\u2019t fit"))
        compose.tap(hasText("OK"))
        compose.tap(hasTestTag("atlas-scene-feedback"))
        shows(hasTestTag("atlas-scene-feedback-choices"))
        compose.tap(hasTestTag("atlas-scene-missing"))
        shows(hasText("Noted that a photo is missing"))
        compose.tap(hasText("OK"))
        compose.tap(hasTestTag("atlas-scene-feedback"))
        shows(hasText("Clear my 2 notes"))
        compose.tap(hasTestTag("atlas-scene-clear-notes"))
        shows(hasText("Notes cleared"))
        compose.tap(hasText("OK"))
        compose.tap(hasTestTag("atlas-scene-feedback"))
        shows(hasText("No notes kept"))
        compose.tap(hasText("Close"))

        // Photo access changes: results go, the reason stays.
        compose.runOnIdle { scopeNow = "grant-2" }
        compose.runOnIdle { session.revalidate() }
        shows(hasTestTag("atlas-scene-stopped"))
        evidence("scene-248-revoked")

        // Dark theme of the results.
        compose.runOnIdle { scopeNow = "grant-1"; dark = true }
        compose.tap(hasText("Search again"))
        shows(hasTestTag("atlas-scene-results-line"))
        evidence("scene-248-results-dark")

        // Plain words still search (lexical fallback): new words drop the scene.
        compose.onNodeWithTag("atlas-search-field").performTextClearance()
        compose.typeText(hasTestTag("atlas-search-field"), "IMG_4", KeyboardAfter.Hidden)
        waitUntil("scene cleared on new words") { session.state.value == SceneSearchState.Idle }
        shows(hasTestTag("scene-tile-4"))
        compose.onNodeWithTag("atlas-scene-results-line").assertDoesNotExist()
        compose.hideKeyboard()
        dir.deleteRecursively()
    }

    /** The live photo grant scope the port answers with; a change is a revoke. */
    @Volatile private var scopeNow: String? = "grant-1"

    private fun tileColor(id: Long) = Color(0xFF000000 or ((id * 0x3A5F91) and 0x7F7F7F) + 0x303030)

    private fun evidence(name: String) {
        compose.waitForIdle()
        saveUiEvidence("$name.png")
    }

    private fun waitUntil(what: String, condition: () -> Boolean) =
        compose.awaitThat(what, timeoutMs = 30_000L, condition = condition)

    private fun shows(matcher: SemanticsMatcher) = waitUntil(matcher.description) {
        compose.exists(matcher, useUnmergedTree = true)
    }
}
