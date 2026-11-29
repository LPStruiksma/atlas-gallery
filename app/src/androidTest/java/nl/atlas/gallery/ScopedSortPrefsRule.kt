package nl.atlas.gallery

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Puts the scoped-sort preferences into a known state BEFORE the Activity is launched
 * (place it in the rule chain outside `createAndroidComposeRule`), then restores what
 * was there. Seeding after launch is too late: the app reads these preferences while it
 * composes, so a seed written afterwards is only seen if some earlier journey left the
 * same value behind.
 *
 * Every key starting with one of [prefixes] is cleared first, then [seed] is written.
 * Values are Strings or Longs, as the app stores them.
 */
internal class ScopedSortPrefsRule(
    private val prefixes: List<String>,
    private val seed: Map<String, Any> = emptyMap()
) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val prefs = InstrumentationRegistry.getInstrumentation().targetContext
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val before = prefs.all.filterKeys { key -> prefixes.any(key::startsWith) }
                write(prefs, before.keys, seed)
                try {
                    base.evaluate()
                } finally {
                    write(prefs, prefs.all.keys.filter { key -> prefixes.any(key::startsWith) }, before)
                }
            }
        }

    private fun write(prefs: android.content.SharedPreferences, clear: Collection<String>, put: Map<String, Any?>) {
        val editor = prefs.edit()
        clear.forEach { editor.remove(it) }
        put.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Long -> editor.putLong(key, value)
                else -> error("unsupported scoped-sort preference $key")
            }
        }
        check(editor.commit()) { "could not write scoped-sort preferences" }
    }

    companion object {
        const val PREFS = "atlas_media_sort"
        val ALL_SCOPES = listOf("pictures.", "album.", "folder.", "person.", "reviewed-person.", "insights.")
    }
}
