package dev.neoneon.flamingo

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The push body neoneon sends a Light Phone, and when it becomes a notification. */
class FlamingoPushTest {

    private val gameId = "2A787C32-1B4E-4F0A-9C3D-5E6F7A8B9C0D"

    private fun bytes(json: String) = json.toByteArray(Charsets.UTF_8)

    private fun push(gameID: String = gameId, kind: String = "move") =
        FlamingoPush(gameID = gameID, n = 3, kind = kind, title = "blueberry764", body = "played Nf3")

    @AfterTest
    fun closeTheGame() {
        OpenGame.hidden(gameId)
        OpenGame.hidden(gameId.lowercase())
        OpenGame.hidden("other")
    }

    // MARK: Decoding

    @Test
    fun decodesTheServersBody() {
        // Byte for byte the example in neoneon/docs/flamingo-api.md ("The push, Light Phone"):
        // the server's encoder sorts the keys.
        val body = """{"body":"played Nf3","gameID":"$gameId","kind":"move","n":3,"title":"blueberry764"}"""

        val decoded = decodeFlamingoPush(bytes(body))

        assertEquals(push(), decoded)
    }

    @Test
    fun decodesEveryKind() {
        listOf("move", "offerDraw", "acceptDraw", "declineDraw", "resign").forEach { kind ->
            val body = """{"gameID":"$gameId","n":7,"kind":"$kind","title":"t","body":"b"}"""
            assertEquals(kind, decodeFlamingoPush(bytes(body))?.kind)
        }
    }

    @Test
    fun ignoresKeysItDoesNotKnow() {
        val body = """{"gameID":"$gameId","n":3,"kind":"move","title":"blueberry764","body":"played Nf3",""" +
            """"aps":{"alert":"x"},"future":1}"""

        assertEquals(push(), decodeFlamingoPush(bytes(body)))
    }

    @Test
    fun keepsNonAsciiCopy() {
        val body = """{"gameID":"$gameId","n":4,"kind":"move","title":"Jürgen","body":"played Qb6, stalemate — the game is drawn"}"""

        val decoded = decodeFlamingoPush(bytes(body))

        assertEquals("Jürgen", decoded?.title)
        assertEquals("played Qb6, stalemate — the game is drawn", decoded?.body)
    }

    @Test
    fun dropsWhatIsNotAFlamingoEvent() {
        listOf(
            "",
            "not json",
            "[]",
            "{}",
            // A field missing, or of the wrong type.
            """{"gameID":"$gameId","n":3,"kind":"move","title":"t"}""",
            """{"gameID":"$gameId","n":"three","kind":"move","title":"t","body":"b"}""",
            """{"gameID":null,"n":3,"kind":"move","title":"t","body":"b"}""",
            // No game to route to.
            """{"gameID":" ","n":3,"kind":"move","title":"t","body":"b"}""",
        ).forEach { body ->
            assertNull(decodeFlamingoPush(bytes(body)), "should drop: $body")
        }
    }

    @Test
    fun dropsBytesThatAreNotText() {
        assertNull(decodeFlamingoPush(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte())))
    }

    @Test
    fun fallsBackWhenOneHalfOfTheCopyIsBlank() {
        val noTitle = FlamingoPush(gameID = gameId, n = 1, kind = "move", title = " ", body = "played Nf3")
        val noBody = FlamingoPush(gameID = gameId, n = 1, kind = "move", title = "blueberry764", body = "")

        assertEquals("Your opponent", noTitle.notificationTitle)
        assertEquals("played Nf3", noTitle.notificationText)
        assertEquals("blueberry764", noBody.notificationTitle)
        assertEquals("made a move", noBody.notificationText)
        assertEquals("blueberry764", push().notificationTitle)
        assertEquals("played Nf3", push().notificationText)
        assertTrue(shouldPost(noTitle, openGameId = null, notificationsEnabled = true))
        assertTrue(shouldPost(noBody, openGameId = null, notificationsEnabled = true))
    }

    @Test
    fun neverPostsAPushWithNothingToShow() {
        // Both blank: stand-in copy would read "Your opponent made a move" for something that
        // was never a move.
        listOf("move", "offerDraw", "acceptDraw", "declineDraw", "resign").forEach { kind ->
            val blank = FlamingoPush(gameID = gameId, n = 1, kind = kind, title = "", body = " ")
            assertFalse(blank.hasCopy)
            assertFalse(shouldPost(blank, openGameId = null, notificationsEnabled = true), kind)
        }
    }

    // MARK: Only kinds this build knows

    @Test
    fun knowsTheFiveSocketIntents() {
        listOf("move", "offerDraw", "acceptDraw", "declineDraw", "resign").forEach { kind ->
            assertTrue(push(kind = kind).isKnownKind, kind)
        }
    }

    @Test
    fun decodesAKindItDoesNotKnowButNeverPostsIt() {
        // The server's silent withdrawal: `n` 0, empty title and body. Before this build ignored
        // unknown kinds it showed "Your opponent made a move".
        val withdrawn = """{"body":"","gameID":"$gameId","kind":"rematchWithdrawn","n":0,"title":""}"""
        // A later kind with copy and extra keys: still not this build's to show.
        val offer = """{"body":"wants a rematch — you'd play white","color":"white",""" +
            """"expiresAt":"2026-12-30T14:30:00Z","gameID":"$gameId","kind":"rematchOffer","n":0,""" +
            """"offeredByPlayerID":"AB98F326-AA39-4F83-8E15-EA8ECABBFC05","title":"blueberry764"}"""

        listOf(withdrawn, offer).forEach { body ->
            val decoded = decodeFlamingoPush(bytes(body))
            assertNotNull(decoded, body)
            assertFalse(decoded.isKnownKind, body)
            assertFalse(shouldPost(decoded, openGameId = null, notificationsEnabled = true), body)
        }
    }

    @Test
    fun kindsAreMatchedExactly() {
        listOf("Move", "MOVE", " move", "", "error").forEach { kind ->
            assertFalse(shouldPost(push(kind = kind), openGameId = null, notificationsEnabled = true), kind)
        }
    }

    // MARK: Skip if the game is open

    @Test
    fun notifiesWhenNoGameIsOpen() {
        assertTrue(shouldNotify(push(), openGameId = null))
    }

    @Test
    fun notifiesForAGameOtherThanTheOpenOne() {
        assertTrue(shouldNotify(push(), openGameId = "AB98F326-AA39-4F83-8E15-EA8ECABBFC05"))
    }

    @Test
    fun skipsTheGameOnScreen() {
        assertFalse(shouldNotify(push(), openGameId = gameId))
    }

    @Test
    fun skipsTheGameOnScreenWhateverTheCase() {
        // The server pushes the id upper-case; a game created here may be held lower-case.
        assertFalse(shouldNotify(push(), openGameId = gameId.lowercase()))
    }

    @Test
    fun skipsEveryKindForTheGameOnScreen() {
        listOf("move", "offerDraw", "acceptDraw", "declineDraw", "resign").forEach { kind ->
            assertFalse(shouldNotify(push(kind = kind), openGameId = gameId))
        }
    }

    // MARK: Only while notifications are on

    @Test
    fun postsWhenOnAndTheGameIsNotOpen() {
        assertTrue(shouldPost(push(), openGameId = null, notificationsEnabled = true))
    }

    @Test
    fun dropsEveryPushWhileNotificationsAreOff() {
        // One already on its way when the player turned them off, or one sent because the
        // unregister failed and waits for the next launch.
        listOf("move", "offerDraw", "acceptDraw", "declineDraw", "resign").forEach { kind ->
            assertFalse(shouldPost(push(kind = kind), openGameId = null, notificationsEnabled = false))
        }
    }

    @Test
    fun stillSkipsTheGameOnScreenWhileOn() {
        assertFalse(shouldPost(push(), openGameId = gameId, notificationsEnabled = true))
    }

    @Test
    fun theOpenGameFollowsTheScreen() {
        OpenGame.shown(gameId)
        assertFalse(shouldNotify(push(), OpenGame.id.value))

        OpenGame.hidden(gameId)
        assertTrue(shouldNotify(push(), OpenGame.id.value))
    }

    @Test
    fun aLateHideDoesNotCloseANewerGame() {
        // Leaving one game for another: the new screen shows before the old one's hide lands.
        OpenGame.shown("other")
        OpenGame.shown(gameId)
        OpenGame.hidden("other")

        assertEquals(gameId, OpenGame.id.value)
        assertFalse(shouldNotify(push(), OpenGame.id.value))
    }
}
