package nl.atlas.gallery.featurestories

import android.content.Context
import android.util.Log
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlin.math.min
import kotlin.math.roundToInt
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasSpace

/** A person's Story through the years: whose it is and its photos (YEARS-1, #586). */
data class PersonYears(val name: String, val story: YearsStory)

/** The longest side a photo is read at: a face far away is enlarged, but never read larger than the viewer does. */
private const val YEARS_READ_PX = 2400

private const val YEARS_LOG = "AtlasYears"

/** Where [frame] is laid in a window of [w] x [h], so that the face is where it is in every other photo of [all]. */
private fun placed(frame: YearsFrame, all: List<YearsFrame>, w: Float, h: Float, smallest: Float): YearsPlacement =
    frame.alignable?.let {
        YearsFaceAlignment.place(it, YearsFaceAlignment.faceSize(all.mapNotNull { f -> f.alignable }, w, h, smallest), w, h)
    } ?: YearsFaceAlignment.cover(frame.aspect ?: (w / h), w, h)

private fun yearsRequest(context: Context, frame: YearsFrame, at: YearsPlacement): ImageRequest {
    val scale = min(1f, YEARS_READ_PX / maxOf(at.width, at.height))
    return ImageRequest.Builder(context).data(frame.uri)
        .size((at.width * scale).roundToInt().coerceAtLeast(1), (at.height * scale).roundToInt().coerceAtLeast(1))
        .build()
}

/**
 * One photo of [all], laid so that the face is where it is in every other photo of [all]. A quiet
 * tile stands there until the photo is read, and stays with a mark when it cannot be: damaged, or
 * deleted by another app a moment ago. [ahead] is read already, so that the next step is not blank.
 */
@Composable
internal fun YearsPhoto(frame: YearsFrame, all: List<YearsFrame>, modifier: Modifier = Modifier,
                        smallest: Float = YearsFaceAlignment.SMALLEST_FACE, description: String? = null,
                        ahead: YearsFrame? = null) {
    var unreadable by remember(frame.uri) { mutableStateOf(false) }
    val said = description?.let { if (unreadable) "$it, can't be opened" else it }
    BoxWithConstraints(modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        if (w <= 0f || h <= 0f) return@BoxWithConstraints
        val at = remember(frame, all, w, h, smallest) { placed(frame, all, w, h, smallest) }
        val context = LocalContext.current
        val request = remember(frame.uri, at, context) { yearsRequest(context, frame, at) }
        Layout(content = {
            // Crop, not stretch: a photo whose stored shape is not its real one is still not distorted.
            AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop,
                onSuccess = { unreadable = false },
                onError = { failed ->
                    unreadable = true
                    Log.w(YEARS_LOG, "photo not shown: ${frame.uri}", failed.result.throwable)
                })
        }) { images, _ ->
            val image = images.single().measure(Constraints.fixed(at.width.roundToInt(), at.height.roundToInt()))
            layout(w.roundToInt(), h.roundToInt()) {
                val x = at.left.roundToInt()
                val y = at.top.roundToInt()
                // Only the picture is turned, around its own middle: the year and everything else stay as they are.
                if (at.turn == 0f) image.place(x, y) else image.placeWithLayer(x, y) { rotationZ = at.turn }
            }
        }
        if (unreadable) Column(Modifier.align(Alignment.Center).clearAndSetSemantics { }
            .testTag("atlas-years-unreadable"), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.BrokenImage, contentDescription = null, Modifier.size(if (description == null) 20.dp else 40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (description != null) Text("This photo can't be opened", Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp),
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ahead != null) LaunchedEffect(ahead, all, w, h) {
            SingletonImageLoader.get(context).enqueue(yearsRequest(context, ahead, placed(ahead, all, w, h, smallest)))
        }
    }
}

/**
 * The layout of the Story player for a person's years. The player ([AtlasStoriesScreen]) keeps the
 * position, the timer and what a tap does; this only draws them.
 */
@Composable
internal fun YearsPlayer(
    years: PersonYears,
    index: Int,
    playing: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onJump: (Int) -> Unit,
    onPlaying: (Boolean) -> Unit,
    onOpenPhoto: () -> Unit,
    onClose: () -> Unit,
    /** STORY-4 (#2555): asks what to leave out of Stories; null on the way from a person's own page. */
    onChoose: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val header: @Composable (small: Boolean) -> Unit = { small ->
        AtlasGalleryHeader(title = years.name, subtitle = "Through the years, ${years.story.range}",
            onBack = onClose, backDescription = "Close story", backTag = "atlas-story-close",
            headline = if (small) AtlasHeadline.Sub else AtlasHeadline.Page, actions = {
                IconButton(onClick = onOpenPhoto, modifier = Modifier.testTag("atlas-story-open-gallery")) {
                    Icon(Icons.Filled.OpenInFull, contentDescription = "Open photo", modifier = Modifier.size(20.dp))
                }
                if (onChoose != null) IconButton(onClick = onChoose, modifier = Modifier.testTag("atlas-story-more")) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Leave out of Stories")
                }
            })
    }
    BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val large = LocalDensity.current.fontScale > 1.3f
        if (maxWidth > maxHeight && maxWidth >= 560.dp) Row(Modifier.fillMaxSize()) {
            YearsCard(years, index, onPrevious, onNext, Modifier.fillMaxHeight().padding(vertical = 16.dp)
                .padding(start = AtlasSpace.Gutter).weight(1f))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { header(true) }
                YearsStrip(years.story, index, onJump, Modifier)
                YearsControls(index, playing, onPrevious, onNext, onPlaying)
            }
        } else Column(Modifier.fillMaxSize()) {
            // A very low window (split screen) keeps the photo and the buttons.
            val strip = this@BoxWithConstraints.maxHeight >= 400.dp
            header(large)
            YearsCard(years, index, onPrevious, onNext, Modifier.fillMaxWidth().weight(1f)
                .padding(horizontal = AtlasSpace.Gutter).padding(top = 6.dp))
            if (strip) YearsStrip(years.story, index, onJump, Modifier.padding(top = 18.dp))
            YearsControls(index, playing, onPrevious, onNext, onPlaying, Modifier.padding(top = 14.dp))
        }
    }
}

@Composable
private fun YearsCard(years: PersonYears, index: Int, onPrevious: () -> Unit, onNext: () -> Unit, modifier: Modifier) {
    val frames = years.story.frames
    val context = LocalContext.current
    val still = remember(context) { AtlasMotion.animationsDisabled(context) }
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .testTag("atlas-story-tap-stage")
        .pointerInput(index) { detectTapGestures { if (it.x < size.width / 3f) onPrevious() else onNext() } }) {
        // The face stays where it is while one photo becomes the next: only time moves.
        Crossfade(index, animationSpec = AtlasMotion.rigid(if (still) 0 else AtlasMotion.RIGID_LARGE_MS),
            label = "years") { shown ->
            val frame = frames[shown]
            val said = listOfNotNull(years.name, frame.year.toString(), frame.ageLabel?.lowercase(),
                "photo ${shown + 1} of ${frames.size}").joinToString(", ")
            YearsPhoto(frame, frames, Modifier.fillMaxSize(), description = said, ahead = frames.getOrNull(shown + 1))
        }
        val frame = frames[index]
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(170.dp).background(
            Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp).clearAndSetSemantics { },
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(frame.year.toString(), color = Color.White, maxLines = 1,
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Light, fontSize = 56.sp,
                    lineHeight = 58.sp, letterSpacing = (-1.5).sp),
                modifier = Modifier.alignByBaseline().testTag("atlas-story-year"))
            frame.ageLabel?.let { Text(it, color = Color.White, maxLines = 1, style = MaterialTheme.typography.titleMedium
                .copy(fontWeight = FontWeight.Normal), modifier = Modifier.alignByBaseline().testTag("atlas-story-age")) }
        }
    }
}

@Composable
private fun YearsStrip(story: YearsStory, index: Int, onJump: (Int) -> Unit, modifier: Modifier) {
    val active = story.stopOf(index)
    val list = rememberLazyListState()
    LaunchedEffect(active) {
        val shown = list.layoutInfo
        val item = shown.visibleItemsInfo.firstOrNull { it.index == active }
        if (item == null || item.offset < 0 || item.offset + item.size > shown.viewportEndOffset)
            list.animateScrollToItem((active - 1).coerceAtLeast(0))
    }
    LazyRow(modifier.fillMaxWidth().testTag("atlas-story-years-strip"), state = list,
        contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(story.stops, key = { _, stop -> stop.year }) { at, stop ->
            val on = at == active
            val photos = if (stop.count == 1) "1 photo" else "${stop.count} photos"
            Column(Modifier.widthIn(min = 54.dp)
                .selectable(on, role = Role.Tab) { onJump(stop.first) }
                .semantics { contentDescription = "${stop.year}, $photos" }
                .testTag("atlas-story-year-${stop.year}"),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(54.dp).then(if (on) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary,
                    RoundedCornerShape(6.dp)) else Modifier).padding(if (on) 2.dp else 0.dp)) {
                    YearsPhoto(stop.best, story.frames, Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp))
                        .alpha(if (on) 1f else 0.6f), YearsFaceAlignment.SMALLEST_FACE_THUMBNAIL)
                }
                Text(stop.year.toString(), Modifier.padding(top = 6.dp).clearAndSetSemantics { }, maxLines = 1,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun YearsControls(index: Int, playing: Boolean, onPrevious: () -> Unit, onNext: () -> Unit,
                          onPlaying: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = onPrevious, enabled = index > 0, modifier = Modifier.testTag("atlas-story-previous")) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous photo")
        }
        Button(onClick = { onPlaying(!playing) }, shape = RoundedCornerShape(50),
            // The lapis slab in both themes, as on "Play the trip".
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("atlas-story-pause")) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null)
            Text(if (playing) "Pause" else "Play", Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        IconButton(onClick = onNext, modifier = Modifier.testTag("atlas-story-next")) {
            Icon(Icons.Filled.SkipNext, contentDescription = "Next photo")
        }
    }
}

/**
 * "Through the years" on the person page: the years it spans and a strip of the same face from the
 * first year to the last. One button; the page draws it only for a person who has a Story.
 */
@Composable
internal fun YearsRow(story: YearsStory, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()
        // It has no arrow, so what TalkBack says must make clear that it opens something.
        .semantics(mergeDescendants = true) { contentDescription = "Through the years, ${story.range}" }
        .clickable(role = Role.Button, onClick = onOpen)
        .testTag("atlas-person-years").padding(horizontal = AtlasSpace.Gutter, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalAlignment = Alignment.Bottom) {
            Text("Through the years", Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.size(12.dp))
            Text(story.range, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            // Six photos on a phone, more on a wide window: the squares never grow into large pictures.
            val places = maxOf(6, (maxWidth / 72.dp).toInt())
            val shown = remember(story, places) { story.preview(places) }
            val side = minOf(72.dp, (maxWidth - 2.dp * (shown.size - 1)) / maxOf(5, shown.size))
            Row(Modifier.clip(RoundedCornerShape(4.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                shown.forEach { YearsPhoto(it, story.frames, Modifier.size(side), YearsFaceAlignment.SMALLEST_FACE_THUMBNAIL) }
            }
        }
    }
}
