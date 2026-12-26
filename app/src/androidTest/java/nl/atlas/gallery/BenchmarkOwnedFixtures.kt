package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Benchmark-specific owner; no changes to other synthetic journey fixtures.
 * Wrap the activity rule with this rule. Only exact returned insert URIs are
 * deleted, including partial setup. IDs are never inferred from folder queries.
 */
internal class BenchmarkOwnedFixtures : TestRule {
    private val video = BenchmarkVideoFixture()
    private val photos = mutableListOf<Uri>()

    fun ownedIds(): Set<Long> = BenchmarkSelection.requireOwnedIds(
        photos.map { ContentUris.parseId(it) } + requireNotNull(video.publishedId),
        PerformanceSuiteTest.FIXTURE_COUNT)

    /** Wait for a real permission-scoped publication, not the startup cache.
     * Once all IDs are present, validate exact identity and adjacency; a bad
     * publication must not be used as evidence or silently replaced by names.
     */
    fun awaitPublication(compose: ComposeTestRule, vm: GalleryViewModel): List<MediaRecord> {
        val ids = ownedIds()
        compose.waitUntil(90_000L) {
            val pub = vm.publishedInventory.value
            !vm.busy.value && !pub.fromCache &&
                pub.observedGrant?.images == true && pub.observedGrant?.videos == true &&
                pub.items.count { it.id in ids } >= ids.size
        }
        val pub = vm.publishedInventory.value
        check(!vm.busy.value && !pub.fromCache &&
            pub.observedGrant?.images == true && pub.observedGrant?.videos == true) {
            "Benchmark inventory changed before selection"
        }
        val items = pub.items.toList()
        BenchmarkSelection.fromNewestPublication(items, ids, PerformanceSuiteTest.PHOTO_COUNT)
        return items
    }

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                check(Build.VERSION.SDK_INT == 35 &&
                    (Build.HARDWARE.contains("ranchu", true) ||
                        Build.HARDWARE.contains("goldfish", true)) &&
                    (Build.FINGERPRINT.contains("generic", true) ||
                        Build.PRODUCT.contains("sdk", true))) {
                    "BENCH-RUN-1 requires a disposable API 35 emulator"
                }
                check(photos.isEmpty())
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val context = instrumentation.targetContext
                val resolver = context.contentResolver
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
                clearGalleryInventoryCacheForTest(context)
                var failure: Throwable? = null
                try {
                    repeat(PerformanceSuiteTest.PHOTO_COUNT) { index ->
                        val step = index + 1
                        val taken = 1_800_000_000_000L - step * 60_000L
                        val uri = requireNotNull(resolver.insert(
                            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                            ContentValues().apply {
                                put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_BENCH_1241_${step}.png")
                                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/${PerformanceSuiteTest.FIXTURE_FOLDER}/")
                                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                                put(MediaStore.MediaColumns.IS_PENDING, 1)
                            })) { "Cannot insert benchmark photo $step" }
                        photos += uri
                        val bitmap = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.HSVToColor(floatArrayOf((step * 47f) % 360f, .6f, .85f)))
                            requireNotNull(resolver.openOutputStream(uri)).use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally {
                            bitmap.recycle()
                        }
                        check(resolver.update(uri, ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                            put(MediaStore.Images.Media.DATE_TAKEN, taken)
                        }, null, null) == 1) { "Cannot publish benchmark photo $step: $uri" }
                    }
                    video.apply(object : Statement() {
                        override fun evaluate() {
                            ownedIds()
                            base.evaluate()
                        }
                    }, description).evaluate()
                } catch (error: Throwable) {
                    failure = error
                    throw error
                } finally {
                    var cleanupFailure: Throwable? = null
                    for (uri in photos.asReversed()) {
                        try {
                            check(resolver.delete(uri, null, null) == 1) {
                                "Synthetic benchmark photo cleanup failed: $uri"
                            }
                        } catch (error: Throwable) {
                            val original = cleanupFailure
                            if (original == null) cleanupFailure = error else original.addSuppressed(error)
                        }
                    }
                    photos.clear()
                    cleanupFailure?.let { error ->
                        val original = failure
                        if (original == null) throw error else original.addSuppressed(error)
                    }
                }
            }
        }
}
