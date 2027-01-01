package nl.atlas.gallery

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.lang.ref.WeakReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** #2580: a real heap dump of this JVM, with things in it whose holders are known. */
class HeapContentsTest {
    @get:Rule val folder = TemporaryFolder()

    private class Codes(val numbers: ShortArray)
    private class Shelf(val codes: List<Codes>, val also: WeakReference<List<Codes>>)
    private class Table(val rows: Array<DoubleArray>)
    private object Kept { @JvmField var chars = CharArray(3_000_000) }

    /** What `jmap -dump:live` does. By name: Android's library, which this is compiled against, lacks these. */
    private fun dump(): File = File(folder.root, "test.hprof").also {
        val diagnostic = Class.forName("com.sun.management.HotSpotDiagnosticMXBean")
        val bean = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getPlatformMXBean", Class::class.java).invoke(null, diagnostic)
        diagnostic.getMethod("dumpHeap", String::class.java, Boolean::class.javaPrimitiveType).invoke(bean, it.path, true)
    }

    @Test fun theLargestClassesAreNamedWithTheFieldsThatHoldThem() {
        val codes = ArrayList(List(40_000) { Codes(ShortArray(500)) })
        val shelf = Shelf(codes, WeakReference(codes))
        val table = Table(Array(6) { DoubleArray(1_000_000) })
        Kept.chars[0] = 'a'

        val contents = HeapContents.read(dump(), classes = 60, atLeast = 0)
        fun held(name: String) = contents.classes.single { it.name == name }

        val shorts = held("short[]")
        assertTrue("$shorts", shorts.objects >= 40_000 && shorts.bytes in 40_000L * 1_016..45_000_000L)
        assertEquals("HeapContentsTest\$Codes.numbers", shorts.holders.first().first)
        assertTrue("$shorts", shorts.holders.first().second >= 95)

        // Through the arrays and lists on the way, and not by the weak reference.
        assertEquals("HeapContentsTest\$Table.rows", held("double[]").holders.first().first)
        assertEquals("HeapContentsTest\$Kept.chars", held("char[]").holders.first().first)
        val one = held("nl.atlas.gallery.HeapContentsTest\$Codes")
        assertEquals(40_000L, one.objects)
        assertEquals(listOf("HeapContentsTest\$Shelf.codes" to 100), one.holders)

        assertEquals(contents.classes.sortedByDescending { it.bytes }, contents.classes)
        assertTrue(contents.bytes >= 48_000_000L + 40_000_000L + 6_000_000L)
        assertTrue(shelf.codes.size + table.rows.size > 0)
    }

    @Test fun theReportHoldsNumbersAndNamesOfTheCodeOnly() {
        val secret = List(50_000) { "holiday-in-$it-with-someone" }
        val report = HeapContents.read(dump()).report()
        assertFalse(report, "holiday" in report || "someone" in report)
        assertTrue(report, Regex("^\\d+\\.\\d MB in \\d+ objects, the largest first\n\\d+\\.\\d MB · \\d+x ").containsMatchIn(report))
        assertEquals(50_000, secret.size)
    }

    @Test fun aDumpThatStopsHalfwaySaysWhere() {
        val whole = dump()
        val half = File(folder.root, "half.hprof")
        whole.inputStream().use { from -> half.outputStream().use { to -> to.write(from.readNBytes((whole.length() / 2).toInt())) } }
        val stopped = runCatching { HeapContents.read(half) }.exceptionOrNull()
        assertTrue("$stopped", stopped is java.io.EOFException && "the dump ends at ${half.length()}" in stopped.message!!)
    }

    /** What only Android writes: 4-byte ids, its own records, text as an array, a class's size as one too. */
    @Test fun androidsOwnFormat() {
        val dump = File(folder.root, "android.hprof")
        DataOutputStream(dump.outputStream().buffered()).use { out ->
            out.write("JAVA PROFILE 1.0.3\u0000".toByteArray())
            out.writeInt(4)
            out.writeLong(0)
            fun record(tag: Int, body: DataOutputStream.() -> Unit) {
                val bytes = ByteArrayOutputStream().also { DataOutputStream(it).body() }.toByteArray()
                out.writeByte(tag); out.writeInt(0); out.writeInt(bytes.size); out.write(bytes)
            }
            listOf(1 to "java.lang.String", 2 to "value", 3 to "count", 4 to "nl.atlas.gallery.Shelf", 5 to "title",
                6 to "\$classOverhead", 7 to "app", 8 to "java.lang.Object", 9 to "nl.atlas.gallery.Shelf[]")
                .forEach { (id, text) -> record(0x01) { writeInt(id); write(text.toByteArray()) } }
            listOf(0x108 to 8, 0x101 to 1, 0x104 to 4, 0x109 to 9).forEachIndexed { i, (type, name) ->
                record(0x02) { writeInt(i + 1); writeInt(type); writeInt(0); writeInt(name) }
            }
            fun DataOutputStream.type(
                id: Int, parent: Int, bytes: Int, static: List<Pair<Int, Int>>, fields: List<Pair<Int, Int>>
            ) {
                writeByte(0x20); writeInt(id); writeInt(0); writeInt(parent); repeat(5) { writeInt(0) }; writeInt(bytes)
                writeShort(0)
                writeShort(static.size); static.forEach { (name, at) -> writeInt(name); writeByte(2); writeInt(at) }
                writeShort(fields.size); fields.forEach { (name, type) -> writeInt(name); writeByte(type) }
            }
            record(0x1C) {
                writeByte(0xFE); writeInt('A'.code); writeInt(7) // The heap that follows: the app's.
                writeByte(0x89); writeInt(0x1000) // An interned text,
                writeByte(0x8D); writeInt(0x2000) // something of the runtime,
                writeByte(0x8E); writeInt(0x2000); writeInt(0); writeInt(0) // and a monitor of native code.
                type(0x108, 0, 8, emptyList(), emptyList())
                type(0x101, 0x108, 0, emptyList(), listOf(3 to 10, 2 to 2))
                type(0x104, 0x108, 12, listOf(6 to 0x5000), listOf(5 to 2))
                type(0x109, 0x108, 0, emptyList(), emptyList())
                writeByte(0x23); writeInt(0x5000); writeInt(0); writeInt(600_000); writeByte(8); write(ByteArray(600_000))
            }
            record(0x1C) {
                writeByte(0x21); writeInt(0x1000); writeInt(0); writeInt(0x101); writeInt(8); writeInt(1_400_000); writeInt(0x1010)
                writeByte(0x23); writeInt(0x1010); writeInt(0); writeInt(1_400_000); writeByte(8); write(ByteArray(1_400_000))
                writeByte(0x21); writeInt(0x2000); writeInt(0); writeInt(0x104); writeInt(4); writeInt(0x1000)
                writeByte(0x22); writeInt(0x3000); writeInt(0); writeInt(200_000); writeInt(0x109)
                repeat(200_000) { writeInt(0x2000) }
            }
            record(0x2C) {}
        }
        assertEquals(HeapContents(2_000_032L + 800_016L + 16L + 16L, 5, listOf(
            HeapContents.HeldClass("byte[]", 2, 2_000_032L, listOf("Shelf.title" to 69, "loaded classes" to 31)),
            HeapContents.HeldClass("nl.atlas.gallery.Shelf[]", 1, 800_016L, listOf("no field found" to 100))
        )), HeapContents.read(dump))
    }
}
