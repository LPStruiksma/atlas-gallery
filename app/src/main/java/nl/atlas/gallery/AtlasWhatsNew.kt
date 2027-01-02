package nl.atlas.gallery

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasSpace
import org.json.JSONObject

/**
 * #675: the in-app changelog. `scripts/atlas_release.py` (#674) writes
 * `assets/atlas_changelog.json` into each signed release from `changelog.d/`;
 * debug and test builds have none and show the empty state. Read-only, local,
 * no preference and no network.
 */
@Immutable
data class AtlasChangelog(val releases: List<Release>) {
    @Immutable
    data class Release(val version: String, val build: Long?, val date: LocalDate?,
                       val groups: List<Group>)

    @Immutable
    data class Group(val type: String, val title: String, val entries: List<String>)

    companion object {
        const val ASSET = "atlas_changelog.json"
        private val GROUP_ORDER = listOf("major", "feature", "improvement", "fix")
        private const val MAX_RELEASES = 500
        private const val MAX_BYTES = 512 * 1024

        /** Null when the text is not a schema-1 changelog; bad entries are skipped. */
        fun parse(text: String): AtlasChangelog? = runCatching {
            val root = JSONObject(text)
            if (root.optInt("schema") != 1) return null
            val list = root.getJSONArray("releases")
            val releases = (0 until minOf(list.length(), MAX_RELEASES)).mapNotNull { i ->
                val r = list.optJSONObject(i) ?: return@mapNotNull null
                val version = r.optString("version").takeIf {
                    Regex("""\d{1,4}\.\d{1,4}\.\d{1,5}""").matches(it)
                } ?: return@mapNotNull null
                val groupsJson = r.optJSONArray("groups")
                val groups = (0 until (groupsJson?.length() ?: 0)).mapNotNull { g ->
                    val o = groupsJson!!.optJSONObject(g) ?: return@mapNotNull null
                    val type = o.optString("type")
                    if (type !in GROUP_ORDER) return@mapNotNull null
                    val entriesJson = o.optJSONArray("entries") ?: return@mapNotNull null
                    val entries = (0 until entriesJson.length())
                        .mapNotNull { e -> entriesJson.optString(e).trim().takeIf { it.isNotEmpty() } }
                    if (entries.isEmpty()) null
                    else Group(type, o.optString("title").ifBlank { defaultTitle(type) }, entries)
                }.sortedBy { GROUP_ORDER.indexOf(it.type) }
                Release(version, r.optLong("build").takeIf { it > 0 },
                    runCatching { LocalDate.parse(r.optString("date")) }.getOrNull(), groups)
            }
            AtlasChangelog(releases)
        }.getOrNull()

        fun load(context: Context): AtlasChangelog? = runCatching {
            context.assets.open(ASSET).use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > MAX_BYTES) null else parse(bytes.toString(Charsets.UTF_8))
            }
        }.getOrNull()

        private fun defaultTitle(type: String) = when (type) {
            "major" -> "Big changes"
            "feature" -> "New"
            "improvement" -> "Improved"
            else -> "Fixed"
        }
    }
}

private val WHATS_NEW_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)

internal fun whatsNewSubline(release: AtlasChangelog.Release): String? = listOfNotNull(
    release.date?.format(WHATS_NEW_DATE),
    release.build?.let { "build $it" }
).joinToString(", ").ifEmpty { null }

/** The line under "What's new" in Settings: this version and, in a release, its day. */
internal fun whatsNewRowValue(changelog: AtlasChangelog?, installedVersion: String): String =
    listOfNotNull(installedVersion, changelog?.releases?.firstOrNull { it.version == installedVersion }
        ?.date?.format(WHATS_NEW_DATE)).joinToString(", ")

@Composable
internal fun AtlasWhatsNewScreen(
    changelog: AtlasChangelog?,
    installedVersion: String,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    SettingsPage("What's new", onBack, "atlas-whats-new-list", Modifier.testTag("atlas-whats-new-screen"),
        backTag = "atlas-whats-new-back") {
        val releases = changelog?.releases.orEmpty()
        if (releases.isEmpty()) SettingsText(
            "This build has no release notes. Versions installed from Obtainium include them.",
            "atlas-whats-new-empty")
        releases.forEach { WhatsNewRelease(it, installed = it.version == installedVersion) }
    }
}

@Composable
private fun WhatsNewRelease(release: AtlasChangelog.Release, installed: Boolean) {
    SettingsGroup("Version ${release.version}", "atlas-whats-new-release-${release.version}") {
        Column(Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            Column {
                whatsNewSubline(release)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = quiet)
                }
                if (installed) Text("Installed version", Modifier.testTag("atlas-whats-new-installed"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (release.groups.isEmpty()) {
                Text("Small fixes and maintenance.", style = MaterialTheme.typography.bodyLarge)
            }
            release.groups.forEach { group ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(group.title, Modifier.semantics { heading() }, style = MaterialTheme.typography
                        .bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                    // Bullet centred on the first line at any font scale (#675 brief item 7).
                    val entryStyle = MaterialTheme.typography.bodyLarge
                    val bulletTop = with(LocalDensity.current) {
                        ((entryStyle.lineHeight.toDp() - 5.dp) / 2).coerceAtLeast(0.dp)
                    }
                    group.entries.forEach { entry ->
                        Row {
                            Box(Modifier.padding(top = bulletTop).size(5.dp).clip(CircleShape).background(quiet))
                            Spacer(Modifier.width(12.dp))
                            Text(entry, Modifier.weight(1f), style = entryStyle)
                        }
                    }
                }
            }
        }
    }
}
