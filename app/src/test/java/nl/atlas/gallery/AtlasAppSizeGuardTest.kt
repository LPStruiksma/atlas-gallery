package nl.atlas.gallery

import java.io.DataInputStream
import org.junit.Assert.assertEquals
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
 *
 * #2266: its lambdas have a ceiling too. Every local of AtlasApp() that a lambda uses becomes a
 * parameter of that lambda's method, and a method takes at most 255 of them (Long and Double count
 * twice). One more compiles without a word, and then the app does not start: "Too many arguments in
 * method signature". The Scaffold's content is the one that is nearly full. If this fails: do not
 * read another local there; pass one holder object, or move a page out with what it needs.
 */
class AtlasAppSizeGuardTest {
    @Test fun atlasAppBytecodeStaysWellBelowTheJvmMethodLimit() {
        val size = methods.filter { it.name == "AtlasApp" }.maxOf { it.bytes }
        assertTrue("AtlasApp() is $size bytes; limit for this guard is $GUARD_BYTES " +
            "(JVM hard limit 65,535). Move a route body out of AtlasApp.", size <= GUARD_BYTES)
    }

    @Test fun noLambdaOfAtlasAppNeedsMoreParametersThanAMethodCanHave() {
        val fullest = methods.maxBy { it.parameters }
        assertTrue("${fullest.name} has ${fullest.parameters} parameters; limit for this guard is " +
            "$GUARD_PARAMETERS (JVM hard limit 255, past it the app does not start). It captures too many " +
            "locals of AtlasApp: pass one holder, or move a page out.", fullest.parameters <= GUARD_PARAMETERS)
        assertTrue("no lambda of AtlasApp was found, so nothing was guarded",
            methods.any { it.name.startsWith("AtlasApp\$lambda") })
    }

    @Test fun parametersAreCountedAsTheJvmDoes() {
        assertEquals(0, parameterSlots("()V", static = true))
        assertEquals("this", 1, parameterSlots("()V", static = false))
        assertEquals("a Long and a Double count twice; arrays of them do not", 9,
            parameterSlots("(IJDZ[J[[DLjava/lang/String;)V", static = true))
    }

    private data class Method(val name: String, val parameters: Int, val bytes: Int)

    private val methods by lazy { read("nl/atlas/gallery/MainActivityKt.class") }

    private fun parameterSlots(descriptor: String, static: Boolean): Int {
        var slots = if (static) 0 else 1
        var at = 1
        while (descriptor[at] != ')') {
            val array = descriptor[at] == '['
            while (descriptor[at] == '[') at++
            slots += if (!array && (descriptor[at] == 'J' || descriptor[at] == 'D')) 2 else 1
            at = if (descriptor[at] == 'L') descriptor.indexOf(';', at) + 1 else at + 1
        }
        return slots
    }

    private fun read(resource: String): List<Method> {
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
            return List(d.readUnsignedShort()) { // methods
                val static = d.readUnsignedShort() and 0x0008 != 0
                val name = checkNotNull(utf8[d.readUnsignedShort()])
                val descriptor = checkNotNull(utf8[d.readUnsignedShort()])
                var bytes = 0
                repeat(d.readUnsignedShort()) {
                    val attr = utf8[d.readUnsignedShort()]
                    val length = d.readInt()
                    if (attr == "Code") {
                        d.skipBytes(4)
                        bytes = d.readInt()
                        d.skipBytes(length - 8)
                    } else d.skipBytes(length)
                }
                Method(name, parameterSlots(descriptor, static), bytes)
            }
        }
    }

    private fun skipAttributes(d: DataInputStream) {
        repeat(d.readUnsignedShort()) { d.skipBytes(2); d.skipBytes(d.readInt()) }
    }

    private companion object {
        const val GUARD_BYTES = 58_000
        const val GUARD_PARAMETERS = 253
    }
}
