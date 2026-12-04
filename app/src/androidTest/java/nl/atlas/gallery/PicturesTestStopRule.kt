package nl.atlas.gallery

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Installs the intended Pictures startup state before Activity launch, then
 * restores both preference keys even when the journey fails. A null stop
 * means neither key is present, exercising actual first-start migration.
 */
internal class PicturesTestStopRule(private val stop: String?) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val prefs = context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
                val previousZoom = prefs.getString("photos.zoom.v1", null)
                val previousLegacy = if (prefs.contains("photos")) prefs.getInt("photos", 4) else null
                val edit = prefs.edit()
                if (stop == null) edit.remove("photos.zoom.v1").remove("photos")
                else edit.putString("photos.zoom.v1", stop)
                check(edit.commit()) { "Cannot seed Pictures startup preference" }
                try {
                    base.evaluate()
                } finally {
                    val restore = prefs.edit()
                    if (previousZoom == null) restore.remove("photos.zoom.v1")
                    else restore.putString("photos.zoom.v1", previousZoom)
                    if (previousLegacy == null) restore.remove("photos")
                    else restore.putInt("photos", previousLegacy)
                    check(restore.commit()) { "Cannot restore Pictures startup preferences" }
                }
            }
        }
}
