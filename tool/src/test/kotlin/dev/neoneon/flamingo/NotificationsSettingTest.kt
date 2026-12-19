package dev.neoneon.flamingo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Settings → Notifications: off by default, the permission asked only when the player turns it
 * on, and on only while notifications can be shown. The DataStore adapter and LightOS's
 * permission screen are tried on a device; here the store and the permission are fakes.
 */
class NotificationsSettingTest {

    private class FakeStore(initial: Boolean = false) : NotificationsSettingStore {
        val value = MutableStateFlow(initial)
        val writes = mutableListOf<Boolean>()
        override val enabled: Flow<Boolean> = value
        override suspend fun setEnabled(enabled: Boolean) {
            writes += enabled
            value.value = enabled
        }
    }

    private val store = FakeStore()
    private var permitted = false
    private var cleared = 0
    private fun toggle(store: NotificationsSettingStore = this.store) = NotificationsToggle(
        store = store,
        canPostNotifications = { permitted },
        clearNotification = { cleared += 1 },
    )

    // MARK: Stored value

    @Test
    fun offWhenNothingIsStored() {
        assertFalse(parseNotificationsEnabled(null))
    }

    @Test
    fun readsWhatWasStored() {
        assertTrue(parseNotificationsEnabled(true))
        assertFalse(parseNotificationsEnabled(false))
    }

    // MARK: Turning it on

    @Test
    fun showingTheScreenNeverTurnsItOnOrAsks() = runBlocking<Unit> {
        val toggle = toggle()

        toggle.recheck()

        assertTrue(store.writes.isEmpty())
        assertFalse(store.enabled.first())
        assertFalse(toggle.refused.value)
    }

    @Test
    fun turnsOnWithoutAskingWhenAlreadyPermitted() = runBlocking<Unit> {
        permitted = true
        val toggle = toggle()

        val mustAsk = toggle.turnOn()

        assertFalse(mustAsk)
        assertTrue(store.enabled.first())
    }

    @Test
    fun asksAndStaysOffUntilTheAnswerIsRead() = runBlocking<Unit> {
        val toggle = toggle()

        val mustAsk = toggle.turnOn()

        assertTrue(mustAsk)
        assertFalse(store.enabled.first())
    }

    @Test
    fun turnsOnWhenThePermissionIsGranted() = runBlocking<Unit> {
        val toggle = toggle()
        toggle.turnOn()

        permitted = true // the player allowed it on LightOS's screen
        toggle.recheck()

        assertTrue(store.enabled.first())
        assertFalse(toggle.refused.value)
    }

    @Test
    fun staysOffWhenThePermissionIsRefused() = runBlocking<Unit> {
        val toggle = toggle()
        toggle.turnOn()

        toggle.recheck()

        assertFalse(store.enabled.first())
        assertTrue(store.writes.isEmpty())
        assertTrue(toggle.refused.value)
    }

    @Test
    fun theAnswerIsReadOnlyOnce() = runBlocking<Unit> {
        val toggle = toggle()
        toggle.turnOn()
        toggle.recheck() // refused

        // A later grant (say, in LightOS's settings) doesn't turn it on by itself.
        permitted = true
        toggle.recheck()

        assertFalse(store.enabled.first())
    }

    @Test
    fun tryingAgainClearsTheRefusal() = runBlocking<Unit> {
        val toggle = toggle()
        toggle.turnOn()
        toggle.recheck()
        assertTrue(toggle.refused.value)

        toggle.turnOn()

        assertFalse(toggle.refused.value)
    }

    // MARK: Turning it off

    @Test
    fun turningOffStoresOffAndClearsTheNotification() = runBlocking<Unit> {
        permitted = true
        val toggle = toggle()
        toggle.turnOn()

        toggle.turnOff()

        assertFalse(store.enabled.first())
        assertEquals(1, cleared)
    }

    @Test
    fun turningOffWhileAskingForgetsTheQuestion() = runBlocking<Unit> {
        val toggle = toggle()
        toggle.turnOn()
        toggle.turnOff()

        permitted = true
        toggle.recheck()

        assertFalse(store.enabled.first())
    }

    // MARK: Permission withdrawn

    @Test
    fun turnsOffWhenThePermissionIsWithdrawn() = runBlocking<Unit> {
        val store = FakeStore(initial = true)
        val toggle = toggle(store)

        toggle.recheck()

        assertFalse(store.enabled.first())
        assertEquals(1, cleared)
    }

    @Test
    fun staysOnWhileThePermissionHolds() = runBlocking<Unit> {
        permitted = true
        val store = FakeStore(initial = true)
        val toggle = toggle(store)

        toggle.recheck()

        assertTrue(store.enabled.first())
        assertTrue(store.writes.isEmpty())
    }

    // MARK: Text

    @Test
    fun theDescriptionIsTheIosTextAndThatItIsSilent() {
        // The first sentence is the iOS app's, word for word.
        assertEquals(
            "Get a notification when your opponent moves, offers a draw, answers yours or resigns " +
                "in an online game. It's silent, you'll only see it once you activate the Light " +
                "Phone screen.",
            notificationsDescription(refused = false),
        )
    }

    @Test
    fun theBoardRowSaysWhatItLeadsTo() {
        assertEquals("How the last move is marked", BOARD_SETTINGS_DETAIL)
    }

    @Test
    fun theRefusedTextSaysHowToTryAgain() {
        assertEquals(
            "Notifications for Flamingo Chess aren't allowed. Turn them on again to be asked.",
            notificationsDescription(refused = true),
        )
    }
}
