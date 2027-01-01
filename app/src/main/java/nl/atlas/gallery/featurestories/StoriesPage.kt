package nl.atlas.gallery.featurestories

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasScaffoldBottomPadding
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.atlasShortWindow

/*
 * BRAND-V08 (#792): the Stories page. In "Suggested" the first story is large and the others stand in
 * rows by what they are about; in another order, or in a search, every story stands in two columns.
 * The drawings are in docs/design/STORIES_PAGE_PREFLIGHT.md.
 */

/** The rows of the page and the kinds of story in each. */
internal enum class StoriesRowKind(val heading: String, vararg kinds: StoryKind) {
    PEOPLE("People", StoryKind.PERSON_YEARS, StoryKind.GROUP, StoryKind.PAIR, StoryKind.TOGETHER,
        StoryKind.SOMEBODY_NEW, StoryKind.BIRTHDAY, StoryKind.TABLE_YEARS),
    PLACES("Trips and places", StoryKind.TRIP, StoryKind.PLACE),
    DAYS("Days and years", StoryKind.ON_THIS_DAY, StoryKind.THIS_WEEK, StoryKind.BIG_DAY, StoryKind.LAST_MONTH,
        StoryKind.SEASON, StoryKind.YEAR),
    THEMES("Themes", StoryKind.THEME, StoryKind.VIDEOS, StoryKind.TIME_OF_DAY, StoryKind.FAVORITES),
    OWN("Your stories", StoryKind.MANUAL);

    val kinds = kinds.toSet()

    companion object {
        fun of(kind: StoryKind): StoriesRowKind = entries.first { kind in it.kinds }
    }
}

internal class StoriesRow(val kind: StoriesRowKind, val stories: List<StoryCard>)

/** [rows] is empty when there are too few stories for headings; [others] then stand in two columns. */
internal class StoriesPageLayout(val first: StoryCard, val others: List<StoryCard>, val rows: List<StoriesRow>)

/** Fewer stories than this need no headings: each would stand above one tile. */
private const val STORIES_FOR_ROWS = 6

/** [cards] in the order of "Suggested": the first one large, each row where its best story stands. */
internal fun storiesPageLayout(cards: List<StoryCard>): StoriesPageLayout {
    val others = cards.drop(1)
    val rows = if (cards.size < STORIES_FOR_ROWS) emptyList() else
        others.groupBy { StoriesRowKind.of(it.kind) }.map { (kind, stories) -> StoriesRow(kind, stories) }
            .sortedBy { it.kind == StoriesRowKind.OWN }
    return StoriesPageLayout(cards.first(), others, rows)
}

/** [cards] in the order that somebody is looking at: what is new comes after it. */
internal fun inKeptOrder(cards: List<StoryCard>, kept: List<String>): List<StoryCard> {
    if (kept.isEmpty()) return cards
    val place = HashMap<String, Int>()
    kept.forEachIndexed { at, key -> place[key] = at }
    return cards.sortedBy { place[it.key] ?: Int.MAX_VALUE }
}

/** How long a page that was already moved waits for the stories it had, after a turn or when the library is read again. */
private const val STORIES_COME_BACK_MILLIS = 2_000L

/**
 * Where the page and each of its rows stand. It outlives the open story and a turn of the phone. From the
 * first touch on the stories keep their places ([kept]): what is found later joins at the end of its row.
 */
@Stable
internal class StoriesPageState(kept: List<String> = emptyList(), rows: Map<StoriesRowKind, LazyListState> = emptyMap()) {
    var kept by mutableStateOf(kept)
        private set
    /** The page was empty for a moment, and its stories are on their way again. */
    var comingBack by mutableStateOf(kept.isNotEmpty())
    private val rows = StoriesRowKind.entries.associateWith { rows[it] ?: LazyListState() }

    fun row(kind: StoriesRowKind): LazyListState = rows.getValue(kind)
    fun moved(page: LazyGridState): Boolean =
        page.isScrollInProgress || page.canScrollBackward || rows.values.any { it.isScrollInProgress || it.canScrollBackward }

    /** The page stands as [cards] do now. */
    fun keep(cards: List<StoryCard>) {
        val keys = cards.map { it.key }
        if (keys != kept) kept = keys
    }

    /** Opened again: today's order, every row at its start. */
    fun startOver() {
        kept = emptyList()
        rows.values.forEach { it.requestScrollToItem(0) }
    }

    companion object {
        val Saver: Saver<StoriesPageState, Any> = listSaver(
            save = { state ->
                listOf(ArrayList(state.kept)) + StoriesRowKind.entries.map { kind ->
                    state.row(kind).let { arrayListOf(it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset) }
                }
            },
            restore = { saved ->
                StoriesPageState(saved[0].map { it as String }, StoriesRowKind.entries.associateWith { kind ->
                    val (index, offset) = saved[1 + kind.ordinal].map { it as Int }
                    LazyListState(index, offset)
                })
            })
    }
}

@Composable
internal fun rememberStoriesPageState(): StoriesPageState =
    rememberSaveable(saver = StoriesPageState.Saver) { StoriesPageState() }

/**
 * Whether [cards] can be drawn. After a turn, or when the library is read again, the page is empty for a
 * moment and the stories come in parts, those about people last. A page that was moved waits for them a
 * moment, or it would lose its place. A single story that goes is not waited for.
 */
@Composable
internal fun StoriesPageState.ready(cards: List<StoryCard>, arranged: Boolean): Boolean {
    val missing = arranged && kept.isNotEmpty() && remember(cards, kept) {
        val here = cards.mapTo(HashSet()) { it.key }
        kept.any { it !in here }
    }
    val empty = cards.isEmpty()
    var waited by remember(this, empty) { mutableStateOf(false) }
    LaunchedEffect(this, empty, missing) {
        if (missing && (empty || comingBack)) {
            comingBack = true
            delay(STORIES_COME_BACK_MILLIS)
            waited = true
        }
        comingBack = false
    }
    return !missing || waited || !empty && !comingBack
}

/** STORY-4 (#2555): how a story is left out, and the way to what already is. */
internal class StoriesPageChoices(val leftOut: Int, val onList: () -> Unit, private val onChoose: (StoryCard) -> Unit) {
    /** Null for a story that cannot be left out: the owner's own. */
    fun of(story: StoryCard): (() -> Unit)? = if (story.kind == StoryKind.MANUAL) null else ({ onChoose(story) })
}

private fun LazyGridScope.leftOutLine(choices: StoriesPageChoices?) {
    if (choices != null && choices.leftOut > 0) item(key = "left out", span = { GridItemSpan(maxLineSpan) }) {
        LeftOutLine(choices.leftOut, Modifier.fillMaxWidth(), choices.onList)
    }
}

/** The page of "Suggested". */
@Composable
internal fun SuggestedStories(cards: List<StoryCard>, state: StoriesPageState, grid: LazyGridState,
                              choices: StoriesPageChoices? = null, onOpen: (StoryCard) -> Unit) {
    val shown = remember(cards, state.kept) { inKeptOrder(cards, state.kept) }
    val page = remember(shown) { storiesPageLayout(shown) }
    if (state.kept.isNotEmpty()) SideEffect { state.keep(shown) }
    else LaunchedEffect(state, grid, shown) {
        snapshotFlow { state.moved(grid) }.first { it }
        state.keep(shown)
    }
    val open = { story: StoryCard ->
        state.keep(shown)
        onOpen(story)
    }
    StoriesGrid(grid) {
        item(key = page.first.key, span = { GridItemSpan(maxLineSpan) }) {
            FirstStory(page.first, choices?.of(page.first)) { open(page.first) }
        }
        if (page.rows.isEmpty()) items(page.others, key = { it.key }) { story ->
            StoryTile(story, null, Modifier.fillMaxWidth(), GRID_TILE_HEIGHT, choices?.of(story)) { open(story) }
        } else items(page.rows, key = { it.kind.name }, span = { GridItemSpan(maxLineSpan) }) { row ->
            StoriesRowOfTiles(row, state.row(row.kind), choices, open)
        }
        leftOutLine(choices)
    }
}

/** Every story in two columns: another order, or what a search found. */
@Composable
internal fun StoriesInColumns(matches: List<StoryMatch>, grid: LazyGridState, choices: StoriesPageChoices? = null,
                              onOpen: (StoryMatch) -> Unit) = StoriesGrid(grid) {
    items(matches, key = { it.story.key }) { match ->
        StoryTile(match.story, match.momentUri, Modifier.fillMaxWidth(), GRID_TILE_HEIGHT,
            choices?.of(match.story)) { onOpen(match) }
    }
    leftOutLine(choices)
}

/** The gutter of the shared header, so that the photos line up with the headline and its rule. */
private val PAGE_MARGIN = AtlasSpace.Gutter
private val TILE_GAP = 8.dp
private val GRID_TILE_HEIGHT = 200.dp
private val PhotoCorner = RoundedCornerShape(AtlasTokens.Radii.PhotoTile)

@Composable
private fun StoriesGrid(state: LazyGridState, content: LazyGridScope.() -> Unit) =
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = state,
        modifier = Modifier.fillMaxSize().testTag("atlas-stories-grid"),
        contentPadding = PaddingValues(start = PAGE_MARGIN, top = 8.dp, end = PAGE_MARGIN,
            bottom = 16.dp + LocalAtlasBottomChrome.current).aboveResultCards(),
        horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        content = content
    )

/** Today's story: the photo as wide as the page, or beside its title when the window is short. */
@Composable
private fun FirstStory(story: StoryCard, onChoose: (() -> Unit)?, onClick: () -> Unit) {
    val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    val card = Modifier.fillMaxWidth().storyPress(onClick, onChoose).testTag(story.tag)
    val words = @Composable {
        Text(story.title, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        StoryLine(story, MaterialTheme.typography.labelMedium)
    }
    if (short) Row(card, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        StoryPhoto(story.cover.uri, Modifier.size(300.dp, 200.dp))
        Column(Modifier.weight(1f)) { words() }
    } else Column(card) {
        StoryPhoto(story.cover.uri, Modifier.fillMaxWidth().height(228.dp))
        Spacer(Modifier.height(12.dp))
        words()
    }
}

@Composable
private fun StoriesRowOfTiles(row: StoriesRow, state: LazyListState, choices: StoriesPageChoices?, onOpen: (StoryCard) -> Unit) {
    // With large text a tile grows, so that a name still fits on a line.
    val growth = (LocalDensity.current.fontScale - 1f).coerceIn(0f, 1f)
    val width = lerp(144.dp, 240.dp, growth)
    val height = lerp(180.dp, 240.dp, growth)
    Column(Modifier.testTag("atlas-stories-row-" + row.kind.name.lowercase())) {
        Text(row.kind.heading, modifier = Modifier.padding(top = 8.dp, bottom = 10.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp))
        LazyRow(state = state, modifier = Modifier.pastTheMargins(PAGE_MARGIN),
            contentPadding = PaddingValues(horizontal = PAGE_MARGIN), horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
            items(row.stories, key = { it.key }) { story ->
                StoryTile(story, null, Modifier.width(width), height, choices?.of(story)) { onOpen(story) }
            }
        }
    }
}

private val StoryCard.tag get() = "atlas-story-" + kind.name.lowercase()

@Composable
private fun StoryTile(story: StoryCard, momentUri: String?, modifier: Modifier, height: Dp, onChoose: (() -> Unit)?, onClick: () -> Unit) {
    Column(modifier.storyPress(onClick, onChoose).testTag(story.tag)) {
        StoryPhoto(momentUri ?: story.cover.uri, Modifier.fillMaxWidth().height(height))
        Spacer(Modifier.height(8.dp))
        // The date is all a gathering is called by: whole, also on a narrow phone or in large text.
        Text(story.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        StoryLine(story, MaterialTheme.typography.labelSmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp))
    }
}

/** A photo that cannot be read leaves the plain surface, in the same size. */
@Composable
private fun StoryPhoto(uri: String, modifier: Modifier) =
    Box(modifier.clip(PhotoCorner).background(MaterialTheme.colorScheme.surfaceVariant)) {
        AsyncImage(model = Uri.parse(uri), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize())
    }

@Composable
private fun StoryLine(story: StoryCard, style: TextStyle) {
    Text(story.caption, modifier = Modifier.padding(top = 2.dp), style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    // Spoken after the title and the line; the page itself shows no number.
    val moments = if (story.items.size == 1) "1 moment" else "${story.items.size} moments"
    Box(Modifier.semantics { text = AnnotatedString(moments) })
    if (story.missingCount > 0) Text("${story.missingCount} items unavailable", style = style,
        color = MaterialTheme.colorScheme.error)
}

/** A row that moves sideways runs to the edges of the screen, past the page's margins. */
private fun Modifier.pastTheMargins(margin: Dp): Modifier = layout { row, room ->
    val side = margin.roundToPx()
    val placed = row.measure(room.copy(minWidth = room.maxWidth + 2 * side, maxWidth = room.maxWidth + 2 * side))
    layout(room.maxWidth, placed.height) { placed.place(-side, 0) }
}

/**
 * Lets the page go on under the navigation bar, as Pictures and the other Collections pages do. The host
 * ends Stories above the bar, for the story itself; [LocalAtlasBottomChrome] then says how much room the
 * end of the page needs to stand clear of the bar.
 */
@Composable
internal fun UnderTheBar(modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    val bar = LocalAtlasScaffoldBottomPadding.current
    CompositionLocalProvider(LocalAtlasBottomChrome provides LocalAtlasBottomChrome.current + bar,
        LocalAtlasScaffoldBottomPadding provides 0.dp) {
        content(modifier.layout { page, room ->
            val under = bar.roundToPx()
            val placed = page.measure(room.copy(maxHeight = room.maxHeight + under))
            layout(placed.width, (placed.height - under).coerceAtLeast(room.minHeight)) { placed.place(0, 0) }
        })
    }
}
