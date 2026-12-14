package com.FreeRave.remindme.screens.settings

import com.FreeRave.remindme.security.mfa.normalizeMfaCode as normalizeVerificationCode
import org.junit.Assert.*
import org.junit.Test

class SecurityFormRulesTest {
    @Test fun `current password is required`() {
        val result = validatePasswordChange("", "New-Pass1!", "New-Pass1!")
        assertTrue(result.currentMissing)
        assertFalse(result.valid)
    }

    @Test fun `a seven character password fails the existing minimum`() {
        val result = validatePasswordChange("Current1!", "New-P1!", "New-P1!")
        assertTrue(result.newTooShort)
        assertFalse(result.valid)
    }

    @Test fun `passwords missing any required character type are rejected`() {
        listOf("newpass1", "Newpass1", "newpass1!", "NEWPASS1!", "Newpass!!", "Newpass1 ").forEach { weak ->
            val result = validatePasswordChange("Current1!", weak, weak)
            assertTrue("Expected $weak to fail policy", result.newTooShort)
            assertFalse(result.valid)
        }
    }

    @Test fun `eight characters meeting all requirements pass when confirmation matches`() {
        assertTrue(validatePasswordChange("Current1!", "New-Pas1", "New-Pas1").valid)
    }

    @Test fun `confirmation must match exactly including spaces`() {
        val result = validatePasswordChange("Current1!", "New-Pas1 ", "New-Pas1")
        assertTrue(result.confirmationMismatch)
        assertFalse(result.valid)
    }

    @Test fun `reusing the current password does not submit a change`() {
        val result = validatePasswordChange("Current1!", "Current1!", "Current1!")
        assertTrue(result.unchanged)
        assertFalse(result.valid)
    }

    @Test fun `whitespace alone is not an acceptable new password`() {
        assertFalse(validatePasswordChange("Current1!", "        ", "        ").valid)
    }

    @Test fun `passwords with intentional surrounding spaces are preserved`() {
        val result = validatePasswordChange("Old-Pas1", " Old-Pas1 ", " Old-Pas1 ")
        assertFalse(result.unchanged)
        assertTrue(result.valid)
    }

    @Test fun `pasted verification codes accept common separators`() {
        assertEquals("123456", normalizeVerificationCode("12 3-456"))
    }

    @Test fun `verification input normalizes Unicode digits and accepts at most six`() {
        assertEquals("123456", normalizeVerificationCode("123456789"))
        assertEquals("123456", normalizeVerificationCode("abc١٢٣４５６"))
        assertEquals("", normalizeVerificationCode(""))
    }
}
