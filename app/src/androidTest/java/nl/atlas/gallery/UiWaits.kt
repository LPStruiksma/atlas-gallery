package nl.atlas.gallery

import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap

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
    val compact = runCatching {
        onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .mapNotNull { node -> node.summary() }
            .joinToString(" | ")
    }.getOrElse { "compact dump unavailable: $it" }
    return compact.take(6000)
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
    tap(albums, timeoutMs = timeoutMillis) { exists(people) }
    // People keeps Collections current; its section pill turns selected.
    tap(people, timeoutMs = timeoutMillis) {
        exists(people and androidx.compose.ui.test.isSelected())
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
