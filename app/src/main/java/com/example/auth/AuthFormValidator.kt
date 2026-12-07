package com.example.auth

object AuthFormValidator {
    private val usernameRegex = Regex("^[a-z0-9_]{3,24}$")
    private val emailRegex = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun normalizeUsername(raw: String): String {
        return raw.trim().lowercase()
    }

    fun validateFullName(fullName: String): String? {
        val trimmed = fullName.trim()
        return when {
            trimmed.isEmpty() -> "Full name is required."
            trimmed.length < 2 -> "Full name must be at least 2 characters."
            trimmed.length > 80 -> "Full name must be 80 characters or fewer."
            else -> null
        }
    }

    fun validateUsername(rawUsername: String): String? {
        val normalized = normalizeUsername(rawUsername)
        return when {
            normalized.isEmpty() -> "Username is required."
            normalized.length < 3 -> "Username must be at least 3 characters."
            normalized.length > 24 -> "Username must be 24 characters or fewer."
            !usernameRegex.matches(normalized) ->
                "Use lowercase letters, numbers, or underscores only."
            else -> null
        }
    }

    fun validateEmail(rawEmail: String): String? {
        val trimmed = rawEmail.trim()
        return when {
            trimmed.isEmpty() -> "Email address is required."
            trimmed.length > 160 -> "Email address is too long."
            !emailRegex.matches(trimmed) -> "Enter a valid email address."
            else -> null
        }
    }

    fun validatePassword(password: String): String? {
        return when {
            password.length < 8 -> "Password must be at least 8 characters."
            password.none { it.isLetter() } || password.none { it.isDigit() } ->
                "Password must include at least one letter and one number."
            else -> null
        }
    }

    fun validateConfirmPassword(password: String, confirmPassword: String): String? {
        return when {
            confirmPassword.isEmpty() -> "Please confirm your password."
            password != confirmPassword -> "Passwords do not match."
            else -> null
        }
    }
}
