package com.example.data

import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class ConversationIdHelperTest {

    @Test
    fun sortedParticipants_isDeterministicRegardlessOfOrder() {
        val ab = ConversationIdHelper.sortedParticipants("uid_beta", "uid_alpha")
        val ba = ConversationIdHelper.sortedParticipants("uid_alpha", "uid_beta")
        assertEquals(listOf("uid_alpha", "uid_beta"), ab)
        assertEquals(ab, ba)
    }

    @Test
    fun deterministicId_matchesRegardlessOfCallerOrder() {
        val id1 = ConversationIdHelper.deterministicId("user_b", "user_a")
        val id2 = ConversationIdHelper.deterministicId("user_a", "user_b")
        assertEquals("user_a_user_b", id1)
        assertEquals(id1, id2)
    }

    @Test
    fun sortedParticipants_rejectsSameUserOrBlank() {
        assertThrows(IllegalArgumentException::class.java) {
            ConversationIdHelper.sortedParticipants("uid_1", "uid_1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConversationIdHelper.sortedParticipants("", "uid_2")
        }
    }

    @Test
    fun messageIdHelper_newerTimestampsSortLexicographicallyFirst() {
        val olderId = MessageIdHelper.generateChronologicalDescendingId(
            nowMillis = 1_700_000_000_000L,
            randomSuffix = "aaaa1111",
        )
        val newerId = MessageIdHelper.generateChronologicalDescendingId(
            nowMillis = 1_700_000_005_000L,
            randomSuffix = "bbbb2222",
        )
        assertTrue("Newer ID should sort before older ID for newest-first Firestore limit()", newerId < olderId)
        assertTrue(olderId.matches(Regex("^[a-zA-Z0-9_\\-]+$")))
        assertTrue(newerId.matches(Regex("^[a-zA-Z0-9_\\-]+$")))
    }

    @Test
    fun userDirectoryEntry_isCurrentlyOnlineRequiresFreshTimestamp() {
        val now = 1_700_000_000_000L
        val freshEntry = UserDirectoryEntry(
            uid = "u1",
            isOnline = true,
            lastSeen = Timestamp(Date(now - 30_000L)),
        )
        val staleEntry = UserDirectoryEntry(
            uid = "u2",
            isOnline = true,
            lastSeen = Timestamp(Date(now - 300_000L)),
        )
        val offlineEntry = UserDirectoryEntry(
            uid = "u3",
            isOnline = false,
            lastSeen = Timestamp(Date(now - 5_000L)),
        )
        assertTrue(freshEntry.isCurrentlyOnline(now))
        assertFalse(staleEntry.isCurrentlyOnline(now))
        assertFalse(offlineEntry.isCurrentlyOnline(now))
    }
}
