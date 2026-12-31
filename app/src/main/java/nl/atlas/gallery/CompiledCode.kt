package nl.atlas.gallery

import android.content.Context
import android.util.Log
import androidx.profileinstaller.ProfileVerifier
import java.io.File

/**
 * #2574: what Android compiled of Atlas before it runs. After an update that is only what the profile inside the
 * APK names; the rest runs uncompiled until Android's nightly optimisation. [machineCodeBytes] is the
 * compiled code this process has mapped, 0 when there is none. [profile] is ProfileVerifier's result code: 1 when
 * the update was compiled with a profile, 2 when it still waits for that, 0 when there was none.
 */
internal data class CompiledCode(val machineCodeBytes: Long?, val profile: Int?, val hoursSinceUpdate: Long?)

/** The runnable parts of the compiled files beside Atlas's own APK, from the text of `/proc/self/maps`. */
internal fun compiledCodeBytes(maps: Sequence<String>, packageName: String): Long = maps.sumOf { line ->
    val path = line.substringAfterLast(' ')
    if (!path.endsWith("/base.odex") || "/$packageName-" !in path) return@sumOf 0L
    val (range, rights) = line.split(' ', limit = 3)
    if ('x' !in rights) return@sumOf 0L
    range.substringAfter('-').toLong(16) - range.substringBefore('-').toLong(16)
}

/** Reads two small files; not for the main thread. */
internal fun readCompiledCode(context: Context, nowMillis: Long = System.currentTimeMillis()): CompiledCode {
    fun <T> read(what: String, block: () -> T): T? = runCatching(block).onFailure {
        Log.w("ATLAS_PERF", "event=compiled_code_unreadable what=$what", it)
    }.getOrNull()
    return CompiledCode(
        machineCodeBytes = read("maps") {
            File("/proc/self/maps").useLines { compiledCodeBytes(it, context.packageName) }
        },
        profile = read("profile") { ProfileVerifier.writeProfileVerification(context).profileInstallResultCode },
        hoursSinceUpdate = read("update") {
            val updated = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            ((nowMillis - updated) / 3_600_000L).takeIf { it >= 0 }
        }
    )
}
