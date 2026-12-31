package dev.neoneon.flamingo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** How an inbound socket frame is sorted: apply it, re-sync, or ignore it and stay connected. */
class LiveFrameTest {

    private val player = "AB98F326-AA39-4F83-8E15-EA8ECABBFC05"
    private val startFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test
    fun appliesAMove() {
        val frame = classifyLiveFrame(
            """{"intent":"move","player":"$player","lan":"e2e4","fen":"$startFen","n":1,"version":"1.9.0"}""",
        )

        assertEquals(
            LiveFrame.Action(LiveAction(intent = "move", player = player, lan = "e2e4", fen = startFen, n = 1)),
            frame,
        )
    }

    @Test
    fun appliesEveryKnownIntent() {
        LiveAction.KNOWN_INTENTS.forEach { intent ->
            val frame = classifyLiveFrame("""{"intent":"$intent","player":"$player"}""")
            assertIs<LiveFrame.Action>(frame, intent)
            assertEquals(intent, frame.action.intent)
        }
    }

    @Test
    fun resyncsOnAnErrorFrame() {
        listOf("divergence", "fen_mismatch", "server_error", "something_new").forEach { code ->
            assertEquals(LiveFrame.Resync, classifyLiveFrame("""{"intent":"error","code":"$code"}"""), code)
        }
    }

    @Test
    fun resyncsOnWhatCannotBeRead() {
        listOf(
            "",
            "not json",
            "[]",
            "\"move\"",
            "{}",
            // No intent to go by.
            """{"player":"$player"}""",
            """{"intent":null,"player":"$player"}""",
            """{"intent":3,"player":"$player"}""",
            """{"intent":{"name":"move"},"player":"$player"}""",
            // A known intent that doesn't decode: something went wrong, catch up over HTTP.
            """{"intent":"move","lan":"e2e4"}""",
            """{"intent":"move","player":"$player","n":"three"}""",
        ).forEach { text ->
            assertEquals(LiveFrame.Resync, classifyLiveFrame(text), "should re-sync: $text")
        }
    }

    @Test
    fun appliesTheFourRematchFrames() {
        val rematch = """{"createdAt":"2026-12-30T14:13:20Z","expiresAt":"2026-12-31T14:13:20Z",""" +
            """"gameID":null,"offeredByPlayerID":"$player","respondedAt":null,"status":"offered"}"""
        listOf("rematchOffer", "rematchAccept", "rematchWithdrawn", "rematchExpired").forEach { intent ->
            val frame = classifyLiveFrame("""{"intent":"$intent","player":"$player","rematch":$rematch}""")
            assertIs<LiveFrame.Action>(frame, intent)
            assertEquals(intent, frame.action.intent)
            assertEquals("offered", frame.action.rematch?.status)
            assertEquals(null, frame.action.lan)
        }
    }

    @Test
    fun decodesTheContractsAcceptExample() {
        // neoneon/docs/flamingo-api.md, "Rematch frames".
        val text = """{"intent":"rematchAccept","player":"BBBBBBBB-0000-0000-0000-000000000002",""" +
            """"rematch":{"createdAt":"2026-12-30T14:13:20Z","expiresAt":"2026-12-31T14:13:20Z",""" +
            """"gameID":"DDDDDDDD-0000-0000-0000-000000000004",""" +
            """"offeredByPlayerID":"AAAAAAAA-0000-0000-0000-000000000001",""" +
            """"respondedAt":"2026-12-30T14:20:05Z","status":"accepted"}}"""

        val frame = classifyLiveFrame(text)

        assertIs<LiveFrame.Action>(frame)
        assertEquals("DDDDDDDD-0000-0000-0000-000000000004", frame.action.rematch?.gameID)
        assertEquals("2026-12-30T14:20:05Z", frame.action.rematch?.respondedAt)
    }

    @Test
    fun ignoresAWellFormedFrameWithAnIntentItDoesNotKnow() {
        listOf("rematchSeen", "somethingNew").forEach { intent ->
            assertEquals(
                LiveFrame.Ignored(intent),
                classifyLiveFrame("""{"intent":"$intent","player":"$player","extra":{"a":1}}"""),
            )
        }
        // Without a player too: the intent alone makes it well-formed enough to ignore.
        assertEquals(LiveFrame.Ignored("somethingNew"), classifyLiveFrame("""{"intent":"somethingNew"}"""))
    }

    @Test
    fun intentsAreMatchedExactly() {
        assertEquals(LiveFrame.Ignored("Move"), classifyLiveFrame("""{"intent":"Move","player":"$player"}"""))
        assertEquals(LiveFrame.Ignored("Error"), classifyLiveFrame("""{"intent":"Error","code":"divergence"}"""))
    }
}
