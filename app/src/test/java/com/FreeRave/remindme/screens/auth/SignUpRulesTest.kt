package com.FreeRave.remindme.screens.auth

import org.junit.Assert.*
import org.junit.Test

class SignUpRulesTest {
    private val valid = SignUpUiState(
        name = " Kareem ",
        email = " user@example.com ",
        password = "Password1!",
        confirmation = "Password1!"
    )

    @Test fun acceptsValidDetails() {
        assertTrue(validateSignUp(valid).valid)
    }

    @Test fun rejectsBlankName() {
        assertTrue(validateSignUp(valid.copy(name = "   ")).nameInvalid)
    }

    @Test fun rejectsMalformedEmail() {
        assertTrue(validateSignUp(valid.copy(email = "user@")).emailInvalid)
    }

    @Test fun rejectsPasswordsMissingFirebasePolicyRequirements() {
        assertTrue(validateSignUp(valid.copy(password = "Short1!")).passwordInvalid)
        assertTrue(validateSignUp(valid.copy(password = "password")).passwordInvalid)
        assertTrue(validateSignUp(valid.copy(password = "Password1")).passwordInvalid)
        assertTrue(validateSignUp(valid.copy(password = "password1!")).passwordInvalid)
        assertTrue(validateSignUp(valid.copy(password = "PASSWORD1!")).passwordInvalid)
        assertTrue(validateSignUp(valid.copy(password = "Password!!")).passwordInvalid)
        assertTrue(validateSignUp(valid.copy(password = "Password1 ")).passwordInvalid)
    }

    @Test fun requiresMatchingConfirmation() {
        assertTrue(validateSignUp(valid.copy(confirmation = "")).confirmationInvalid)
        assertTrue(validateSignUp(valid.copy(confirmation = "password1!")).confirmationInvalid)
    }

    @Test fun doesNotTrimPasswords() {
        assertFalse(validateSignUp(valid.copy(password = " Password1! ", confirmation = " Password1! ")).confirmationInvalid)
        assertTrue(validateSignUp(valid.copy(password = " Password1! ")).confirmationInvalid)
    }
}
