package nl.atlas.gallery.featuresearch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featurenotes.PhotoMemories
import nl.atlas.gallery.featurenotes.PhotoMemoryHits
import nl.atlas.gallery.featurenotes.ResolvedPhotoNote
import nl.atlas.gallery.featuresearch.face.FaceReferenceChooser

/** Memories above the photos of a search that found both. */
private const val FEW_MEMORIES = 2

/** NOTE-1 (#2414): what a search found in the memories. The words stay on this phone, as the memories do. */
@Stable
internal class PhotoMemorySearch(private val memories: PhotoMemories) {
    var hits by mutableStateOf(PhotoMemoryHits.NONE, referentialEqualityPolicy())
        private set
    /** Every memory that was found, in place of the photos. */
    var showAll by mutableStateOf(false)
    var words by mutableStateOf(emptyList<String>())
        private set

    suspend fun ask(typed: String, hidden: Set<String>?, narrow: ((List<MediaRecord>) -> List<MediaRecord>)?) {
        val asked = admittedSearchQueryWordsOrNull(typed).orEmpty()
        if (asked != words) showAll = false
        if (asked.isEmpty() || hidden == null) {
            words = asked
            hits = PhotoMemoryHits.NONE
            return
        }
        val found = try {
            memories.find(asked, hidden).let { all ->
                if (narrow == null) all else withContext(Dispatchers.Default) {
                    val kept = narrow(all.photos).mapTo(HashSet()) { it.uri }
                    // A person, a place or a date is asked of a photo; of an unknown one nothing is known.
                    PhotoMemoryHits(all.found.filter { it.record?.uri in kept }, emptyList())
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            memories.searchFailed(failure)
            PhotoMemoryHits.NONE
        }
        words = asked
        hits = found
    }
}

/** What the memories are asked with: the words, and the chips their photos must fit as well. */
internal class PhotoMemoryQuestion(
    val facets: LocalSearchFacets, val active: Boolean, val media: List<MediaRecord>, val hidden: Set<String>?,
    val people: List<PersonEntry>, val nativePersonUris: Map<String, Set<String>>?,
    val permissionEpoch: String, val largestFileFloorBytes: Long?
)

/** Asks the memories, and shows the first of them above the photos that the same search found. */
@Composable
internal fun PhotoMemoryResults(
    memories: PhotoMemories, question: PhotoMemoryQuestion, photosFound: Boolean,
    onOpen: (List<MediaRecord>, String) -> Unit
) {
    val search = memories.search
    val revision = memories.revision
    LaunchedEffect(memories, revision, question.facets, question.active, CatalogSourceKey(question.media),
        question.hidden, CatalogSourceKey(question.people), question.nativePersonUris?.let(::CatalogSourceKey),
        question.permissionEpoch, question.largestFileFloorBytes) {
        val chips = question.facets.copy(text = "")
        search.ask(if (question.active) question.facets.text else "", question.hidden,
            if (!chips.hasActiveFilterFacets()) null else { photos ->
                searchWithFacets(photos, question.people, chips, currentPermissionEpoch = question.permissionEpoch,
                    mediaVolumeOf = { it.volumeName }, nativePersonUris = question.nativePersonUris.orEmpty(),
                    largestFileFloorBytes = question.largestFileFloorBytes)
            })
    }
    val hits = shownHits(search, question)
    if (hits.size == 0 || !photosFound || search.showAll) return
    Column(Modifier.fillMaxWidth().testTag("atlas-memory-results")) {
        PhotoMemoryHeading(hits)
        hits.rows().take(FEW_MEMORIES).forEach { PhotoMemoryRow(it, search.words, memories, hits, onOpen) }
        if (hits.size > FEW_MEMORIES) TextButton(onClick = { search.showAll = true },
            modifier = Modifier.padding(horizontal = 4.dp).heightIn(min = AtlasSpace.MinimumTarget)
                .testTag("atlas-memory-show-all")) { Text("Show all ${"%,d".format(hits.size)}") }
    }
}

/** The photos of a search, or the memories where no photo was found or all memories are asked for. */
@Composable
internal fun PhotoMemoriesOrPhotos(
    memories: PhotoMemories, question: PhotoMemoryQuestion, photosFound: Boolean,
    onOpen: (List<MediaRecord>, String) -> Unit, photos: @Composable () -> Unit
) {
    val search = memories.search
    val hits = shownHits(search, question)
    if (hits.size == 0 || photosFound && !search.showAll) return photos()
    BackHandler(enabled = photosFound) { search.showAll = false }
    LazyColumn(Modifier.fillMaxSize().testTag("atlas-memory-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "heading") {
            if (!photosFound) PhotoMemoryHeading(hits) else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PhotoMemoryHeading(hits) }
                TextButton(onClick = { search.showAll = false }, modifier = Modifier.padding(end = 4.dp)
                    .heightIn(min = AtlasSpace.MinimumTarget).testTag("atlas-memory-show-photos")) {
                    Text("Show photos")
                }
            }
        }
        items(hits.rows(), key = { it.note.uid }) { PhotoMemoryRow(it, search.words, memories, hits, onOpen) }
    }
}

/** A photo that was hidden a moment ago takes its memory along at once, before the search is asked again. */
@Composable
private fun shownHits(search: PhotoMemorySearch, question: PhotoMemoryQuestion): PhotoMemoryHits {
    val hits = search.hits
    val hidden = question.hidden
    return remember(hits, hidden, question.active) {
        if (hidden == null || !question.active) PhotoMemoryHits.NONE else hits.without(hidden)
    }
}

private fun PhotoMemoryHits.rows(): List<ResolvedPhotoNote> = found + unknown

@Composable
private fun PhotoMemoryHeading(hits: PhotoMemoryHits) = Box(Modifier.padding(horizontal = 16.dp)) {
    ResultsHeading("Memories", hits.size, "atlas-memory-heading")
}

@Composable
private fun PhotoMemoryRow(
    one: ResolvedPhotoNote, words: List<String>, memories: PhotoMemories, hits: PhotoMemoryHits,
    onOpen: (List<MediaRecord>, String) -> Unit
) {
    val record = one.record
    val excerpt = remember(one.note.text, words) { memoryExcerpt(one.note.text, words) }
    val open = if (record == null) Modifier else
        Modifier.clickable(role = Role.Button, onClickLabel = "Open") { onOpen(hits.photos, record.uri) }
    Row(Modifier.fillMaxWidth().then(open).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp)
        .testTag(if (record == null) "atlas-memory-unknown" else "atlas-memory-result"),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(56.dp).clip(ResultCorner).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            if (record != null) MediaPreview(record, Modifier.fillMaxSize(), ContentScale.Crop, 256)
            else Icon(Icons.Outlined.Image, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).align(Alignment.CenterVertically)) {
            Text(excerpt, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val line = if (record == null) "Atlas can no longer tell which photo this belongs to" else
                record.takenAtMillis.takeIf { it > 0L }?.let {
                    DateFormat.getDateInstance(DateFormat.LONG).format(Date(it))
                }
            if (line != null) Text(line, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (record == null) TextButton(onClick = { memories.choosing = one },
                modifier = Modifier.offset(x = (-12).dp).heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-memory-choose-photo")) { Text("Choose photo") }
        }
    }
}

/** The photo that an unknown memory belongs to, as only the person can say: the likely ones come first. */
@Composable
internal fun PhotoMemoryChooser(memories: PhotoMemories, memory: ResolvedPhotoNote, photos: List<MediaRecord>) {
    val inOrder = remember(memory, CatalogSourceKey(photos)) { likelyFirst(memory.candidates, photos) }
    FaceReferenceChooser(inOrder, onChoose = { memories.choose(memory, it) }, onBack = { memories.choosing = null },
        title = "Choose photo", description = memoryExcerpt(memory.note.text, emptyList()).text.let {
            if (it.length > 80) it.take(79).trimEnd() + "…" else it
        }, videosToo = memory.note.ref.isVideo, choice = { "Choose ${it.name}" })
}

internal fun likelyFirst(candidates: List<MediaRecord>, photos: List<MediaRecord>): List<MediaRecord> {
    if (candidates.isEmpty()) return photos
    val likely = candidates.mapTo(HashSet()) { it.uri }
    val (first, rest) = photos.partition { it.uri in likely }
    return first + rest
}

/** One line of a memory around the first word that was found, with the words that were found in it heavier. */
internal fun memoryExcerpt(text: String, words: List<String>): AnnotatedString {
    val line = text.trim().replace(Regex("\\s+"), " ")
    // One letter for one letter, so a place in the plain text is the place in the memory.
    val plain = buildString(line.length) {
        line.forEach { letter -> append(plainSearchText(letter.toString()).singleOrNull() ?: letter.lowercaseChar()) }
    }
    val first = words.mapNotNull { word -> plain.indexOf(word).takeIf { it >= 0 } }.minOrNull() ?: 0
    var start = 0
    if (first > EXCERPT_LEAD) {
        val from = first - EXCERPT_LEAD
        start = plain.indexOf(' ', from).let { if (it in from until first) it + 1 else from }
    }
    val cut = if (start > 0) "…" else ""
    return buildAnnotatedString {
        append(cut)
        append(line, start, line.length)
        words.forEach { word ->
            var at = plain.indexOf(word, start)
            while (word.isNotEmpty() && at >= 0) {
                val from = at - start + cut.length
                addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), from, from + word.length)
                at = plain.indexOf(word, at + word.length)
            }
        }
    }
}

/** Letters before the first found word: it stands on the first of the two lines. */
private const val EXCERPT_LEAD = 24
