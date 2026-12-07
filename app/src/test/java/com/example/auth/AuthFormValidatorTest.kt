package com.example.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AuthFormValidatorTest {

    @Test
    fun fullNameValidation_enforcesLengthBounds() {
        assertNotNull(AuthFormValidator.validateFullName(""))
        assertNotNull(AuthFormValidator.validateFullName("A"))
        assertNull(AuthFormValidator.validateFullName("Alice Mercer"))
    }

    @Test
    fun usernameValidation_normalizesAndEnforcesFormat() {
        assertEquals("alice_01", AuthFormValidator.normalizeUsername("  Alice_01 "))
        assertNull(AuthFormValidator.validateUsername("Alice_01"))
        assertNotNull(AuthFormValidator.validateUsername("ab"))
        assertNotNull(AuthFormValidator.validateUsername("alice-mercer"))
        assertNotNull(AuthFormValidator.validateUsername("alice mercer"))
    }

    @Test
    fun emailValidation_checksFormat() {
        assertNull(AuthFormValidator.validateEmail("user@example.com"))
        assertNotNull(AuthFormValidator.validateEmail("not-an-email"))
        assertNotNull(AuthFormValidator.validateEmail(""))
    }

    @Test
    fun passwordValidation_enforcesStrengthAndConfirmationMatch() {
        assertNull(AuthFormValidator.validatePassword("Secret123"))
        assertNotNull(AuthFormValidator.validatePassword("short1"))
        assertNotNull(AuthFormValidator.validatePassword("onlyletters"))
        assertNotNull(AuthFormValidator.validatePassword("12345678"))

        assertNull(AuthFormValidator.validateConfirmPassword("Secret123", "Secret123"))
        assertNotNull(AuthFormValidator.validateConfirmPassword("Secret123", "Secret124"))
    }
}
