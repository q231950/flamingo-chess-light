package dev.neoneon.flamingo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Feedback screen shows the email address and the tip pointer as plain text and describes the app. */
class FeedbackTest {

    @Test
    fun showsTheFlamingoAddress() {
        assertEquals("flamingo@neoneon.dev", Feedback.ADDRESS)
    }

    @Test
    fun invitationShowsTheAddressAsPlainText() {
        assertTrue(Feedback.ADDRESS in Feedback.INVITATION)
        assertFalse("mailto" in Feedback.INVITATION.lowercase())
    }

    @Test
    fun invitesFeedbackSuggestionsAndQuestions() {
        assertTrue("Feedback" in Feedback.INVITATION)
        assertTrue("suggestions" in Feedback.INVITATION)
        assertTrue("questions" in Feedback.INVITATION)
    }

    @Test
    fun thanksThePersonForReachingOut() {
        assertEquals("Thanks for reaching out.", Feedback.THANKS)
    }

    @Test
    fun describesFlamingoChessInTheTermsTheAppUses() {
        assertTrue("Flamingo Chess" in Feedback.DESCRIPTION)
        assertTrue("remotely" in Feedback.DESCRIPTION)
        assertFalse("online" in Feedback.DESCRIPTION.lowercase())
    }

    @Test
    fun encouragesATipWhenTheToolSparksJoyOrSolvesAProblem() {
        assertTrue("tip" in Feedback.TIP)
        assertTrue("sparks joy" in Feedback.TIP)
        assertTrue("solves a problem" in Feedback.TIP)
        assertTrue("server costs" in Feedback.TIP)
    }

    @Test
    fun tipPointsToKoFiOnTheToolsLibraryPage() {
        assertTrue("Ko-fi" in Feedback.TIP)
        assertTrue("flamingochess" in Feedback.TIP)
        assertTrue("Light Phone tools library" in Feedback.TIP)
    }

    @Test
    fun tipIsPlainTextWithoutALink() {
        val tip = Feedback.TIP.lowercase()
        assertFalse("http" in tip)
        assertFalse("://" in tip)
        assertFalse("mailto" in tip)
        assertFalse("ko-fi.com" in tip)
    }
}
