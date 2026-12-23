package nl.atlas.gallery

import java.io.DataInputStream
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * APP-SIZE (#2025): `AtlasApp()` is one JVM method with a hard 65,535-byte
 * bytecode ceiling, and a method past it fails with "Method too large" only at
 * compile time. This reads the compiled class and fails early, well before the
 * ceiling, so the next drift is caught here instead of by a broken build.
 * If it fails: lift a route body out of AtlasApp (see AtlasAppRoutes.kt, or wrap
 * it in a local @Composable fun), then re-measure with
 * `javap -c -p MainActivityKt.class`.
 */
class AtlasAppSizeGuardTest {
    @Test fun atlasAppBytecodeStaysWellBelowTheJvmMethodLimit() {
        val size = codeLength("nl/atlas/gallery/MainActivityKt.class", "AtlasApp")
        assertTrue("AtlasApp() is $size bytes; limit for this guard is $GUARD_BYTES " +
            "(JVM hard limit 65,535). Move a route body out of AtlasApp.", size <= GUARD_BYTES)
    }

    private fun codeLength(resource: String, method: String): Int {
        val stream = checkNotNull(javaClass.classLoader!!.getResourceAsStream(resource)) {
            "missing $resource"
        }
        DataInputStream(stream.buffered()).use { d ->
            d.readInt(); d.readUnsignedShort(); d.readUnsignedShort()
            val count = d.readUnsignedShort()
            val utf8 = arrayOfNulls<String>(count)
            var i = 1
            while (i < count) {
                when (val tag = d.readUnsignedByte()) {
                    1 -> utf8[i] = d.readUTF()
                    3, 4, 9, 10, 11, 12, 17, 18 -> d.skipBytes(4)
                    5, 6 -> { d.skipBytes(8); i++ }
                    7, 8, 16, 19, 20 -> d.skipBytes(2)
                    15 -> d.skipBytes(3)
                    else -> error("constant pool tag $tag")
                }
                i++
            }
            d.skipBytes(6)
            d.skipBytes(2 * d.readUnsignedShort())
            repeat(d.readUnsignedShort()) { // fields
                d.skipBytes(6); skipAttributes(d)
            }
            var found = -1
            repeat(d.readUnsignedShort()) { // methods
                d.skipBytes(2)
                val name = utf8[d.readUnsignedShort()]
                d.skipBytes(2)
                repeat(d.readUnsignedShort()) {
                    val attr = utf8[d.readUnsignedShort()]
                    val length = d.readInt()
                    if (name == method && attr == "Code") {
                        d.skipBytes(4)
                        found = maxOf(found, d.readInt())
                        d.skipBytes(length - 8)
                    } else d.skipBytes(length)
                }
            }
            check(found >= 0) { "$method not found in $resource" }
            return found
        }
    }

    private fun skipAttributes(d: DataInputStream) {
        repeat(d.readUnsignedShort()) { d.skipBytes(2); d.skipBytes(d.readInt()) }
    }

    private companion object { const val GUARD_BYTES = 58_000 }
}
