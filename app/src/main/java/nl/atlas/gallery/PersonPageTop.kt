package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasHeadlineRule
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.HeroShape
import nl.atlas.gallery.featuredesign.atlasHeadlineSecondaryStyle
import nl.atlas.gallery.featuredesign.atlasHeadlineTitle
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featuredesign.heroHeight
import nl.atlas.gallery.featuredesign.headlineFitsPage
import nl.atlas.gallery.featurepersistence.IndexedFaceBox

/** What stands under the name of a person (#788). */
internal sealed interface PersonPicture {
    /** Not known yet whether there are enough photos for a large one. */
    data object Undecided : PersonPicture

    /** The cut-out face, for a person on fewer than [PERSON_HERO_PHOTOS] photos or with a cover from a video. */
    data object Face : PersonPicture

    /**
     * The photo that the cover photo of this person comes from, cut around [face]. Null [photo]: it
     * is being looked up, and its place is kept. Null [face]: where the face is, is not known.
     */
    data class Photo(val photo: MediaRecord?, val face: IndexedFaceBox? = null) : PersonPicture
}

/** EDITORIAL.md, page grammar 3: fewer photos than this get no large one. */
internal const val PERSON_HERO_PHOTOS = 3

/** The whole photo at [width] x [height], moved by [x] and [y] in the frame; all in the unit of the frame. */
internal data class PersonHeroCut(val width: Float, val height: Float, val x: Float, val y: Float)

/**
 * How a photo of [aspect] (width over height, upright) lies in a frame so that [face] is well in
 * sight: a small face comes closer, up to [PERSON_HERO_ZOOM] times, and the frame is always full.
 * Without a face the upper part shows, where faces are.
 */
internal fun personHeroCut(frameWidth: Float, frameHeight: Float, aspect: Float, face: IndexedFaceBox?): PersonHeroCut {
    val fill = maxOf(frameWidth, frameHeight * aspect)
    val zoom = if (face == null) 1f
        else (frameHeight * PERSON_HERO_FACE / ((face.bottom - face.top) * fill / aspect)).coerceIn(1f, PERSON_HERO_ZOOM)
    val width = fill * zoom
    val height = width / aspect
    val x = if (face == null) (frameWidth - width) / 2 else frameWidth / 2 - (face.left + face.right) / 2 * width
    // A little above the middle, as in a portrait.
    val y = if (face == null) (frameHeight - height) * .25f
        else frameHeight * .46f - (face.top + face.bottom) / 2 * height
    return PersonHeroCut(width, height, x.coerceIn(frameWidth - width, 0f), y.coerceIn(frameHeight - height, 0f))
}

/** A small face grows to this part of the height of the frame. */
private const val PERSON_HERO_FACE = .36f

/** Closer than this a photo of a phone gets soft. */
private const val PERSON_HERO_ZOOM = 2f

/**
 * #788, EDITORIAL.md: the name as the headline with the number of photos on its line, then one
 * large photo of this person. A new cover photo is the new large photo, so choosing one shows at once.
 */
@Composable
internal fun PersonHeader(
    ui: PersonPageUi,
    title: String,
    items: List<MediaRecord>?,
    picture: PersonPicture,
    portrait: @Composable () -> Unit,
    preview: @Composable (MediaRecord, Modifier) -> Unit,
    onName: (() -> Unit)?,
    onPicture: ((MediaRecord) -> Unit)?,
    onPortrait: (() -> Unit)? = null,
    onGroups: (() -> Unit)? = null,
    compact: Boolean = false
) {
    val count = items?.let { shown ->
        val videos = shown.count { it.isVideo }
        personPageCountLine(shown.size - videos, videos, ui.kind)
    }
    if (compact) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).atlasHeadlineTitle().semantics { heading() }
                    .testTag("atlas-person-name"))
            if (count != null) Text(count,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp).testTag("atlas-person-album-count"))
        }
        return
    }
    val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    Column(Modifier.fillMaxWidth()) {
        PersonHeadline(title, unnamed = ui.name == null, count, small = short, onName)
        val groups = ui.groups.ifEmpty { if (onGroups != null) ui.groupsHint else "" }
        if (groups.isNotEmpty()) Text(groups,
            style = MaterialTheme.typography.bodyLarge,
            color = if (ui.groups.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, bottom = 8.dp)
                .then(if (onGroups != null) Modifier.clickable(onClickLabel = "Role and association", onClick = onGroups)
                    else Modifier)
                .testTag(if (ui.groups.isEmpty()) "atlas-person-groups-hint" else "atlas-person-groups"))
        AtlasHeadlineRule()
        // A phone on its side has room for the name or for a picture, and the photos are right there.
        if (!short) when (picture) {
            PersonPicture.Undecided -> Unit
            PersonPicture.Face -> PersonPortrait(portrait, onPortrait)
            is PersonPicture.Photo -> PersonHero(picture, preview, onPicture, onPortrait)
        }
    }
}

/** The name at 52 sp on up to two lines, smaller when a word of it does not fit; the count on its line when there is room. */
@Composable
private fun PersonHeadline(title: String, unnamed: Boolean, count: String?, small: Boolean, onName: (() -> Unit)?) {
    val ink = if (unnamed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
    val page = MaterialTheme.typography.displayMedium.copy(color = ink)
    val sub = MaterialTheme.typography.headlineLarge.copy(color = ink)
    val beside = atlasHeadlineSecondaryStyle()
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()
        .padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 8.dp, bottom = 8.dp)) {
        val room = constraints.maxWidth
        fun widthOf(text: String, style: androidx.compose.ui.text.TextStyle) = measurer.measure(text, style,
            maxLines = 1, softWrap = false, constraints = Constraints()).size.width
        val large = !small && title.split(' ').all { headlineFitsPage(widthOf(it, page), room) } &&
            measurer.measure(title, page, constraints = Constraints(maxWidth = room)).lineCount <= 2
        val style = if (large) page else sub
        val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
        val name = Modifier.atlasHeadlineTitle()
            .then(if (onName != null) Modifier.clickable(
                onClickLabel = if (unnamed) "Add name" else "Edit name") { onName() } else Modifier)
            .semantics { heading() }
            .testTag("atlas-person-name")
        val oneLine = count != null && widthOf(title, style) + gap + widthOf(count, beside) <= room
        // #2749: one layout for both, so the name is the same button before and after its count is there:
        // with a Row for the one and a Column for the other, a finger on it was lost when the photos came.
        Layout({
            Text(title, name, style = style, maxLines = if (oneLine) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (count != null) Text(count, Modifier.testTag("atlas-person-album-count"), style = beside,
                maxLines = if (oneLine) 1 else Int.MAX_VALUE)
        }, Modifier.fillMaxWidth()) { parts, page ->
            val loose = page.copy(minWidth = 0, minHeight = 0)
            val called = parts[0].measure(loose)
            val counted = parts.getOrNull(1)?.measure(loose)
            when {
                counted == null -> layout(page.maxWidth, called.height) { called.placeRelative(0, 0) }
                oneLine -> {
                    val line = maxOf(called[LastBaseline], counted[LastBaseline])
                    val top = line - called[LastBaseline]
                    val countTop = line - counted[LastBaseline]
                    layout(page.maxWidth, maxOf(top + called.height, countTop + counted.height)) {
                        called.placeRelative(0, top)
                        counted.placeRelative(page.maxWidth - counted.width, countTop)
                    }
                }
                else -> {
                    val under = called.height + 4.dp.roundToPx()
                    layout(page.maxWidth, under + counted.height) {
                        called.placeRelative(0, 0)
                        counted.placeRelative(0, under)
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonHero(
    picture: PersonPicture.Photo,
    preview: @Composable (MediaRecord, Modifier) -> Unit,
    onPicture: ((MediaRecord) -> Unit)?,
    onPortrait: (() -> Unit)?
) = PageCoverPhoto(picture.photo, picture.face, "atlas-person-hero", "atlas-person-portrait-target",
    preview, onPicture, onPortrait)

/**
 * The cover photo of a person or a folder, large under the name: a tap opens it, the pencil chooses
 * another. Null [photo]: it is being looked up, and its place is kept.
 */
@Composable
internal fun PageCoverPhoto(
    photo: MediaRecord?,
    face: IndexedFaceBox?,
    tag: String,
    coverTag: String,
    preview: @Composable (MediaRecord, Modifier) -> Unit,
    onPhoto: ((MediaRecord) -> Unit)?,
    onCover: (() -> Unit)?
) {
    Box(Modifier.padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 12.dp, bottom = 12.dp)
        .fillMaxWidth().height(heroHeight())) {
        BoxWithConstraints(Modifier.fillMaxSize().clip(HeroShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (photo == null) Modifier.clearAndSetSemantics { testTag = "$tag-place" }
                else Modifier
                    .then(if (onPhoto == null) Modifier
                        else Modifier.clickable(onClickLabel = "Open photo", role = Role.Button) { onPhoto(photo) })
                    .testTag(tag)),
            contentAlignment = Alignment.TopStart) {
            if (photo != null) {
                val cut = personHeroCut(maxWidth.value, maxHeight.value, photo.displayAspectRatioOrNull() ?: 1f, face)
                preview(photo, Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset(cut.x.dp, cut.y.dp).requiredSize(cut.width.dp, cut.height.dp))
            }
        }
        if (photo != null && onCover != null) Box(
            Modifier.align(Alignment.BottomEnd).size(AtlasSpace.MinimumTarget + 8.dp).clip(CircleShape)
                .clickable(onClickLabel = "Cover photo", role = Role.Button, onClick = onCover)
                .semantics { contentDescription = "Cover photo" }
                .testTag(coverTag),
            contentAlignment = Alignment.Center
        ) { PersonPictureEdit() }
    }
}

/** The face alone: too few photos for a large one, or a cover that comes from a video. */
@Composable
private fun PersonPortrait(portrait: @Composable () -> Unit, onPortrait: (() -> Unit)?) {
    Box(
        Modifier.padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 12.dp, bottom = 12.dp)
            .size(132.dp).clip(HeroShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            // PERSON-FEEDBACK (#1649): no chooser (an unnamed group, no faces yet), no mark and no dead tap.
            .then(if (onPortrait != null) Modifier
                .clickable(onClickLabel = "Cover photo", role = Role.Button, onClick = onPortrait)
                .semantics { contentDescription = "Cover photo" } else Modifier)
            .testTag("atlas-person-portrait-target"),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.fillMaxSize().testTag("atlas-person-portrait"), contentAlignment = Alignment.Center) { portrait() }
        if (onPortrait != null) PersonPictureEdit(Modifier.align(Alignment.BottomEnd).padding(6.dp))
    }
}

/** The pencil on the picture: this can be another one. */
@Composable
private fun PersonPictureEdit(modifier: Modifier = Modifier) = Box(
    modifier.size(36.dp).clip(CircleShape)
        .background(MaterialTheme.colorScheme.background.copy(alpha = .88f))
        .testTag("atlas-person-portrait-edit"),
    contentAlignment = Alignment.Center
) {
    Icon(Icons.Outlined.Edit, contentDescription = null, Modifier.size(18.dp),
        tint = MaterialTheme.colorScheme.onBackground)
}
