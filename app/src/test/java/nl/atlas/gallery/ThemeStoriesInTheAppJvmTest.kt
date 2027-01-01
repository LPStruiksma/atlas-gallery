package nl.atlas.gallery

import androidx.compose.ui.test.hasText
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurevisual.tags.TagHit
import nl.atlas.gallery.featurevisual.tags.TagMatrixCodec
import nl.atlas.gallery.featurevisual.tags.TagScorer
import nl.atlas.gallery.featurevisual.tags.store.TagRowKey
import nl.atlas.gallery.featurevisual.tags.store.TaggedRow
import nl.atlas.gallery.featurevisual.tags.store.VisualTagHook
import nl.atlas.gallery.featurevisual.tags.store.VisualTagStore
import nl.atlas.gallery.featurevisual.tags.store.VisualTagger
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** STORY-3 (#2533) in the real MainActivity: a story of the tags in the app's own tag store. Invented photos. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class ThemeStoriesInTheAppJvmTest : PersonYearsDriver(milaAndDaan() + walks(), { id ->
    if (id >= WALK) emptyList() else listOf(FakeFace(if (id <= MILAS) 0 else 1))
}, tags) {

    @After fun close() { store?.close(); store = null }

    @Test fun photosWithTheSameTagOverTheYearsAreAStoryAndOnesThatChangedAreNot() {
        openPeople()
        // The app opens its tags on a worker of its own, when it first needs them.
        waitFor("the tag store") { store != null }
        checkNotNull(store).apply {
            useFence(MATRIX.fence)
            putRows((WALK until WALK + WALKS).map { id ->
                val (key, revision) = people.keyAndRevision(id)
                TaggedRow(TagRowKey(key, TagRowKey.IMAGE_FRAME), revision, listOf(TagHit("dog", 0.5f, 0.1f)))
            } + (1L..MILAS).map { id ->
                val (key, _) = people.keyAndRevision(id)
                TaggedRow(TagRowKey(key, TagRowKey.IMAGE_FRAME), "of an earlier file", listOf(TagHit("cat", 0.5f, 0.1f)))
            })
        }
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
        waitFor("the dogs") { exists(hasText("Dogs")) }
        assertFalse(exists(hasText("Cats")))
        click("atlas-story-theme")
        waitFor("the player") { exists("atlas-story-pause") }
        turnThePhone()
        waitFor("the same story") { exists("atlas-story-pause") }
        // Everything it showed is gone in another app: the story goes too.
        libraryIs(library.pictures.filter { it.id < WALK })
        waitFor("no story any more") { !exists("atlas-story-pause") && !exists(hasText("Dogs")) }
    }

    private companion object {
        const val WALK = 100L
        const val WALKS = 12
        @Volatile var store: VisualTagStore? = null
        val MATRIX by lazy { TagMatrixCodec.decode(RuntimeEnvironment.getApplication().assets.open(VisualTagHook.MATRIX_ASSET).use { it.readBytes() }) }

        val tags get() = VisualTagHook(open = {
            VisualTagger(TagScorer(MATRIX), VisualTagStore(RuntimeEnvironment.getApplication()).also { store = it },
                clockElapsedMs = { 0L }, wallClockMs = { 0L })
        })

        /** Three photos, twenty minutes apart, on a day in each of four years. */
        fun walks(): List<ChangingPicture> = (0 until WALKS).map { n ->
            val day = LocalDate.now().minusYears(1L + n / 3).minusDays(70)
            ChangingPicture(WALK + n, "IMG_2533_$n.png", "Pictures/ATLAS-Walks/",
                day.atTime(10, 20 * (n % 3)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        }
    }
}
