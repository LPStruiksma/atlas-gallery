package nl.atlas.gallery

import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap

/**
 * The count under the headline: the photos are there. "6 photos & videos" over the squares; over the
 * day rows the count of the month on screen, "6 photos" (#2028).
 */
internal val headlineCount: SemanticsMatcher =
    hasTestTag("atlas-header-subtitle") and hasText(" photo", substring = true)

/**
 * Shared self-diagnosing wait for journey tests (#641 follow-up of #653):
 * on timeout the failure message carries every root's unmerged semantics
 * tree (popups and dropdowns are separate roots), so the CI job log names
 * the screen the test was on without the shard's test-result artifact.
 */
fun ComposeTestRule.waitForNode(
    matcher: SemanticsMatcher,
    timeoutMillis: Long = 60_000L,
    useUnmergedTree: Boolean = false
) {
    try {
        waitUntil(timeoutMillis) {
            onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes().isNotEmpty()
        }
    } catch (timeout: ComposeTimeoutException) {
        throw AssertionError("timed out (${timeoutMillis / 1000} s) at ${callerLine()} waiting for " +
            "${matcher.description}; on screen: ${screenDump(matcher.description)}", timeout)
    }
}

/** Brings a row of a lazy list on screen that may still have to be read: a row below the fold is not composed. */
fun ComposeTestRule.awaitInList(listTag: String, matcher: SemanticsMatcher, timeoutMillis: Long = 60_000L) =
    awaitThat("${matcher.description} in $listTag", timeoutMillis) {
        runCatching { onNodeWithTag(listTag).performScrollToNode(matcher) }.isSuccess
    }

/**
 * Every root's unmerged tree, logged in full. Returned on one line as a
 * compact list of the nodes that name the screen (test tags, texts, state,
 * selection, scroll position), skipping media tiles, so a grid full of
 * thumbnails cannot push the header and tab bar past the cap.
 */
fun SemanticsNodeInteractionsProvider.screenDump(what: String): String {
    val tree = runCatching {
        onAllNodes(isRoot(), useUnmergedTree = true).printToString(maxDepth = 40)
    }.getOrElse { "tree unavailable: $it" }
    Log.e("AtlasUiWait", "timed out waiting for $what\n$tree")
    logThreads()
    val compact = runCatching {
        onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .mapNotNull { node -> node.summary() }
            .joinToString(" | ")
    }.getOrElse { "compact dump unavailable: $it" }
    return compact.take(6000)
}

/** A list that never comes is mostly one thread waiting for another: what each was doing (#2621). */
private fun logThreads() = Thread.getAllStackTraces().forEach { (thread, stack) ->
    if (stack.isNotEmpty()) Log.e("AtlasUiWait", "thread ${thread.name} ${thread.state}\n" +
        stack.take(30).joinToString("\n") { "  at $it" })
}

private fun SemanticsNode.summary(): String? {
    val c = config
    val tag = c.getOrNull(SemanticsProperties.TestTag)
    if (tag != null && MEDIA_TILE.containsMatchIn(tag)) return null
    val text = c.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    val desc = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    val state = c.getOrNull(SemanticsProperties.StateDescription)
    val selected = c.getOrNull(SemanticsProperties.Selected)
    val scroll = c.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
    if (tag == null && text == null && state == null && selected == null && scroll == null &&
        (desc == null || desc.startsWith("IMG_") || desc.startsWith("[IMG_"))) return null
    val b = boundsInRoot
    return buildString {
        append(tag ?: "#$id")
        text?.let { append(" text='").append(it).append('\'') }
        if (desc != null && !desc.startsWith("IMG_")) append(" desc='").append(desc).append('\'')
        state?.let { append(" state='").append(it).append('\'') }
        if (selected == true) append(" selected")
        scroll?.let { append(" scroll=").append(it.value()).append('/').append(it.maxValue()) }
        append(" @").append(b.top.toInt()).append("..").append(b.bottom.toInt())
    }
}

private val MEDIA_TILE = Regex("-media-|thumbnail-|tile-")

/** The test file and line that called the wait, so a shared helper still names its step. */
private fun callerLine(): String = Throwable().stackTrace
    .firstOrNull { it.fileName?.endsWith("Test.kt") == true && !it.methodName.startsWith("waitFor") }
    ?.let { "${it.fileName}:${it.lineNumber}" } ?: "unknown step"

/**
 * BRAND-L4 (#657): People is a Collections section, not a slab place. Open it
 * the way a person does: tap Collections in the slab, then the People section.
 */
fun ComposeTestRule.openPeopleSection(timeoutMillis: Long = 60_000L) {
    val albums = androidx.compose.ui.test.hasTestTag("atlas-nav-albums")
    val people = androidx.compose.ui.test.hasTestTag("atlas-collections-people")
    waitForNode(albums, timeoutMillis)
    // Paired before/after captures (BRAND-L2, shard 0) run this candidate test
    // APK against the installed pre-L4 baseline too, which still has a People
    // tab: use it there.
    val legacyPeopleTab = androidx.compose.ui.test.hasTestTag("atlas-nav-people")
    if (exists(legacyPeopleTab)) {
        tap(legacyPeopleTab, timeoutMs = timeoutMillis) {
            exists(androidx.compose.ui.test.hasTestTag("atlas-people-home"))
        }
        return
    }
    val landing = androidx.compose.ui.test.hasTestTag("atlas-collections-landing")
    tap(albums, timeoutMs = timeoutMillis) { exists(landing) || exists(people) }
    if (exists(landing)) {
        openCollectionsCategory("people", androidx.compose.ui.test.hasTestTag("atlas-people-home"), timeoutMillis)
    } else {
        // Paired pre-L5 baseline still uses the selected section chip.
        tap(people, timeoutMs = timeoutMillis) {
            exists(people and androidx.compose.ui.test.isSelected())
        }
    }
}

/**
 * BRAND-L7 (#660): opens the global Search tab. The slab's search sphere first
 * grows into the current screen's own search above the slab; its Whole
 * library chip is the handoff to the Search tab (cleared query, as FIND-5).
 * A screen without its own search (the Search tab itself) goes straight there.
 */
fun ComposeTestRule.openGlobalSearch() {
    tap(androidx.compose.ui.test.hasTestTag("atlas-nav-search")) {
        exists(androidx.compose.ui.test.hasTestTag("atlas-search-field")) ||
            exists(androidx.compose.ui.test.hasTestTag("atlas-bottom-search"))
    }
    if (!exists(androidx.compose.ui.test.hasTestTag("atlas-search-field"))) {
        // The bar opens with the keyboard, which lifts it, and the keyboard can
        // arrive after the screen first holds still. A semantics click lands
        // where the chip is at that moment, so a late lift can't break the tap.
        awaitScreenStill("the search bar open")
        onNode(androidx.compose.ui.test.hasTestTag("atlas-search-scope-library")).performClick()
        waitUntil(10_000) { exists(androidx.compose.ui.test.hasTestTag("atlas-search-field")) }
        // The bar and its keyboard leave; later taps on the slab need it settled.
        awaitScreenStill("the Search tab open")
    }
}

/** Settings is on screen: opens its pages one after the other, each by its row on the page before (#1213). */
fun ComposeTestRule.openSettingsPages(vararg rows: String) = rows.forEach { row ->
    waitForNode(androidx.compose.ui.test.hasTestTag(row))
    tap(androidx.compose.ui.test.hasTestTag(row))
    waitForIdle()
}

/** Open the real Albums category, not merely the Collections slab destination.
 * Paired capture tests also run against a baseline without the L5 landing.
 */
fun ComposeTestRule.openAlbumsSection(timeoutMillis: Long = 60_000L) {
    val slab = androidx.compose.ui.test.hasTestTag("atlas-nav-albums")
    val grid = androidx.compose.ui.test.hasTestTag("atlas-album-grid")
    val landing = androidx.compose.ui.test.hasTestTag("atlas-collections-landing")
    waitForNode(slab, timeoutMillis)
    tap(slab, timeoutMs = timeoutMillis) { exists(landing) || exists(grid) }
    if (exists(landing)) {
        openCollectionsCategory("albums", grid, timeoutMillis)
    }
    waitForNode(grid, timeoutMillis)
}

/**
 * In Albums: waits for [card] and brings it above the slab. With large text the folders start below the
 * first screen, where the grid has no card for them yet.
 */
fun ComposeTestRule.bringAlbumCard(card: SemanticsMatcher, timeoutMillis: Long = 60_000L) {
    awaitThat("album card ${card.description}", timeoutMillis) {
        runCatching { onNodeWithTag("atlas-album-grid").performScrollToNode(card) }.isSuccess
    }
    liftAboveNavPill(card, "atlas-album-grid")
}

/** ONE-5 (#1219): opens a page from a row of Collections, from wherever the slab is on screen. */
fun ComposeTestRule.openFromCollections(
    row: String, destination: SemanticsMatcher, timeoutMillis: Long = 60_000L
) {
    val slab = androidx.compose.ui.test.hasTestTag("atlas-nav-albums")
    val landing = androidx.compose.ui.test.hasTestTag("atlas-collections-landing")
    waitForNode(slab, timeoutMillis)
    if (!exists(landing)) tap(slab, timeoutMs = timeoutMillis) { exists(landing) }
    val wanted = androidx.compose.ui.test.hasTestTag(row)
    waitForNode(landing, timeoutMillis)
    tapInList(wanted, "atlas-collections-list", timeoutMillis) { exists(destination) }
}

/** ONE-7 (#1222): Clean up, from its row in Collections. */
fun ComposeTestRule.openCleanUp(timeoutMillis: Long = 60_000L) =
    openFromCollections("atlas-collections-clean-up",
        androidx.compose.ui.test.hasTestTag("atlas-clean-up"), timeoutMillis)

/** A row of Clean up: `exact`, `similar`, `largest`, `one-by-one` or `storage`. */
fun ComposeTestRule.openCleanUpRow(name: String, destination: SemanticsMatcher, timeoutMillis: Long = 60_000L) {
    val row = androidx.compose.ui.test.hasTestTag("atlas-clean-up-$name")
    tapInList(row, "atlas-clean-up-list", timeoutMillis) { exists(destination) }
}

/** Collections → Clean up → Exact copies, or with [similar] Similar photos. */
fun ComposeTestRule.openPhotoDna(timeoutMillis: Long = 60_000L, similar: Boolean = false) {
    openCleanUp(timeoutMillis)
    openCleanUpRow(if (similar) "similar" else "exact",
        androidx.compose.ui.test.hasTestTag("atlas-photo-dna"), timeoutMillis)
}

/** Settings from the gear of Collections, the way there from People and Albums (#1219, #1221). */
fun ComposeTestRule.openSettingsFromCollections(timeoutMillis: Long = 60_000L) {
    val landing = androidx.compose.ui.test.hasTestTag("atlas-collections-landing")
    val settings = androidx.compose.ui.test.hasTestTag("atlas-settings-screen")
    if (!exists(landing))
        tap(androidx.compose.ui.test.hasTestTag("atlas-nav-albums"), timeoutMs = timeoutMillis) { exists(landing) }
    tap(androidx.compose.ui.test.hasTestTag("atlas-collections-settings"), timeoutMs = timeoutMillis) { exists(settings) }
}

/** #1221: who is hidden or ignored is a row of Collections, Hidden, once there is somebody. */
fun ComposeTestRule.openLeftOutPeople(ignored: Boolean = false, timeoutMillis: Long = 60_000L) {
    openFromCollections("atlas-albums-hidden-row", androidx.compose.ui.test.hasTestTag("atlas-hidden"), timeoutMillis)
    val list = androidx.compose.ui.test.hasTestTag(if (ignored) "atlas-people-ignored" else "atlas-people-hidden")
    val row = androidx.compose.ui.test.hasTestTag(if (ignored) "atlas-ignored-people-open" else "atlas-hidden-people-open")
    waitForNode(row, timeoutMillis)
    tap(row, timeoutMs = timeoutMillis) { exists(list) }
}

/** #1227: which albums are hidden is chosen on a page of Hidden. */
fun ComposeTestRule.openHideAlbums(timeoutMillis: Long = 60_000L) {
    openFromCollections("atlas-albums-hidden-row", androidx.compose.ui.test.hasTestTag("atlas-hidden"), timeoutMillis)
    val grid = androidx.compose.ui.test.hasTestTag("atlas-hide-albums-grid")
    tap(androidx.compose.ui.test.hasTestTag("atlas-hide-albums-open"), timeoutMs = timeoutMillis) { exists(grid) }
}

/** Stories, from its row in Collections. */
fun ComposeTestRule.openStories(timeoutMillis: Long = 60_000L) =
    openFromCollections("atlas-collections-category-stories",
        androidx.compose.ui.test.hasTestTag("atlas-stories-back"), timeoutMillis)

/** The category can be below the fold after named rows or at large font scale. */
fun ComposeTestRule.openCollectionsCategory(
    name: String,
    destination: SemanticsMatcher,
    timeoutMillis: Long = 60_000L
) {
    waitForNode(androidx.compose.ui.test.hasTestTag("atlas-collections-landing"), timeoutMillis)
    val category = androidx.compose.ui.test.hasTestTag("atlas-collections-category-$name")
    tapInList(category, "atlas-collections-list", timeoutMillis) { exists(destination) }
    waitForNode(destination, timeoutMillis)
}

/**
 * A tap on [row] of the list [listTag], clear of the floating bar. A page that is still filling in can
 * move the row under the bar after it was lifted (#2697): then it is brought in and checked again.
 */
fun ComposeTestRule.tapInList(
    row: SemanticsMatcher, listTag: String, timeoutMillis: Long = 60_000L, effect: () -> Boolean
) = tap(row, timeoutMs = timeoutMillis, clearOf = hasTestTag("atlas-nav-pill"), bringIn = {
    onNodeWithTag(listTag).performScrollToNode(row)
    liftAboveNavPill(row, listTag)
}, effect = effect)

/**
 * The list runs under the floating nav pill (#652), so a row that
 * performScrollToNode brought into the viewport can still sit behind the pill,
 * where a tap lands on the pill (a tall headline at 200 % font does this to the
 * last Collections rows). Scroll the list just far enough that the row's
 * bottom clears the pill's top.
 */
fun ComposeTestRule.liftAboveNavPill(row: SemanticsMatcher, listTag: String) {
    waitForIdle()
    val pillTop = onAllNodes(androidx.compose.ui.test.hasTestTag("atlas-nav-pill"))
        .fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: return
    val node = onAllNodes(row).fetchSemanticsNodes().firstOrNull() ?: return
    val bottom = node.boundsInRoot.top + node.size.height
    val margin = 8f * node.layoutInfo.density.density
    if (bottom + margin <= pillTop) return
    val list = onNodeWithTag(listTag).fetchSemanticsNode()
    val scrollBy = list.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) ?: return
    runOnIdle { scrollBy.action?.invoke(0f, bottom + margin - pillTop) }
    waitForIdle()
}
