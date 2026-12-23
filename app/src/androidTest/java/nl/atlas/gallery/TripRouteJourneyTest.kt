package nl.atlas.gallery

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.RestoredTripRoute
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPlaybackPosition
import nl.atlas.gallery.featurestories.StoryPlaybackState
import nl.atlas.gallery.featurestories.TripRoute
import nl.atlas.gallery.featurestories.buildTripRoute
import nl.atlas.gallery.featurestories.storyFingerprint
import nl.atlas.gallery.featurestories.tripDateTitle
import nl.atlas.gallery.featurestories.tripMetaLine
import nl.atlas.gallery.featurestories.tripPlayItems
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * TRIP-ROUTE (#1786) emulator journey on a synthetic six-day trip (stock
 * photos from androidTest assets, published to MediaStore and removed after):
 * the route page, 200 % text, a day's photos, Back to the marked day, "Play
 * the trip" with its between-days moments (with a stop, and N4 without one),
 * and the shared Stories loading state while a restored route waits (N5).
 */
@RunWith(AndroidJUnit4::class)
class TripRouteJourneyTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)
    private val trip = TripFixture()

    @Before fun publish() = trip.publish()
    @After fun remove() = trip.remove()

    @Test fun lightJourney() = journey("light", dark = false)
    @Test fun darkJourney() = journey("dark", dark = true)

    private fun journey(mode: String, dark: Boolean) {
        trip.mount(compose, dark)
        compose.tap(hasTestTag("atlas-story-trip"))
        await("atlas-trip-route")
        evidence("route", mode)

        trip.fontScale = 2f
        compose.waitForIdle()
        evidence("route-200", mode)
        trip.fontScale = 1f
        compose.waitForIdle()

        compose.onNodeWithTag("atlas-trip-days").performScrollToIndex(2)
        compose.tap(hasTestTag("atlas-trip-day-3"))
        await("atlas-trip-day-page")
        evidence("day", mode)

        compose.runOnIdle { trip.dispatcher!!.onBackPressed() }
        await("atlas-trip-route")
        compose.runOnIdle { assertEquals(3, trip.playback.route?.selectedDay) }
        evidence("route-selected", mode)

        // "Play the trip": the clock is held so each moment is captured at a known time.
        compose.tap(hasTestTag("atlas-trip-play"))
        await("atlas-story-player")
        compose.mainClock.autoAdvance = false
        try {
            compose.advanceVirtualTime(2_400)   // day 1's lede has passed: its first photo and day line
            await("atlas-story-day-line")
            evidence("play-photo", mode)
            stepInto(trip.firstIndexOfDay(3))   // the line travels from day 2 to day 3
            compose.advanceVirtualTime(600)    // inside the 1 s (Remove animations) or 1.6 s moment
            await("atlas-trip-between")
            evidence("play-between", mode)
            stepInto(trip.firstIndexOfDay(4))   // N4: day 4 has no location, lede only
            compose.advanceVirtualTime(600)
            await("atlas-trip-between")
            evidence("play-no-location", mode)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.tap(hasTestTag("atlas-story-close"))
        await("atlas-trip-route")
        compose.runOnIdle { assertEquals(4, trip.playback.route?.selectedDay) }
    }

    @Test fun restoredRouteWaitsOnTheStoriesLoadingState() {
        trip.mount(compose, dark = false, withDeck = false)
        compose.runOnIdle {
            trip.playback.restoreRoute(RestoredTripRoute(trip.card.key, storyFingerprint(trip.card), 2, null))
        }
        await("atlas-stories-planning")
        await("atlas-quiet-loading-line")   // the line appears after the shared 300 ms quiet period
        evidence("loading", "light")
        compose.runOnIdle { trip.deck = trip.liveDeck }
        await("atlas-trip-route")
        compose.runOnIdle { assertEquals(2, trip.playback.route?.selectedDay) }
    }

    /** Steps forward into [index] from the moment before it, as "next" does (a jump shows no between-days moment). */
    private fun stepInto(index: Int) {
        set(index - 1)
        set(index)
    }

    private fun set(index: Int) {
        compose.runOnIdle {
            trip.playback.position = StoryPlaybackPosition(TRIP_GRANT, TRIP_REVISION, trip.card.key, index, playing = true)
        }
        // The clock is held: let one frame pass so this moment is composed before the next step.
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val moment = "Moment ${index + 1} of ${trip.card.items.size}"
        compose.awaitThat("player on $moment", 10_000L) {
            compose.onAllNodes(hasContentDescription(moment)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun await(tag: String) =
        compose.awaitThat("node $tag", 15_000L) {
            compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

    private fun evidence(state: String, mode: String) {
        // Also with the clock held: the window draws on the real vsync after composition, so
        // wait until the screen itself has caught up and holds still (it cannot move meanwhile).
        compose.waitForIdle()
        compose.awaitScreenStill("trip route $state")
        saveUiEvidence("trip-route-1786-$state-$mode.png")
    }
}

/** N5: landscape puts the map beside the header and the day strip. */
@RunWith(AndroidJUnit4::class)
class TripRouteLandscapeTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape = true)).around(compose)
    private val trip = TripFixture()

    @Before fun publish() = trip.publish()
    @After fun remove() = trip.remove()

    @Test fun lightLandscape() = landscape("light", false)
    @Test fun darkLandscape() = landscape("dark", true)

    private fun landscape(mode: String, dark: Boolean) {
        trip.mount(compose, dark)
        // #1934: in landscape the whole tile (220 dp cover + title + caption) is taller
        // than the grid's viewport, so tap() refuses it whole. Tap its cover label
        // instead, which lies inside the clickable tile and fits on screen.
        compose.tap(hasText("${trip.card.items.size} moments") and
            hasAnyAncestor(hasTestTag("atlas-story-trip")), useUnmergedTree = true)
        compose.awaitThat("route page", 15_000L) {
            compose.onAllNodes(hasTestTag("atlas-trip-route")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.awaitScreenStill("trip route landscape")
        saveUiEvidence("trip-route-1786-landscape-$mode.png")
    }
}

internal const val TRIP_GRANT = "grant1786"
internal const val TRIP_REVISION = "revision1786"

/** A synthetic Iceland trip: six days, five with a place, day 4 without (N4). */
internal class TripFixture {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.systemDefault()
    private val created = mutableListOf<Uri>()
    var fontScale by mutableStateOf(1f)
    var deck: StoryDeck? by mutableStateOf(null)
    val playback = StoryPlaybackState()
    var dispatcher: OnBackPressedDispatcher? = null
    lateinit var route: TripRoute
    lateinit var card: StoryCard
    lateinit var liveDeck: StoryDeck

    private val days = listOf(
        Triple(64.1466, -21.9426, listOf("p1019", "p612", "p1053")),
        Triple(64.2559, -21.1299, listOf("p938", "p1044", "p557")),
        Triple(63.4186, -19.0060, listOf("p1035", "p509", "p928")),
        Triple(null, null, listOf("p573", "p1039")),
        Triple(64.0784, -16.2306, listOf("p1018", "p1052", "p515")),
        Triple(65.6039, -16.9961, listOf("p969", "p964", "p1036")),
    )

    fun publish() {
        val start = LocalDate.of(2025, 3, 7)
        val media = days.flatMapIndexed { d, (lat, lon, photos) ->
            photos.mapIndexed { i, name ->
                StoryMedia(insert(name).toString(),
                    start.plusDays(d.toLong()).atTime(9 + 2 * i, 0).atZone(zone).toInstant().toEpochMilli(),
                    isFavorite = i == 1, latitude = lat?.plus(i * 0.002), longitude = lon)
            }
        }
        route = requireNotNull(buildTripRoute(media, zone))
        card = StoryCard(key = "trip:" + route.firstDate + ":" + route.lastDate,
            title = tripDateTitle(route.firstDate, route.lastDate), caption = tripMetaLine(route),
            kind = StoryKind.TRIP, items = tripPlayItems(route), route = route)
        liveDeck = StoryDeck(TRIP_GRANT, TRIP_REVISION, listOf(card))
    }

    fun firstIndexOfDay(day: Int): Int = card.items.indexOfFirst { route.dayOf(it.uri)?.number == day }

    fun mount(compose: androidx.compose.ui.test.junit4.ComposeContentTestRule, dark: Boolean, withDeck: Boolean = true) {
        deck = if (withDeck) liveDeck else null
        compose.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            AtlasEvidenceHarness(dark = dark) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    AtlasStoriesScreen(deck = deck, currentGrantEpoch = TRIP_GRANT, currentCatalogRevision = TRIP_REVISION,
                        playback = playback, onBack = {}, onOpenMedia = {})
                }
            }
        }
    }

    private fun insert(name: String): Uri {
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "trip-1786-$name-${created.size}.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-Trip1786/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        requireNotNull(context.contentResolver.openOutputStream(uri)).use { out ->
            assets.open("trip-route/$name.jpg").use { it.copyTo(out) }
        }
        check(context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1)
        return uri
    }

    fun remove() {
        created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }
}
