package com.example.data

import com.example.navigation.AccessRouteGuard
import com.example.navigation.AppSurface
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class SecurityValidatorTest {

    @Test
    fun sanitizeMessageText_stripsControlCharsAndEnforcesMaxLength() {
        val raw = "  Hello\u0000\u0007\nWorld\t!\u007F  "
        val cleaned = SecurityValidator.sanitizeMessageText(raw)
        assertEquals("Hello\nWorld\t!", cleaned)

        val oversized = "a".repeat(4500)
        assertEquals(SecurityValidator.MAX_MESSAGE_LENGTH, SecurityValidator.sanitizeMessageText(oversized).length)
    }

    @Test
    fun isValidPhotoUrl_enforcesSafeSchemesAndApprovedPresets() {
        assertTrue(SecurityValidator.isValidPhotoUrl("preset:cobalt"))
        assertTrue(SecurityValidator.isValidPhotoUrl("https://cdn.example.com/avatar.jpg"))

        assertFalse(SecurityValidator.isValidPhotoUrl("http://cdn.example.com/avatar.jpg"))
        assertFalse(SecurityValidator.isValidPhotoUrl("javascript:alert(1)"))
        assertFalse(SecurityValidator.isValidPhotoUrl("file:///etc/passwd"))
        assertFalse(SecurityValidator.isValidPhotoUrl("preset:unknown"))
        assertFalse(SecurityValidator.isValidPhotoUrl("https://user:pass@example.com/a.jpg"))
    }

    @Test
    fun isValidFirebaseStorageDownloadUrl_acceptsOnlyFirebaseStorageHosts() {
        assertTrue(
            SecurityValidator.isValidFirebaseStorageDownloadUrl(
                "https://firebasestorage.googleapis.com/v0/b/app/o/photo.jpg?alt=media&token=abc",
            ),
        )
        assertTrue(
            SecurityValidator.isValidFirebaseStorageDownloadUrl(
                "https://storage.googleapis.com/app/conversations/a_b/images/photo.jpg",
            ),
        )

        assertFalse(
            SecurityValidator.isValidFirebaseStorageDownloadUrl("https://evil.example.com/payload.png"),
        )
        assertFalse(
            SecurityValidator.isValidFirebaseStorageDownloadUrl("http://firebasestorage.googleapis.com/v0/b/app/o/p.jpg"),
        )
    }

    @Test
    fun isValidConversationIdForUser_rejectsForeignAndMalformedIds() {
        assertTrue(SecurityValidator.isValidConversationIdForUser("alice_bob", "alice"))
        assertTrue(SecurityValidator.isValidConversationIdForUser("alice_bob", "bob"))

        assertFalse(SecurityValidator.isValidConversationIdForUser("alice_bob", "eve"))
        assertFalse(SecurityValidator.isValidConversationIdForUser("../alice_bob", "alice"))
        assertFalse(SecurityValidator.isValidConversationIdForUser("", "alice"))
    }

    @Test
    fun toSafeUiErrorMessage_redactsInternalPathsAndExceptions() {
        val permErr = SecurityValidator.toSafeUiErrorMessage(
            IllegalStateException("PERMISSION_DENIED on users/uid123/secrets"),
            "Fallback error",
        )
        assertEquals("You do not have permission to perform this action.", permErr)

        val internalErr = SecurityValidator.toSafeUiErrorMessage(
            IllegalStateException("Unexpected NullPointerException in conversations/a_b/messages"),
            "Safe fallback message.",
        )
        assertEquals("Safe fallback message.", internalErr)

        val packageErr = SecurityValidator.toSafeUiErrorMessage(
            IllegalStateException("com.google.android.exoplayer2 internal decode error"),
            "Video playback failed.",
        )
        assertEquals("Video playback failed.", packageErr)
    }

    @Test
    fun messageSendRateLimiter_enforcesSlidingWindowLimit() {
        val limiter = MessageSendRateLimiter(maxSendsPerWindow = 3, windowMillis = 10_000L)
        assertTrue(limiter.tryAcquire(1_000L))
        assertTrue(limiter.tryAcquire(2_000L))
        assertTrue(limiter.tryAcquire(3_000L))
        assertFalse(limiter.tryAcquire(4_000L))

        // After 10s window elapses past 1_000L, oldest slot frees up at 11_001L
        assertTrue(limiter.tryAcquire(11_001L))
    }

    @Test
    fun accessRouteGuard_blocksDirectMessengerOrConversationWithoutSecretAndAuth() {
        assertEquals(
            AppSurface.CALCULATOR,
            AccessRouteGuard.resolveSurface(
                requestedSurface = AppSurface.MESSENGER,
                unlockedBySecretExpression = false,
            ),
        )
        assertEquals(
            AppSurface.MESSENGER,
            AccessRouteGuard.resolveSurface(
                requestedSurface = AppSurface.MESSENGER,
                unlockedBySecretExpression = true,
            ),
        )

        assertFalse(
            AccessRouteGuard.canEnterAuthenticatedMessenger(
                unlockedBySecretExpression = false,
                authenticatedUid = "alice",
                sessionRevoked = false,
            ),
        )
        assertFalse(
            AccessRouteGuard.canEnterAuthenticatedMessenger(
                unlockedBySecretExpression = true,
                authenticatedUid = null,
                sessionRevoked = false,
            ),
        )
        assertFalse(
            AccessRouteGuard.canEnterAuthenticatedMessenger(
                unlockedBySecretExpression = true,
                authenticatedUid = "alice",
                sessionRevoked = true,
            ),
        )
        assertTrue(
            AccessRouteGuard.canEnterAuthenticatedMessenger(
                unlockedBySecretExpression = true,
                authenticatedUid = "alice",
                sessionRevoked = false,
            ),
        )

        assertFalse(
            AccessRouteGuard.canOpenConversationThread(
                unlockedBySecretExpression = true,
                authenticatedUid = "eve",
                conversationId = "alice_bob",
            ),
        )
        assertTrue(
            AccessRouteGuard.canOpenConversationThread(
                unlockedBySecretExpression = true,
                authenticatedUid = "alice",
                conversationId = "alice_bob",
            ),
        )
    }

    @Test
    fun userDirectoryEntry_privacyVisibilityControlsPresenceLastSeenAndPhoto() {
        val now = 1_700_000_000_000L
        val hiddenAll = UserDirectoryEntry(
            uid = "u1",
            profilePhotoURL = "https://cdn.example.com/u1.jpg",
            isOnline = true,
            lastSeenVisibility = PrivacyVisibility.NOBODY.wireValue,
            onlineStatusVisibility = PrivacyVisibility.NOBODY.wireValue,
            profilePhotoVisibility = PrivacyVisibility.NOBODY.wireValue,
            lastSeen = Timestamp(Date(now - 5_000L)),
            updatedAt = Timestamp(Date(now - 5_000L)),
        )
        assertNull(hiddenAll.visiblePhotoUrl)
        assertNull(hiddenAll.visibleLastSeenDate())
        assertFalse(hiddenAll.isCurrentlyOnline(now))

        val visibleWithinTtl = UserDirectoryEntry(
            uid = "u2",
            profilePhotoURL = "preset:emerald",
            isOnline = true,
            lastSeenVisibility = PrivacyVisibility.EVERYONE.wireValue,
            onlineStatusVisibility = PrivacyVisibility.EVERYONE.wireValue,
            profilePhotoVisibility = PrivacyVisibility.EVERYONE.wireValue,
            lastSeen = Timestamp(Date(now - 40_000L)),
            updatedAt = Timestamp(Date(now - 40_000L)),
        )
        assertEquals("preset:emerald", visibleWithinTtl.visiblePhotoUrl)
        assertEquals(now - 40_000L, visibleWithinTtl.visibleLastSeenDate()?.time)
        assertTrue(visibleWithinTtl.isCurrentlyOnline(now))

        // Heartbeat expired after 95 seconds -> offline even if isOnline flag remained true after crash
        assertFalse(visibleWithinTtl.isCurrentlyOnline(now + 60_000L))
    }
}
