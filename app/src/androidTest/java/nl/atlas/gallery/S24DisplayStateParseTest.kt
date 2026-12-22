package nl.atlas.gallery

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #968: S24DisplayRule may only change a display whose state it could read,
 * because it must put that state back. A read that failed, came back empty
 * or does not parse is unknown, never "the default display".
 */
@RunWith(AndroidJUnit4::class)
class S24DisplayStateParseTest {
    private val size = "Physical size: 1080x2400\n"
    private val density = "Physical density: 420\n"

    @Test fun physicalDisplayHasNoOverride() {
        assertEquals(
            DisplayState(DisplayMode("1080x2400", 420), sizeOverridden = false, densityOverridden = false),
            parseDisplayState(size, density))
    }

    @Test fun overridesAreTheModeInForceAndAreRemembered() {
        assertEquals(
            DisplayState(DisplayMode("1080x2340", 450), sizeOverridden = true, densityOverridden = true),
            parseDisplayState(size + "Override size: 1080x2340\n", density + "Override density: 450\n"))
        assertEquals(
            DisplayState(DisplayMode("1080x2400", 450), sizeOverridden = false, densityOverridden = true),
            parseDisplayState(size, density + "Override density: 450\r\n"))
    }

    @Test fun aFailedReadIsUnknown() {
        assertNull(parseDisplayState("error: closed", density))
        assertNull(parseDisplayState(size, "cmd: Can't find service: window"))
        assertNull(parseDisplayState("java.lang.SecurityException: Shell does not have permission", density))
    }

    @Test fun anEmptyReadIsUnknown() {
        assertNull(parseDisplayState("", density))
        assertNull(parseDisplayState(size, ""))
        assertNull(parseDisplayState("", ""))
    }

    @Test fun aMalformedReadIsUnknown() {
        assertNull(parseDisplayState("Physical size: 1080\n", density))
        assertNull(parseDisplayState("Physical size: 0x0\n", density))
        assertNull(parseDisplayState(size, "Physical density: unknown\n"))
        assertNull(parseDisplayState(size, "Physical density: 0\n"))
        // An override line that does not parse is not the same as no override.
        assertNull(parseDisplayState(size + "Override size: ?\n", density))
        assertNull(parseDisplayState(size, density + "Override density: \n"))
        // Only an override, with the physical line missing, is not a complete read.
        assertNull(parseDisplayState("Override size: 1080x2340\n", density))
    }
}
