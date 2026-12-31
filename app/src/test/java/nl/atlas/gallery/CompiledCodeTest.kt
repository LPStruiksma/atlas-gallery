package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2574: the diagnostics tell a freshly updated Atlas that Android compiled from one that it did not. */
class CompiledCodeTest {
    private val folder = "/data/app/~~q1w2e3==/nl.atlas.gallery-r4t5y6=="

    @Test fun onlyRunnableCodeOfAtlasItselfCounts() {
        val maps = sequenceOf(
            "7a10000000-7a10400000 r--p 00000000 fe:2d 4711                           $folder/oat/arm64/base.odex",
            "7a10400000-7a10c00000 r-xp 00400000 fe:2d 4711                           $folder/oat/arm64/base.odex",
            "7a10c00000-7a10c01000 --xp 00c00000 fe:2d 4711                           $folder/oat/arm64/base.odex",
            "7a10c01000-7a10c02000 rw-p 00c01000 fe:2d 4711                           $folder/oat/arm64/base.odex",
            "7a20000000-7a20800000 r-xp 00000000 fe:2d 4712                           $folder/lib/arm64/libonnxruntime.so",
            "7a30000000-7a30800000 r-xp 00000000 fe:2d 4713     /data/app/~~a==/com.google.android.webview-b==/oat/arm64/base.odex",
            "7a40000000-7a40800000 r-xp 00000000 00:00 0                              [anon:dalvik-jit-code-cache]",
            "7a50000000-7a50001000 rw-p 00000000 00:00 0 ")
        assertEquals(0x800000L + 0x1000L, compiledCodeBytes(maps, "nl.atlas.gallery"))
    }

    @Test fun nothingCompiledIsZero() {
        val maps = sequenceOf("7a10000000-7a10400000 r--p 00000000 fe:2d 4711 $folder/base.apk", "")
        assertEquals(0L, compiledCodeBytes(maps, "nl.atlas.gallery"))
    }

    @Test fun theDiagnosticsHoldOneLineOfNumbers() {
        val text = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(compiled = CompiledCode(12_345_678L, 1, 7L)))
        assertTrue(text, "Compiled by Android: machine_code_bytes=12345678 profile=1 hours_since_update=7\n" in text)
        val unread = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(compiled = CompiledCode(null, null, null)))
        assertTrue(unread, "Compiled by Android: machine_code_bytes=unavailable profile=unavailable " +
            "hours_since_update=unavailable\n" in unread)
        assertFalse("Compiled by Android" in formatAtlasDiagnostics(AtlasDiagnosticsSnapshot()))
    }
}
