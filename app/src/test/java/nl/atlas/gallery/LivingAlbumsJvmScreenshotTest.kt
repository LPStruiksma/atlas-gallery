package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.AtlasCollection
import nl.atlas.gallery.featurecollections.CollectionKind
import nl.atlas.gallery.featurecollections.LivingAlbumRuleBlock
import nl.atlas.gallery.featurecollections.LivingAlbumState
import nl.atlas.gallery.featurecollections.LivingPersonOption
import nl.atlas.gallery.featurecollections.LivingRule
import nl.atlas.gallery.featurecollections.LivingRulePerson
import nl.atlas.gallery.featurecollections.LivingRuleSheetContent
import nl.atlas.gallery.featurecollections.NewAlbumKind
import nl.atlas.gallery.featurecollections.NewAlbumSheetContent
import nl.atlas.gallery.featurecollections.UnsortedCollection
import nl.atlas.gallery.featurecollections.albumsHomeLeadingItems
import nl.atlas.gallery.featurecollections.livingAlbumSubtitle
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featurecollections.LivingFolderOption
import nl.atlas.gallery.featurecollections.LivingRuleFolder
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Calendar

/**
 * ORG-LIVE (#1788): JVM renders (1080 x 2340, light/dark, 100 %/200 % text) of
 * the living-album states the issue names, from the production composables:
 * New album with the kind choice, the rule sheet (zero, one and three rules,
 * typed search), the album head (saved with its "added this week" line, no matches,
 * 10k, pinned + unavailable, updating, failed, long name) and the Albums card.
 * The emulator journey renders the real Activity with the keyboard.
 *
 * Photos are the licence-clean stock copies from the reviewed design frames
 * (docs/design/org-live/photos, Unsplash licence); names and counts are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class LivingAlbumsJvmScreenshotTest {
    private val photoDir = File("../docs/design/org-live/photos")
    private val names = listOf("daan.jpg", "daan-lake.jpg", "daan-mist.jpg", "daan-dusk.jpg", "s-fjord.jpg",
        "s-shore.jpg", "s-waves.jpg", "s-bay.jpg", "s-coast.jpg", "s-river.jpg", "s-falls.jpg", "s-pebbles.jpg", "bo.jpg")
    private val bitmaps: Map<Long, ImageBitmap> by lazy {
        names.withIndex().associate { (index, name) ->
            val options = BitmapFactory.Options().apply { inSampleSize = 4 }
            (index + 1L) to BitmapFactory.decodeFile(File(photoDir, name).path, options).asImageBitmap()
        }
    }
    private val records = names.indices.map { MediaRecord(it + 1L, "content://media/external/images/media/${it + 1}",
        "IMG_${it + 1}.jpg", "DCIM/Camera/", 3_000_000L, 1_765_000_000_000L - it * 86_400_000L, false,
        volumeName = "external_primary", widthPixels = 4000, heightPixels = 3000) }

    private val daan = LivingRulePerson("k-daan", "Daan")
    private val mila = LivingRulePerson("k-mila", "Mila")
    private val people = listOf(LivingPersonOption("k-daan", "Daan", 862), LivingPersonOption("k-mila", "Mila", 1_204),
        LivingPersonOption("k-mumdad", "Mum and Dad", 431), LivingPersonOption("k-sanne", "Sanne", 207),
        LivingPersonOption("k-bo", "Bo", 311), LivingPersonOption("k-lucas", "Lucas", 96),
        LivingPersonOption("k-noor", "Noor", 80), LivingPersonOption("k-jip", "Jip", 64),
        LivingPersonOption("k-fenna", "Fenna van der Berg-Hoogendoorn", 12), LivingPersonOption("k-sem", "Sem", 9))
    private val nameOf: (String) -> String? = { key -> people.firstOrNull { it.key == key }?.name }
    private val twentyFourToTwentySix = SearchDateWindow(
        Calendar.getInstance().apply { clear(); set(2024, 0, 1) }.timeInMillis,
        Calendar.getInstance().apply { clear(); set(2027, 0, 1) }.timeInMillis)

    // Slice 2: folders and categories as the sheet gets them from the library.
    private val beach = LivingRuleFolder("Pictures/Beach/", "external_primary")
    private val folders = listOf(LivingFolderOption(LivingRuleFolder("DCIM/Camera/", "external_primary"), "Camera", 8_412),
        LivingFolderOption(LivingRuleFolder("WhatsApp/Media/WhatsApp Images/", "external_primary"), "WhatsApp Images", 2_930),
        LivingFolderOption(beach, "Beach", 486),
        LivingFolderOption(LivingRuleFolder("Pictures/Screenshots/", "external_primary"), "Screenshots", 377),
        LivingFolderOption(LivingRuleFolder("Download/", "external_primary"), "Download", 141),
        LivingFolderOption(LivingRuleFolder("DCIM/Bornholm 2025/", "external_primary"), "Bornholm 2025", 98))
    private val categories = listOf(SearchQuickFacet.FAVOURITES, SearchQuickFacet.SCREENSHOTS,
        SearchQuickFacet.THIS_MONTH_EARLIER_YEARS, SearchQuickFacet.LARGEST_FILES)

    private fun entry(title: String, shown: List<MediaRecord>, state: LivingAlbumState, notHere: Int = 0) =
        AlbumEntry(AtlasCollection(1, "uid-1", CollectionKind.LIVING, title, 1, 1), shown, shown.map { -1L }, notHere, state)

    private fun ready(rule: LivingRule, matches: Int, added: Int? = null, pinned: Set<Long> = emptySet()) =
        LivingAlbumState(rule, 1, LivingAlbumState.Phase.READY, matches, pinned.size, added,
            pinnedKeys = pinned.map { nl.atlas.gallery.featurecollections.MediaKey("external_primary", it) }.toSet())

    @Composable
    private fun Photo(record: MediaRecord, modifier: Modifier) {
        val bitmap = bitmaps[record.id]
        if (bitmap != null) Image(bitmap, null, modifier, contentScale = ContentScale.Crop)
        else Box(modifier.background(Color(0xFF8C9BB0)))
    }

    /** The album page as the app composes it: the shared header with the rule block, then photos. */
    @Composable
    private fun AlbumPage(entry: AlbumEntry, totalOverride: String? = null) {
        Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
            AtlasGalleryHeader(
                title = entry.title,
                subtitle = totalOverride ?: livingAlbumSubtitle(entry),
                onBack = {},
                wrapTitle = true,
                menuItems = listOf(AtlasHeaderMenuItem("Edit rules", "x", onClick = {})),
                orderLine = { LivingAlbumRuleBlock(entry, nameOf, onEditRules = {}, onRetry = {}) }
            )
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(entry.shown, key = { it.id }) { record ->
                    Photo(record, Modifier.aspectRatio(1f).clip(RoundedCornerShape(4.dp)))
                }
            }
        }
    }

    /** A sheet drawn over a dimmed page, as ModalBottomSheet shows it. */
    @Composable
    private fun SheetOver(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)), contentAlignment = Alignment.BottomCenter) {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(top = 24.dp)) { content() }
            }
        }
    }

    @Test fun render() {
        val shots = mutableListOf<JvmScreenshotPair>()
        val water = records.take(12)
        val rule = LivingRule(listOf(daan))
        val three = LivingRule(listOf(daan, mila), SearchPeopleMode.EITHER, twentyFourToTwentySix)
        for (scale in listOf(1f, 2f)) {
            val pct = (scale * 100).toInt()
            fun shot(name: String, content: @Composable () -> Unit) {
                shots += jvmScreenshot("orglive-1788-$name-$pct") {
                    val base = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) { content() }
                }
            }
            shot("new-album-kind") {
                SheetOver { NewAlbumSheetContent(emptyList(), {}, {}, {}, "Daan by the water", NewAlbumKind.LIVING, autoFocus = false) }
            }
            shot("rule-sheet-empty") {
                SheetOver { LivingRuleSheetContent("Choose a rule", "Save", LivingRule(), people, { null }, {}, {}) }
            }
            shot("rule-sheet-one") {
                SheetOver { LivingRuleSheetContent("Choose a rule", "Save", rule, people, { 862 }, {}, {}) }
            }
            shot("rule-sheet-three") {
                SheetOver { LivingRuleSheetContent("Edit rules", "Save rules", three, people, { 61 }, {}, {}) }
            }
            shot("rule-search") {
                SheetOver { LivingRuleSheetContent("Choose a rule", "Save", LivingRule(), people, { null }, {}, {},
                    initialTyped = "summer 2024") }
            }
            // Slice 2: a folder (place) rule and a category rule.
            shot("rule-sheet-folder") {
                SheetOver { LivingRuleSheetContent("Choose a rule", "Save", LivingRule(listOf(daan), folders = listOf(beach)),
                    people, { 214 }, {}, {}, folders = folders, categories = categories) }
            }
            shot("rule-sheet-category") {
                SheetOver { LivingRuleSheetContent("Edit rules", "Save rules", LivingRule(folders = listOf(beach),
                    category = SearchQuickFacet.FAVOURITES, mediaKind = SearchMediaKind.PHOTOS), people, { 57 }, {}, {},
                    folders = folders, categories = categories) }
            }
            shot("rule-search-folder") {
                SheetOver { LivingRuleSheetContent("Choose a rule", "Save", LivingRule(), people, { null }, {}, {},
                    initialTyped = "s", folders = folders, categories = categories) }
            }
            // Slice 3: the Search action and the name step that follows it.
            shot("search-save-living") {
                Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
                    LocalSearchControls(
                        filters = LocalSearchFacets(nativePersonKeys = setOf("k-daan"),
                            albumLocations = setOf(SearchAlbumLocation("external_primary", "Pictures/Beach/")),
                            kind = SearchMediaKind.PHOTOS),
                        people = emptyList(), history = EphemeralSearchHistory(), onlyTheseFacesAvailable = false,
                        onFiltersChange = {}, onSubmittedQuery = {}, onClearHistory = {},
                        namedPeople = listOf(SearchPerson("k-daan", "Daan"), SearchPerson("k-mila", "Mila")),
                        hasResults = true, onSaveAsLivingAlbum = {})
                }
            }
            shot("save-from-search-name") {
                SheetOver { NewAlbumSheetContent(emptyList(), {}, {}, {}, "Daan · Beach · Photos", NewAlbumKind.LIVING,
                    autoFocus = false, livingOnly = true) }
            }
            shot("album-saved") {
                AlbumPage(entry("Daan by the water", water, ready(rule, 37, added = 3, pinned = setOf(13L))))
            }
            shot("album-three-rules") {
                AlbumPage(entry("Mila and Daan by the lakes and the sea, every summer", water.take(9), ready(three, 61)))
            }
            shot("no-matches") {
                AlbumPage(entry("Japan, April 2027", emptyList(), ready(LivingRule(dateWindow = twentyFourToTwentySix), 0)))
            }
            shot("ten-thousand") {
                AlbumPage(entry("Every summer", water, ready(LivingRule(dateWindow = twentyFourToTwentySix), 10_248, added = 58)),
                    totalOverride = "Living album · 10.248 photos")
            }
            shot("unavailable-pinned") {
                AlbumPage(entry("Daan by the water", listOf(records[12]), LivingAlbumState(LivingRule(listOf(daan)), 1,
                    LivingAlbumState.Phase.UNAVAILABLE, 0, 1, null, listOf("Daan"), "Daan is no longer in People")))
            }
            shot("updating") {
                AlbumPage(entry("Daan by the water", water, LivingAlbumState(rule, 1, LivingAlbumState.Phase.UPDATING, 37, 0, 3)))
            }
            shot("update-failed") {
                AlbumPage(entry("Daan by the water", water, LivingAlbumState(rule, 1, LivingAlbumState.Phase.FAILED,
                    reason = "IllegalStateException: People index was closed")))
            }
            shot("albums-home") {
                val living = AlbumEntry(AtlasCollection(1, "u1", CollectionKind.LIVING, "Daan by the water", 1, 2),
                    water, water.map { -1L }, 0, ready(rule, 38, added = 3))
                val plain = AlbumEntry(AtlasCollection(2, "u2", CollectionKind.LIST, "Bo", 1, 1),
                    listOf(records[12]), listOf(1L), 0)
                Column(Modifier.padding(top = 24.dp)) {
                    AtlasGalleryHeader(title = "Albums", subtitle = "2 albums")
                    LazyVerticalGrid(GridCells.Adaptive(if (scale >= 1.5f) 140.dp else 96.dp),
                        Modifier.fillMaxSize().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        albumsHomeLeadingItems(listOf(living, plain), {}, {}, unsorted = {
                            UnsortedCollection(null, "1,204 photos not in any album", records.take(4), failed = false)
                                .Row({}) { record, modifier -> Photo(record, modifier) }
                        }) { record, modifier -> Photo(record, modifier) }
                    }
                }
            }
        }
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }
}
