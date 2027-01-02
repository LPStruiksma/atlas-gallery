package nl.atlas.gallery.featurestories

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import nl.atlas.gallery.CoverableBackHandler
import nl.atlas.gallery.featuredesign.AtlasTokens
import kotlin.math.min

/*
 * TRIP-ROUTE (#1786) screens, drawn to the frames that passed design
 * preflight (docs/design/trip-route-1786/, PR #1896) and Review's build notes
 * N1-N5. Atlas Editorial (direction C): Funnel type, paper and ink, one lapis
 * action. Photos are drawn through [TripPhoto] so tests can paint stills.
 */

/** Draws one photo cropped into [modifier]. The default loads the content URI. */
typealias TripPhoto = @Composable (media: StoryMedia, modifier: Modifier) -> Unit

val DefaultTripPhoto: TripPhoto = { media, modifier ->
    AsyncImage(model = Uri.parse(media.uri), contentDescription = null,
        contentScale = ContentScale.Crop, modifier = modifier)
}

/** Editorial colours for the current theme. */
internal class TripColors(val dark: Boolean) {
    val ground = if (dark) AtlasTokens.Colors.Dark.Ground else AtlasTokens.Colors.Editorial.LightPaper
    val rule = if (dark) AtlasTokens.Colors.Editorial.DarkRule else AtlasTokens.Colors.Editorial.LightRule
    val ink = if (dark) AtlasTokens.Colors.Dark.Ink else AtlasTokens.Colors.Light.Ink
    val ink2 = if (dark) AtlasTokens.Colors.Dark.InkSecondary else AtlasTokens.Colors.Light.InkSecondary
    val brandText = if (dark) AtlasTokens.Colors.Dark.BrandText else AtlasTokens.Colors.Light.BrandText
    val brandFill = if (dark) AtlasTokens.Colors.Dark.BrandFill else AtlasTokens.Colors.Light.BrandFill
    val onBrand = AtlasTokens.Colors.Light.OnBrand
    // N1: land a ground→rule blend one step stronger than the frames; coast between rule and ink2.
    val land = lerp(ground, rule, if (dark) 0.75f else 0.85f)
    val coast = lerp(rule, ink2, if (dark) 0.25f else 0.35f)
    val ring = if (dark) AtlasTokens.Colors.Dark.Ink else Color.White

    companion object {
        /** The player is black in both themes. */
        val Player = TripColors(dark = true)
    }
}

@Composable
internal fun tripColors(): TripColors {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return remember(dark) { TripColors(dark) }
}

@Composable
private fun displayStyle(size: Int, weight: FontWeight = FontWeight.Bold, tracking: Float = -0.045f): TextStyle =
    MaterialTheme.typography.displaySmall.copy(fontSize = size.sp, lineHeight = (size + 2).sp,
        fontWeight = weight, letterSpacing = tracking.em)

/** The coastline, loaded once per process; null until ready (the route draws without it). */
@Composable
internal fun rememberCoastline(): List<CoastRing>? {
    val context = LocalContext.current
    // Once decoded, the land is there from the first frame (the player's between-days
    // moment would otherwise flash without it).
    val rings by produceState(TripCoastline.cachedOrNull(), context) {
        if (value != null) return@produceState
        value = runCatching { TripCoastline.load(context) }
            .onFailure { android.util.Log.w("AtlasTripRoute", "Coastline asset not loaded", it) }
            .getOrNull()
    }
    return rings
}

// ------------------------------------------------------------------ route page

/**
 * The route page: Editorial headline, the route as the hero, "Follow the
 * route" and the pinned "Play the trip". [selectedDay] is the day last
 * opened or played; it is marked and scrolled into view (frame 02).
 */
@Composable
fun TripRoutePage(
    card: StoryCard,
    route: TripRoute,
    selectedDay: Int?,
    onBack: () -> Unit,
    onOpenDay: (Int) -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    coastline: List<CoastRing>? = rememberCoastline(),
    photo: TripPhoto = DefaultTripPhoto
) {
    CoverableBackHandler(onBack = onBack)
    val c = tripColors()
    BoxWithConstraints(modifier.fillMaxSize().background(c.ground).testTag("atlas-trip-route")) {
        val landscape = maxWidth > maxHeight && maxWidth >= 560.dp
        if (landscape) {
            // N5: in landscape the map sits beside the header and the strip.
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(0.46f).fillMaxHeight().statusBarsPadding()
                    .verticalScroll(rememberScrollState())) {
                    BackRow(c, onBack)
                    TripHeader(card.title, route, c, sub = false)
                    Spacer(Modifier.height(16.dp))
                    DayStrip(route, selectedDay, c, onOpenDay, photo)
                    Spacer(Modifier.height(16.dp))
                    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
                // The route and "Play the trip" share the right pane, so the strip is never covered.
                Box(Modifier.weight(0.54f).fillMaxHeight()) {
                    RouteMap(route, coastline, c, selectedDay, onOpenDay, photo,
                        Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 72.dp))
                    PlayButton(c, onPlay, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding()) {
                BackRow(c, onBack)
                TripHeader(card.title, route, c, sub = false)
                RouteMap(route, coastline, c, selectedDay, onOpenDay, photo,
                    Modifier.fillMaxWidth().height(300.dp))
                // N2: at least 16 dp between the lowest map label and the heading, at any font scale.
                Spacer(Modifier.height(16.dp))
                DayStrip(route, selectedDay, c, onOpenDay, photo)
                Spacer(Modifier.height(104.dp))
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
            PlayButton(c, onPlay, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }
}

@Composable
private fun BackRow(c: TripColors, onBack: () -> Unit) {
    Box(Modifier.padding(start = 8.dp, top = 4.dp)) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("atlas-trip-back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Stories", tint = c.ink)
        }
    }
}

/**
 * Headline block. The name takes up to 2 lines at 52 sp (N3) and then
 * ellipsizes; the month line sits on its baseline when it fits, else on its
 * own line. Sub-pages use 32 sp.
 */
@Composable
internal fun TripHeader(fullTitle: String, route: TripRoute, c: TripColors, sub: Boolean, meta: Boolean = !sub) {
    val titleStyle = displayStyle(if (sub) 32 else 52).copy(color = c.ink)
    val sideStyle = displayStyle(22, FontWeight.Light, -0.01f).copy(color = c.ink2)
    val side = if (sub) route.firstDate.year.toString() else tripMonthLine(route.firstDate, route.lastDate)
    val measurer = rememberTextMeasurer()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        .semantics(mergeDescendants = true) { heading() }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val maxPx = constraints.maxWidth
            // N3: up to two lines at full size, wrapping only between words. When the full
            // month names would split a word ("28 Septembe|r"), the short ones are used.
            val (title, titleLayout) = remember(fullTitle, titleStyle, maxPx) {
                fun layout(t: String) = measurer.measure(t, titleStyle, maxLines = 2,
                    constraints = Constraints(maxWidth = maxPx))
                val full = layout(fullTitle)
                if (wrapsBetweenWords(fullTitle, full)) return@remember fullTitle to full
                val short = tripDateTitle(route.firstDate, route.lastDate, shortMonths = true)
                val shortLayout = layout(short)
                if (fullTitle == tripDateTitle(route.firstDate, route.lastDate) &&
                    wrapsBetweenWords(short, shortLayout)) short to shortLayout else fullTitle to full
            }
            val sideLayout = remember(side, sideStyle) { measurer.measure(side, sideStyle) }
            val gap = with(LocalDensity.current) { 16.dp.roundToPx() }
            val lastLineWidth = titleLayout.getLineRight(titleLayout.lineCount - 1).toInt()
            val sameLine = titleLayout.lineCount == 1 && !titleLayout.hasVisualOverflow &&
                lastLineWidth + gap + sideLayout.size.width <= maxPx
            if (sameLine) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(title, style = titleStyle, maxLines = 1, modifier = Modifier.weight(1f).alignByBaseline())
                    Text(side, style = sideStyle, maxLines = 1, modifier = Modifier.alignByBaseline())
                }
            } else {
                Column {
                    Text(title, style = titleStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(side, style = sideStyle)
                }
            }
        }
        if (meta) {
            Spacer(Modifier.height(6.dp))
            Text(tripMetaLine(route), style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp, lineHeight = 20.sp, color = c.ink2))
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.rule))
    }
}

/** True when [layout] fits its lines and every line break falls between words. */
private fun wrapsBetweenWords(text: String, layout: androidx.compose.ui.text.TextLayoutResult): Boolean {
    if (layout.hasVisualOverflow) return false
    for (line in 0 until layout.lineCount - 1) {
        val end = layout.getLineEnd(line)
        if (end <= 0 || end >= text.length) continue
        if (!text[end - 1].isWhitespace() && !text[end].isWhitespace()) return false
    }
    return true
}

@Composable
private fun PlayButton(c: TripColors, onPlay: () -> Unit, modifier: Modifier) {
    Box(modifier.background(Brush.verticalGradient(0f to c.ground.copy(alpha = 0f), 0.4f to c.ground))
        .navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(50))
            .background(c.brandFill).clickable(role = Role.Button, onClick = onPlay)
            .padding(horizontal = 20.dp, vertical = 12.dp).testTag("atlas-trip-play"),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = c.onBrand, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Play the trip", style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, color = c.onBrand))
        }
    }
}

// ------------------------------------------------------------------ the map

/** The land rings that touch [projection]'s view, clipped to it (with a small margin), in px. */
internal fun tripLandPath(coastline: List<CoastRing>, projection: TripProjection, px: Float): Path {
    val land = Path()
    val margin = 8f
    val box = floatArrayOf(-margin, -margin, projection.width + margin, projection.height + margin)
    for (ring in coastline) {
        if (ring.maxLat < projection.minLat || ring.minLat > projection.maxLat) continue
        for (turn in intArrayOf(0, -360, 360)) {
            if (ring.maxLon + turn < projection.minLon || ring.minLon + turn > projection.maxLon) continue
            val pts = ring.points
            val xy = FloatArray(pts.size)
            var i = 0
            while (i < pts.size) {
                xy[i] = projection.xRaw(pts[i].toDouble() + turn)
                xy[i + 1] = projection.y(pts[i + 1].toDouble())
                i += 2
            }
            val clipped = clipPolygon(xy, box)
            if (clipped.size < 6) continue
            land.moveTo(clipped[0] * px, clipped[1] * px)
            var j = 2
            while (j < clipped.size) { land.lineTo(clipped[j] * px, clipped[j + 1] * px); j += 2 }
            land.close()
        }
    }
    return land
}

/** Sutherland–Hodgman: [xy] (interleaved x, y) clipped to the rectangle [box] (l, t, r, b). */
internal fun clipPolygon(xy: FloatArray, box: FloatArray): FloatArray {
    var input = xy
    for (edge in 0 until 4) {
        val n = input.size / 2
        if (n == 0) break
        val out = FloatArrayList(input.size + 8)
        fun inside(x: Float, y: Float) = when (edge) {
            0 -> x >= box[0]; 1 -> y >= box[1]; 2 -> x <= box[2]; else -> y <= box[3]
        }
        fun cross(ax: Float, ay: Float, bx: Float, by: Float) {
            val t = when (edge) {
                0 -> (box[0] - ax) / (bx - ax); 1 -> (box[1] - ay) / (by - ay)
                2 -> (box[2] - ax) / (bx - ax); else -> (box[3] - ay) / (by - ay)
            }
            out.add(ax + (bx - ax) * t, ay + (by - ay) * t)
        }
        var px = input[2 * n - 2]; var py = input[2 * n - 1]
        var pIn = inside(px, py)
        for (k in 0 until n) {
            val x = input[2 * k]; val y = input[2 * k + 1]
            val cIn = inside(x, y)
            if (cIn) {
                if (!pIn) cross(px, py, x, y)
                out.add(x, y)
            } else if (pIn) cross(px, py, x, y)
            px = x; py = y; pIn = cIn
        }
        input = out.toArray()
    }
    return input
}

private class FloatArrayList(capacity: Int) {
    private var data = FloatArray(maxOf(capacity, 8))
    private var size = 0
    fun add(x: Float, y: Float) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = x; data[size++] = y
    }
    fun toArray(): FloatArray = data.copyOf(size)
}

/** How the player draws the route between two days. */
internal class TripTravel(
    /** Index into [TripRoute.stops] of the stop being left. */
    val fromStop: Int,
    /** 0..1 along the leg to the next stop. */
    val fraction: Float
)

/**
 * The route: offline coastline, a straight dotted line through the stops in
 * day order, an exact point per stop and its round day cover on a leader.
 * Covers are the targets (56 dp); the line and the land are decoration.
 */
@Composable
internal fun RouteMap(
    route: TripRoute,
    coastline: List<CoastRing>?,
    c: TripColors,
    selectedDay: Int?,
    onOpenDay: ((Int) -> Unit)?,
    photo: TripPhoto,
    modifier: Modifier,
    travel: TripTravel? = null,
    backdrop: Color = c.ground
) {
    val stops = route.stops
    val density = LocalDensity.current
    val labelScale = min(density.fontScale, 1.5f)   // map labels capped at 150 %, like chip labels
    val labelSize = 12.5f * labelScale
    BoxWithConstraints(modifier.semantics { contentDescription = "Route map, ${plural(stops.size, "stop")}" }) {
        val w = maxWidth.value
        val h = maxHeight.value
        val coverR = 26f
        val labelH = labelSize * 1.35f
        val projection = remember(route, w, h, labelScale) {
            TripProjection(stops.map { it.stop!! }, w, h, padX = coverR + 18f, padY = coverR + labelH + 20f)
        }
        val placed = remember(projection, labelScale) {
            val pts = stops.map { it.number to (projection.x(it.stop!!.longitude) to projection.y(it.stop.latitude)) }
            placeTripStops(pts, w, h, coverR, labelH, labelWidth = 48f * labelScale)
        }
        val nextIndex = travel?.let { it.fromStop + 1 }
        // Built once per map size: only the rings near the view, clipped to it, so the
        // path stays small (Afro-Eurasia alone has 10k points) and frames stay cheap.
        val land = remember(coastline, projection, density.density) {
            coastline?.let { tripLandPath(it, projection, density.density) }
        }
        // No offscreen layer (#1918): a clip rect keeps the land path's 8 dp overhang inside the
        // map, and the edge fade is drawn in the solid [backdrop] colour over the land, which
        // gives the same pixels without a full-size buffer per frame.
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            val px = density.density
            if (land != null) {
                drawPath(land, c.land)
                drawPath(land, c.coast, style = Stroke(width = 0.8f * px, join = StrokeJoin.Round))
                // Land fades out over 28 dp at the top and bottom edges: no hard cut.
                val fade = 28f * px
                drawRect(Brush.verticalGradient(0f to backdrop, 1f to backdrop.copy(alpha = 0f),
                    startY = 0f, endY = fade), size = Size(size.width, fade))
                drawRect(Brush.verticalGradient(0f to backdrop.copy(alpha = 0f), 1f to backdrop,
                    startY = size.height - fade, endY = size.height),
                    topLeft = Offset(0f, size.height - fade), size = Size(size.width, fade))
            }
            val points = placed.map { Offset(it.pointX * px, it.pointY * px) }
            val dots = PathEffect.dashPathEffect(floatArrayOf(0.01f, 5.2f * px))
            fun line(from: Int, to: Int): Path = Path().apply {
                moveTo(points[from].x, points[from].y)
                for (i in from + 1..to) lineTo(points[i].x, points[i].y)
            }
            if (points.size >= 2) {
                if (travel == null) {
                    drawPath(line(0, points.lastIndex), c.ink2,
                        style = Stroke(width = 2.4f * px, cap = StrokeCap.Round, pathEffect = dots))
                } else {
                    val from = travel.fromStop.coerceIn(0, points.lastIndex)
                    val to = (from + 1).coerceAtMost(points.lastIndex)
                    val marker = points[from] + (points[to] - points[from]) * travel.fraction
                    if (to < points.lastIndex || travel.fraction < 1f) {
                        drawPath(line(from, points.lastIndex), c.ink2.copy(alpha = 0.8f),
                            style = Stroke(width = 2.4f * px, cap = StrokeCap.Round, pathEffect = dots))
                    }
                    val done = line(0, from).apply { lineTo(marker.x, marker.y) }
                    drawPath(done, c.brandText, style = Stroke(width = 2.6f * px, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    if (travel.fraction < 1f) {
                        drawCircle(c.brandText.copy(alpha = 0.25f), 9f * px, marker)
                        drawCircle(c.brandText, 5f * px, marker)
                    }
                }
            }
            placed.forEachIndexed { i, s ->
                val cover = Offset(s.coverX * px, s.coverY * px)
                val r = (coverR + if (i == nextIndex) 6f else 0f) * px
                val d = cover - points[i]
                val len = d.getDistance().coerceAtLeast(1f)
                drawLine(c.ink2, points[i], points[i] + d * ((len - r - 2 * px) / len), strokeWidth = 1f * px)
                drawCircle(c.ground, 3.6f * px + 1.6f * px, points[i])
                drawCircle(c.ink, 3.6f * px, points[i])
            }
        }
        placed.forEachIndexed { i, s ->
            val day = stops[i]
            val selected = selectedDay == day.number || i == nextIndex
            val dim = nextIndex != null && i > nextIndex
            val r = coverR + if (i == nextIndex) 6f else 0f
            val target = (r * 2 + 4).coerceAtLeast(56f)
            val description = "Day ${day.number}, ${tripWeekday(day)} ${tripDayCountLine(day)}"
            Box(Modifier.offset((s.coverX - target / 2).dp, (s.coverY - target / 2).dp).size(target.dp)
                .graphicsLayer { alpha = if (dim) 0.45f else 1f }
                .then(if (onOpenDay != null) Modifier.clickable(role = Role.Button) { onOpenDay(day.number) }
                    .semantics { contentDescription = description } else Modifier)
                .testTag("atlas-trip-stop-${day.number}"),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size((r * 2).dp).shadow(3.dp, CircleShape).clip(CircleShape)) {
                    photo(day.cover, Modifier.fillMaxSize().clip(CircleShape))
                    Box(Modifier.fillMaxSize().border(if (selected) 3.dp else 2.5.dp,
                        if (selected) c.brandFill else c.ring, CircleShape))
                }
            }
            val labelTop = if (s.labelAbove) s.coverY - r - 4 - labelH else s.coverY + r + 4
            Text("Day ${day.number}",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = (labelSize / density.fontScale).sp, lineHeight = (labelH / density.fontScale).sp,
                    color = if (selected) c.brandText else c.ink, textAlign = TextAlign.Center,
                    shadow = Shadow(c.ground, blurRadius = 6f)),
                maxLines = 1,
                modifier = Modifier.offset((s.coverX - 40).dp, labelTop.dp).width(80.dp)
                    .graphicsLayer { alpha = if (dim) 0.45f else 1f }
                    .semantics { })
        }
    }
}

// ------------------------------------------------------------------ the day strip

@Composable
private fun DayStrip(route: TripRoute, selectedDay: Int?, c: TripColors, onOpenDay: (Int) -> Unit, photo: TripPhoto) {
    Text("Follow the route", style = displayStyle(18, FontWeight.Bold, -0.015f).copy(color = c.ink),
        modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() })
    Spacer(Modifier.height(12.dp))
    val state = rememberLazyListState()
    LaunchedEffect(selectedDay) {
        val index = route.days.indexOfFirst { it.number == selectedDay }
        if (index > 0) state.scrollToItem(index, scrollOffset = -80)
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("atlas-trip-days")) {
        itemsIndexed(route.days, key = { _, d -> d.number }) { _, day ->
            DayCard(day, selectedDay == day.number, c, onOpenDay, photo)
        }
    }
}

@Composable
private fun DayCard(day: TripDay, selected: Boolean, c: TripColors, onOpenDay: (Int) -> Unit, photo: TripPhoto) {
    val scale = LocalDensity.current.fontScale
    val width = if (scale > 1.3f) 200.dp else 140.dp
    val label = "Day ${day.number}, ${tripDayCountLine(day)}" + if (day.stop == null) ", no location" else ""
    Column(Modifier.width(width).clickable(role = Role.Button) { onOpenDay(day.number) }
        .semantics(mergeDescendants = true) { contentDescription = label }
        .testTag("atlas-trip-day-${day.number}")) {
        Box(Modifier.fillMaxWidth().height(width * 2 / 3)
            .then(if (selected) Modifier.border(2.5.dp, c.brandFill, RoundedCornerShape(6.dp)).padding(2.5.dp) else Modifier)
            .clip(RoundedCornerShape(4.dp))) {
            photo(day.cover, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(8.dp))
        Text("Day ${day.number}", style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp,
            color = if (selected) c.brandText else c.ink))
        Text(tripDayCountLine(day), style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp,
            lineHeight = 17.sp, color = c.ink2))
        if (day.stop == null) {
            Text("No location", style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp,
                lineHeight = 17.sp, color = c.ink2))
        }
    }
}

// ------------------------------------------------------------------ a day of the trip

/**
 * One day of the trip, in the Pictures day grammar: sub-page headline, the
 * day lede, a hero and justified real-shape rows. Tapping a photo opens the
 * shared viewer.
 */
@Composable
fun TripDayPage(
    card: StoryCard,
    route: TripRoute,
    dayNumber: Int,
    onBack: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    photo: TripPhoto = DefaultTripPhoto
) {
    CoverableBackHandler(onBack = onBack)
    val c = tripColors()
    val day = route.days.firstOrNull { it.number == dayNumber } ?: route.days.first()
    BoxWithConstraints(modifier.fillMaxSize().background(c.ground).testTag("atlas-trip-day-page")) {
        val contentWidth = maxWidth - 40.dp
        val hero = day.media.size >= 3
        val rest = if (hero) day.media.filter { it.uri != day.cover.uri } else day.media
        val rows = remember(day, contentWidth) { justifiedRows(rest, contentWidth.value, 112f, 2f) }
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { BackRow(c, onBack) }
            item { TripHeader(card.title, route, c, sub = true) }
            item { DayLede(day, route, c) }
            if (hero) item {
                Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(214.dp).clip(RoundedCornerShape(4.dp))
                    .clickable(role = Role.Button) { onOpenMedia(day.cover.uri) }
                    .semantics { contentDescription = "Photo 1 of ${day.media.size}" }) {
                    photo(day.cover, Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(2.dp))
            }
            itemsIndexed(rows) { _, row ->
                Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(row.height.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    row.items.forEachIndexed { k, item ->
                        Box(Modifier.width(row.widths[k].dp).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) { onOpenMedia(item.uri) }) {
                            photo(item, Modifier.fillMaxSize())
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
            item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}

@Composable
private fun DayLede(day: TripDay, route: TripRoute, c: TripColors) {
    val number = day.date.dayOfMonth.toString()
    val line1 = "${tripWeekday(day)}, day ${day.number} of ${route.days.size}"
    val counts = buildList {
        if (day.photoCount > 0) add(plural(day.photoCount, "photo"))
        if (day.videoCount > 0) add(plural(day.videoCount, "video"))
    }.joinToString(" and ")
    val numberStyle = displayStyle(44, FontWeight.Light, -0.02f).copy(color = c.brandText)
    val l1 = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, color = c.ink)
    val l2 = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, color = c.ink2)
    val stacked = LocalDensity.current.fontScale > 1.3f
    Box(Modifier.padding(horizontal = 20.dp, vertical = 18.dp).semantics(mergeDescendants = true) { }) {
        if (stacked) {
            Column { Text(number, style = numberStyle); Text(line1, style = l1); Text(counts, style = l2) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(number, style = numberStyle)
                Spacer(Modifier.width(14.dp))
                Column { Text(line1, style = l1); Text(counts, style = l2) }
            }
        }
    }
}

/** A justified row: items with their widths in dp at one shared height. */
internal class JustifiedRow(val items: List<StoryMedia>, val widths: List<Float>, val height: Float)

/**
 * Greedy justified rows at a target height: items keep their real shape
 * (aspect, or 3:2 when unknown) and each full row is scaled to the width.
 */
internal fun justifiedRows(media: List<StoryMedia>, width: Float, target: Float, gap: Float): List<JustifiedRow> {
    val rows = ArrayList<JustifiedRow>()
    var current = ArrayList<StoryMedia>()
    var aspectSum = 0f
    fun flush(last: Boolean) {
        if (current.isEmpty()) return
        val gaps = gap * (current.size - 1)
        val h = if (last) min(target, (width - gaps) / aspectSum) else (width - gaps) / aspectSum
        rows += JustifiedRow(current, current.map { (it.aspect ?: 1.5f).coerceIn(0.4f, 2.6f) * h }, h)
        current = ArrayList(); aspectSum = 0f
    }
    for (item in media) {
        current += item
        aspectSum += (item.aspect ?: 1.5f).coerceIn(0.4f, 2.6f)
        if (aspectSum * target + gap * (current.size - 1) >= width) flush(last = false)
    }
    flush(last = true)
    return rows
}

// ------------------------------------------------------------------ player pieces

/**
 * The moment between two days in the player (frame 04): the route on black
 * with a lapis line travelling to the next stop, then the day lede. A day
 * without a stop (N4) gets the lede only, so the line never travels to a
 * place that does not exist. With Remove animations on the caller passes a
 * finished [fraction] of 1.
 */
@Composable
internal fun TripBetweenDays(
    route: TripRoute,
    day: TripDay,
    fraction: Float,
    coastline: List<CoastRing>?,
    photo: TripPhoto,
    modifier: Modifier = Modifier
) {
    val c = TripColors.Player
    val stopIndex = route.stops.indexOfFirst { it.number == day.number }
    Column(modifier.fillMaxSize().background(Color.Black).testTag("atlas-trip-between"),
        verticalArrangement = Arrangement.Center) {
        if (stopIndex > 0) {
            RouteMap(route, coastline, c, selectedDay = null, onOpenDay = null, photo = photo,
                modifier = Modifier.fillMaxWidth().height(330.dp),
                travel = TripTravel(stopIndex - 1, fraction), backdrop = Color.Black)
            Spacer(Modifier.height(36.dp))
        }
        Row(Modifier.padding(horizontal = 24.dp).semantics(mergeDescendants = true) { },
            verticalAlignment = Alignment.CenterVertically) {
            Text(day.date.dayOfMonth.toString(), style = displayStyle(52, FontWeight.Light, -0.02f)
                .copy(color = c.brandText))
            Spacer(Modifier.width(16.dp))
            Column {
                Text("${tripWeekday(day)}, day ${day.number}", style = MaterialTheme.typography.titleSmall
                    .copy(fontSize = 16.sp, color = Color.White))
                val counts = plural(day.media.size, if (day.videoCount == 0) "photo" else "moment")
                Text(if (day.stop == null) "$counts · No location" else counts,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, color = c.ink2))
            }
        }
    }
}

/** Progress segments grouped per trip day: 2 dp inside a day, 6 dp between days. */
@Composable
internal fun TripProgress(dayOfItem: List<Int>, index: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth()) {
        dayOfItem.forEachIndexed { step, day ->
            if (step > 0) Spacer(Modifier.width(if (dayOfItem[step - 1] != day) 6.dp else 2.dp))
            Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(3.dp))
                .background(if (step <= index) Color.White else AtlasTokens.Colors.Light.InkSecondary))
        }
    }
}
