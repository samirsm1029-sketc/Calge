package com.example.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHashHelperTest {

    @Test
    fun validatePinFormat_enforcesNumericLengthBounds() {
        assertNull(PinHashHelper.validatePinFormat("1234"))
        assertNull(PinHashHelper.validatePinFormat("00998877"))

        assertNotNull(PinHashHelper.validatePinFormat(""))
        assertNotNull(PinHashHelper.validatePinFormat("123"))
        assertNotNull(PinHashHelper.validatePinFormat("123456789"))
        assertNotNull(PinHashHelper.validatePinFormat("12ab"))
        assertNotNull(PinHashHelper.validatePinFormat("12 34"))
    }

    @Test
    fun hashAndVerifyPin_usesSaltedKeyDerivationAndVerifiesCorrectly() {
        val recordA = PinHashHelper.hashPin("2468", iterations = 10_000)
        val recordB = PinHashHelper.hashPin("2468", iterations = 10_000)

        assertNotEquals(recordA.saltBase64, recordB.saltBase64)
        assertNotEquals(recordA.hashBase64, recordB.hashBase64)
        assertFalse(recordA.hashBase64.contains("2468"))

        assertTrue(PinHashHelper.verifyPin("2468", recordA))
        assertTrue(PinHashHelper.verifyPin("2468", recordB))
        assertFalse(PinHashHelper.verifyPin("2469", recordA))
        assertFalse(PinHashHelper.verifyPin("12", recordA))
        assertFalse(PinHashHelper.verifyPin("abcd", recordA))
    }

    @Test
    fun verifyPin_rejectsTamperedOrWeakHashRecords() {
        val valid = PinHashHelper.hashPin("1357", iterations = 10_000)
        assertFalse(PinHashHelper.verifyPin("1357", valid.copy(iterations = 500)))
        assertFalse(PinHashHelper.verifyPin("1357", valid.copy(saltBase64 = "not-valid-b64!!")))
        assertFalse(PinHashHelper.verifyPin("1357", valid.copy(hashBase64 = "")))
    }

    @Test
    fun isInactivityExpired_respectsDisabledImmediateAndTimedOptions() {
        val now = 1_000_000L

        assertFalse(
            PinHashHelper.isInactivityExpired(
                appLockEnabled = false,
                timeoutSeconds = 0L,
                lastActiveEpochMs = now - 60_000L,
                nowEpochMs = now,
            ),
        )

        // Immediate mode allows a tiny 1.5s grace inside active session transitions
        assertFalse(
            PinHashHelper.isInactivityExpired(
                appLockEnabled = true,
                timeoutSeconds = AppLockTimeoutOption.IMMEDIATE.seconds,
                lastActiveEpochMs = now - 500L,
                nowEpochMs = now,
            ),
        )
        assertTrue(
            PinHashHelper.isInactivityExpired(
                appLockEnabled = true,
                timeoutSeconds = AppLockTimeoutOption.IMMEDIATE.seconds,
                lastActiveEpochMs = now - 2_000L,
                nowEpochMs = now,
            ),
        )

        // 1-minute timeout boundary
        assertFalse(
            PinHashHelper.isInactivityExpired(
                appLockEnabled = true,
                timeoutSeconds = AppLockTimeoutOption.ONE_MINUTE.seconds,
                lastActiveEpochMs = now - 59_000L,
                nowEpochMs = now,
            ),
        )
        assertTrue(
            PinHashHelper.isInactivityExpired(
                appLockEnabled = true,
                timeoutSeconds = AppLockTimeoutOption.ONE_MINUTE.seconds,
                lastActiveEpochMs = now - 60_000L,
                nowEpochMs = now,
            ),
        )
    }

    @Test
    fun timeoutOptions_roundTripSecondsCorrectly() {
        assertEquals(AppLockTimeoutOption.IMMEDIATE, AppLockTimeoutOption.fromSeconds(0L))
        assertEquals(AppLockTimeoutOption.FIVE_MINUTES, AppLockTimeoutOption.fromSeconds(300L))
        assertEquals(AppLockTimeoutOption.ONE_MINUTE, AppLockTimeoutOption.fromSeconds(999L))
    }
}
