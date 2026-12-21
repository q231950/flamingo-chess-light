package dev.neoneon.flamingo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Where the Feedback screen sends mail, and that it describes the app. */
class FeedbackTest {

    @Test
    fun writesToTheFlamingoAddress() {
        assertEquals("flamingo@neoneon.dev", Feedback.ADDRESS)
    }

    @Test
    fun mailtoLinkTargetsTheAddressWithAnEscapedSubject() {
        assertEquals(
            "mailto:flamingo@neoneon.dev?subject=Flamingo%20Chess%20feedback",
            Feedback.mailtoUri,
        )
        assertFalse(Feedback.mailtoUri.contains(' '))
    }

    @Test
    fun invitesFeedbackSuggestionsAndQuestions() {
        assertTrue("Feedback" in Feedback.INVITATION)
        assertTrue("suggestions" in Feedback.INVITATION)
        assertTrue("questions" in Feedback.INVITATION)
    }

    @Test
    fun describesFlamingoChessInTheTermsTheAppUses() {
        assertTrue("Flamingo Chess" in Feedback.DESCRIPTION)
        assertTrue("remotely" in Feedback.DESCRIPTION)
        assertFalse("online" in Feedback.DESCRIPTION.lowercase())
    }
}
