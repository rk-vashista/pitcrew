package dev.pitcrew.tools.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallNotificationActionsTest {
    @Test
    fun theUsualEnglishButtonsAreFound() {
        val titles = listOf("Decline", "Answer")
        assertEquals(1, CallNotificationActions.answerIndex(titles))
        assertEquals(0, CallNotificationActions.declineIndex(titles))
    }

    @Test
    fun otherLanguagesAreFound() {
        listOf("Antworten", "Annehmen", "Répondre", "Responder", "Atender", "Rispondi", "Ответить", "उत्तर दें", "応答").forEach {
            assertTrue("$it should answer", CallNotificationActions.isAnswer(it))
            assertFalse("$it should not decline", CallNotificationActions.isDecline(it))
        }
        listOf("Ablehnen", "Rejeter", "Rechazar", "Rifiuta", "Отклонить", "अस्वीकार", "拒否").forEach {
            assertTrue("$it should decline", CallNotificationActions.isDecline(it))
            assertFalse("$it should not answer", CallNotificationActions.isAnswer(it))
        }
    }

    @Test
    fun aTitleThatNegatesTheAnswerIsNotTheAnswerButton() {
        assertFalse(CallNotificationActions.isAnswer("Don't answer"))
        assertFalse(CallNotificationActions.isAnswer("Decline"))
    }

    @Test
    fun theButtonOfACallInProgressIsFoundByItsHangUpWords() {
        listOf("Hang up", "End call", "End", "Auflegen", "Colgar").forEach {
            assertEquals(it, 1, CallNotificationActions.declineIndex(listOf("Speaker", it, "Mute")))
        }
        assertNull(CallNotificationActions.declineIndex(listOf("Speaker", "Mute", "Keypad", "Add call")))
    }

    @Test
    fun otherButtonsAreNeitherAnswerNorDecline() {
        listOf("Message", "Mute", "Speaker", "Reply", "Hang").forEach {
            assertFalse(it, CallNotificationActions.isAnswer(it))
        }
        assertNull(CallNotificationActions.answerIndex(listOf("Message", "Mute")))
        assertNull(CallNotificationActions.declineIndex(emptyList()))
        assertNull(CallNotificationActions.answerIndex(listOf(null, "")))
    }

    @Test
    fun onlyThePhoneAppIsTrusted() {
        val dialer = "com.google.android.dialer"
        assertTrue(CallNotificationActions.isTrustedSource(dialer, dialer))
        assertTrue(CallNotificationActions.isTrustedSource("com.android.server.telecom", null))
        assertTrue(CallNotificationActions.isTrustedSource("com.samsung.android.incallui", "com.samsung.android.dialer"))
        assertFalse(CallNotificationActions.isTrustedSource("com.example.fakecall", dialer))
        assertFalse(CallNotificationActions.isTrustedSource("com.whatsapp", dialer))
        assertFalse(CallNotificationActions.isTrustedSource(null, dialer))
        assertFalse(CallNotificationActions.isTrustedSource("", null))
    }
}
