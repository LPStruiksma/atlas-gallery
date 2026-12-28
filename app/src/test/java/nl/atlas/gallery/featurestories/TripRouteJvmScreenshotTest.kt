package nl.atlas.gallery.featurestories

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TRIP-ROUTE (#1786) JVM renders of every state in the design frames, on a
 * synthetic Iceland trip with licensed stock photos (test resources).
 * Output: app/build/outputs/roborazzi/trip-route-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class TripRouteJvmScreenshotTest {
    private val coast by lazy {
        File("src/main/assets/maps/ne_50m_land.bin").inputStream().use { TripCoastline.decode(it) }
    }

    @Test fun routePage() = shot("trip-route-page") { RoutePage(iceland()) }
    @Test fun routePageSelectedDay() = shot("trip-route-selected") { RoutePage(iceland(), selectedDay = 5) }
    @Test fun routePage200() = shot("trip-route-page-200") { Scaled(2f) { RoutePage(iceland()) } }
    @Config(qualifiers = "w360dp-h1500dp-480dpi")
    @Test fun routePage200Whole() = shot("trip-route-page-200-whole") { Scaled(2f) { RoutePage(iceland()) } }
    @Test fun longTitle() = shot("trip-route-long-title") {
        RoutePage(iceland(LocalDate.of(2025, 9, 28)))
    }
    @Config(qualifiers = "w780dp-h360dp-480dpi")
    @Test fun landscape() = shot("trip-route-landscape") { RoutePage(iceland(), selectedDay = 3) }
    @Test fun dayPage() = shot("trip-route-day") { trip ->
        TripDayPage(trip.card, trip.route, 3, onBack = {}, onOpenMedia = {}, photo = photo)
    }
    @Test fun dayPage200() = shot("trip-route-day-200") { trip ->
        Scaled(2f) { TripDayPage(trip.card, trip.route, 3, onBack = {}, onOpenMedia = {}, photo = photo) }
    }
    @Test fun betweenDaysWithStop() = shot("trip-route-between") { trip ->
        Player { TripBetweenDays(trip.route, trip.route.days[2], 0.6f, coast, photo) }
    }
    @Test fun betweenDaysNoLocation() = shot("trip-route-between-no-location") { trip ->
        Player { TripBetweenDays(trip.route, trip.route.days[3], 1f, coast, photo) }
    }
    @Test fun progressGroupedByDay() = shot("trip-route-progress") { trip ->
        val play = tripPlayItems(trip.route)
        val days = play.map { trip.route.dayOf(it.uri)!!.number }
        Player { Box(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            TripProgress(days, index = days.indexOf(3) + 1)
        } }
    }

    // ------------------------------------------------------------------ fixtures

    private class Trip(val route: TripRoute, val card: StoryCard)

    private fun shot(name: String, content: @Composable (Trip) -> Unit) {
        val trip = iceland()
        val pair = jvmScreenshot(name) { content(trip) }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    @Composable private fun RoutePage(trip: Trip, selectedDay: Int? = null) =
        TripRoutePage(trip.card, trip.route, selectedDay, onBack = {}, onOpenDay = {}, onPlay = {},
            coastline = coast, photo = photo)

    @Composable private fun Scaled(scale: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { content() }
    }

    @Composable private fun Player(content: @Composable () -> Unit) =
        Box(Modifier.fillMaxSize().background(Color.Black)) { content() }

    private val photo: TripPhoto = { media, modifier ->
        val id = media.uri.substringAfter("trip://").substringBefore('/')
        val bitmap = bitmaps.getOrPut(id) {
            javaClass.getResourceAsStream("/trip-route/$id.jpg")!!.use { BitmapFactory.decodeStream(it) }
        }
        Image(bitmap.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    }
    private val bitmaps = HashMap<String, android.graphics.Bitmap>()

    private fun iceland(start: LocalDate = LocalDate.of(2025, 3, 7)): Trip {
        val zone = ZoneId.of("Atlantic/Reykjavik")
        val days = listOf(
            Triple(64.1466 to -21.9426, listOf("p1019", "p612", "p1053"), 38),
            Triple(64.2559 to -21.1299, listOf("p938", "p1044", "p557"), 31),
            Triple(63.4186 to -19.0060, listOf("p1035", "p509", "p928", "p1022", "p908"), 44),
            Triple(null, listOf("p573", "p1039"), 12),
            Triple(64.0784 to -16.2306, listOf("p1018", "p1052", "p515"), 40),
            Triple(65.6039 to -16.9961, listOf("p969", "p964", "p1036", "p559", "p905", "p901"), 26),
        )
        val media = days.flatMapIndexed { d, (where, photos, count) ->
            (0 until count).map { i ->
                StoryMedia("trip://${photos[i % photos.size]}/$d-$i",
                    start.plusDays(d.toLong()).atTime(8, 0).plusMinutes(i * 17L).atZone(zone).toInstant().toEpochMilli(),
                    isFavorite = i == 1, latitude = where?.first?.plus(i * 0.0004), longitude = where?.second,
                    aspect = if (i % 5 == 2) 0.75f else 1.5f)
            }
        }
        val route = buildTripRoute(media, zone)!!
        val card = StoryCard(key = "trip:x", title = tripDateTitle(route.firstDate, route.lastDate),
            caption = tripMetaLine(route), kind = StoryKind.TRIP, items = tripPlayItems(route), route = route)
        return Trip(route, card)
    }
}
