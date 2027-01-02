package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.displayAspectRatioOrNull
import kotlin.math.roundToInt

/** What stands beside Albums or People and pets: how many there are, and up to three photos from them. */
internal data class CollectionCategoryFacts(val countLabel: String?, val photos: List<MediaRecord>)

/** Photos at the end of a row (EDITORIAL.md, page grammar 6). */
internal const val COLLECTION_ROW_PHOTOS = 3
private val RowPhoto = 48.dp
/** Beside a portrait the photos are smaller, so a first and last name fit on one line. */
private val RowPhotoByPortrait = 40.dp
private val RowPhotoGap = 4.dp
private val PersonPortrait = 56.dp

/** From this text size on, the photos stand under the words: beside them no name would fit. */
internal const val COLLECTION_ROW_STACKS_AT = 1.5f

/**
 * ONE-5 (#1219): one row of Collections, and of People (#1221): a rule, the name, a plain count, and at the end up to
 * three real photos, or an arrow where there is nothing to picture. The whole row is one button;
 * the photos are decoration.
 */
@Composable
internal fun CollectionPageRow(
    name: String,
    countLabel: String?,
    photos: List<MediaRecord>,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    /** Quiet tiles while the photos are still being looked up (#1806). */
    placeholders: Int = 0,
    onClickLabel: String? = null,
    /** The face of a person's row, before the name; an album has none. */
    portrait: (@Composable () -> Unit)? = null,
    /** False where the row may be read but not opened. */
    enabled: Boolean = true,
    /** Under the count, for an order that the count does not explain. */
    detail: String? = null,
    countTag: String? = null,
    /** False for the first row under the rule of a headline. */
    ruled: Boolean = true,
    /** What TalkBack reads in place of the name and the count, where those say too little. */
    spoken: String? = null,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val shown = photos.take(COLLECTION_ROW_PHOTOS)
    val pictured = shown.isNotEmpty() || placeholders > 0
    val stacked = pictured && LocalDensity.current.fontScale >= COLLECTION_ROW_STACKS_AT
    Column(modifier.fillMaxWidth()
        .clickable(enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = onOpen)) {
        if (ruled) HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (portrait == null) 16.dp else 12.dp),
            verticalAlignment = if (stacked && portrait != null) Alignment.Top else Alignment.CenterVertically) {
            if (portrait != null) Box(Modifier.size(PersonPortrait)
                .clip(RoundedCornerShape(AtlasTokens.Radii.PersonCover))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clearAndSetSemantics { testTag = "atlas-row-portrait" },
                contentAlignment = Alignment.Center) { portrait() }
            Column(Modifier.weight(1f).then(if (spoken == null) Modifier
                else Modifier.clearAndSetSemantics { contentDescription = spoken })) {
                Text(name, style = atlasGroupTitleStyle(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!countLabel.isNullOrBlank()) Text(countLabel,
                    Modifier.padding(top = 2.dp).then(if (countTag == null) Modifier else Modifier.testTag(countTag)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stacked) RowPhotos(shown, placeholders, RowPhoto, Modifier.padding(top = 10.dp), preview)
            }
            when {
                stacked -> Unit
                pictured -> RowPhotos(shown, placeholders, if (portrait == null) RowPhoto else RowPhotoByPortrait,
                    Modifier, preview)
                else -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RowPhotos(
    photos: List<MediaRecord>, placeholders: Int, size: Dp, modifier: Modifier,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val tile = Modifier.size(size).clip(RoundedCornerShape(AtlasTokens.Radii.CollectionStrip))
    if (photos.isEmpty()) Row(
        // The tag is set inside the cleared semantics: after them it would be cleared too.
        modifier.clearAndSetSemantics { testTag = "atlas-collection-strip-placeholder" },
        horizontalArrangement = Arrangement.spacedBy(RowPhotoGap)
    ) {
        repeat(placeholders) { Box(tile.background(MaterialTheme.colorScheme.surfaceContainerHigh)) }
    } else Row(modifier, horizontalArrangement = Arrangement.spacedBy(RowPhotoGap)) {
        photos.forEach { photo -> preview(photo, tile) }
    }
}

/** The name above a group of rows. */
@Composable
internal fun CollectionGroupTitle(title: String, tag: String) = Text(title,
    Modifier.padding(top = 28.dp, bottom = 8.dp).semantics { heading() }.testTag(tag),
    style = atlasGroupTitleStyle())

/** EDITORIAL.md, page grammar 3: up to 228 dp, and never more than half of a phone on its side. */
@Composable
internal fun heroHeight(): Dp = minOf(228.dp, (LocalConfiguration.current.screenHeightDp / 2).dp)

/** The person or album pictured last, as one photo over the full width with the name on it. */
@Composable
internal fun CollectionHero(
    member: CollectionLandingMember,
    photo: MediaRecord,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) = PageHero(member.name, member.latestDateLabel?.let { "Latest photo $it" }, member.countLabel, photo,
    Modifier.padding(top = 12.dp, bottom = 16.dp).clip(HeroShape)
        .clickable(role = Role.Button, onClick = member.onOpen).testTag("atlas-collections-hero"),
    preview)

internal val HeroShape = RoundedCornerShape(AtlasTokens.Radii.PhotoTile)

/**
 * EDITORIAL.md, page grammar 3 and 6: the one large photo of a page, with [name] on it, [above] in
 * small type and [count] at the end. A tall photo keeps its upper part, where faces are. Without a
 * photo the words keep their place on a quiet tile.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PageHero(
    name: String,
    above: String?,
    count: String?,
    photo: MediaRecord?,
    /** The caller's place and tap; the photo's corners and size are the hero's own. */
    modifier: Modifier = Modifier,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val height = heroHeight()
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(min = height)
        .clip(HeroShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.BottomStart) {
        if (photo != null) {
            val whole = maxWidth / (photo.displayAspectRatioOrNull() ?: 1f)
            Box(Modifier.matchParentSize().testTag("atlas-page-hero-photo"), contentAlignment = Alignment.TopStart) {
                if (whole > height) preview(photo, Modifier.fillMaxWidth()
                    .wrapContentHeight(Alignment.Top, unbounded = true)
                    .offset(y = (whole - height) * -.25f).height(whole))
                else preview(photo, Modifier.fillMaxSize())
            }
        }
        // The dark under the words grows with them, so a bright sky never lies behind large text.
        FlowRow(Modifier.fillMaxWidth().drawBehind {
            val words = (HERO_FADE.toPx() / size.height).coerceAtMost(1f)
            // Slow at both ends: a straight fade shows its edge on a plain sky.
            drawDarkInParts(0f to 0f, words * .25f to .06f, words * .5f to .22f, words * .75f to .42f,
                words to .54f, 1f to .72f)
        }.padding(start = 16.dp, top = HERO_FADE, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.Bottom) {
            Column(Modifier.padding(end = 12.dp)) {
                above?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = Color.White) }
                Text(name, style = MaterialTheme.typography.headlineLarge.copy(color = Color.White),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            count?.let {
                Text(it, Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = Color.White)
            }
        }
    }
}

/** From clear photo to the dark that white words need. */
private val HERO_FADE = 80.dp

/**
 * Black from stop to stop (place to darkness, top to bottom). Each part is its own gradient of two
 * colours on whole pixel rows: Skia looks the colours of a gradient with more than two parts up in an
 * array, and that lookup crashes the graphics of the emulator our tests run on (#2684). It looks like
 * one gradient (HeroDarkJvmTest).
 */
internal fun DrawScope.drawDarkInParts(vararg stops: Pair<Float, Float>) {
    for (i in 1 until stops.size) {
        val (from, dark) = stops[i - 1]
        val (to, darker) = stops[i]
        val top = (from * size.height).roundToInt().toFloat()
        val bottom = (to * size.height).roundToInt().toFloat()
        if (bottom > top) drawRect(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = dark), Color.Black.copy(alpha = darker)),
                startY = from * size.height, endY = to * size.height),
            Offset(0f, top), Size(size.width, bottom - top))
    }
}

/** The hero's place while the library is still being read, so the rows do not move down when it comes. */
@Composable
internal fun CollectionHeroPlace() = Box(Modifier.padding(top = 12.dp, bottom = 16.dp).fillMaxWidth()
    .height(heroHeight()).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    .clearAndSetSemantics { testTag = "atlas-collections-hero-place" })
