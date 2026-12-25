package io.github.silverpalace.auto.core.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TargetGuardAndPrivacyTest {
    @Test
    fun normalTargetUsesTwoReadsOnly() {
        var calls = 0
        val got = TargetGuard.confirmedTarget(1100, { calls++; 1100 }, previous = 300, full = "1100")
        assertEquals(1100, got)
        assertEquals(1, calls)
    }

    @Test
    fun lowHighAndNullRecoverWithMajority() {
        for (wrong in listOf(110, 71100, null)) {
            val seq = ArrayDeque(listOf(wrong, 1100, wrong, 1100))
            var calls = 0
            val got = TargetGuard.confirmedTarget(wrong, { calls++; seq.removeFirst() }, previous = 300)
            assertEquals(1100, got)
            assertEquals(4, calls)
        }
    }

    @Test
    fun persistentSpikeRejectedWithoutFullMatch() {
        assertNull(TargetGuard.confirmedTarget(71100, { 71100 }, previous = 300, full = "1100"))
    }

    @Test
    fun noMajorityReturnsNull() {
        val seq = ArrayDeque(listOf(1500, 1500, 1100, null))
        assertNull(TargetGuard.confirmedTarget(1100, { seq.removeFirst() }, previous = 300))
    }

    @Test
    fun realDeclineIsAllowedWhenConfirmed() {
        var calls = 0
        val got = TargetGuard.confirmedTarget(900, { calls++; 900 }, previous = 1100)
        assertEquals(900, got)
        assertEquals(4, calls)
    }

    @Test
    fun privacyScrubberMasksUidVariantsAndLongNumbers() {
        for (prefix in listOf("UID", "引D", "U丨D", "JID", "")) {
            assertFalse(PrivacyScrubber.scrub("$prefix 123456789").contains("123456789"))
        }
        assertEquals("14/14 37500", PrivacyScrubber.scrub("14/14 37500"))
    }
}
