package dev.neoneon.flamingo

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Keeping the server's push endpoint in step with LightOS's. The real calls are signed with the
 * AndroidKeyStore key, so they are checked on a device; here they are a fake that records them.
 */
class PushRegistrarTest {

    private val player = "96596872-5fe3-4574-8684-aca1047afa23"
    private val first = "https://push.example.com/up/aaa"
    private val second = "https://push.example.com/up/bbb"

    private class FakeApi : PushDeviceApi {
        val calls = mutableListOf<String>()
        var failRegister = false
        var failUnregister = false

        override suspend fun registerPushDevice(playerId: String, endpoint: String): Result<Unit> {
            calls += "PUT $playerId $endpoint"
            return if (failRegister) Result.failure(IllegalStateException("503")) else Result.success(Unit)
        }

        override suspend fun unregisterPushDevice(playerId: String, endpoint: String): Result<Unit> {
            calls += "DELETE $playerId $endpoint"
            return if (failUnregister) Result.failure(IllegalStateException("503")) else Result.success(Unit)
        }
    }

    private class FakeStore(var device: RegisteredPushDevice? = null) : PushRegistrationStore {
        override suspend fun registered(): RegisteredPushDevice? = device
        override suspend fun save(device: RegisteredPushDevice?) {
            this.device = device
        }
    }

    private val api = FakeApi()
    private val store = FakeStore()
    private fun registrar(store: PushRegistrationStore = this.store) =
        PushRegistrar(api, store, logFailure = { _, _ -> })

    // MARK: Registering

    @Test
    fun registersTheEndpointOnceThePlayerExists() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)

        assertEquals(listOf("PUT $player $first"), api.calls)
        assertEquals(RegisteredPushDevice(player, first), store.device)
    }

    @Test
    fun waitsForThePlayerOnAFirstLaunch() = runBlocking<Unit> {
        val registrar = registrar()

        // The endpoint arrives before the games list has registered the player.
        registrar.sync(first, null, enabled = true)
        assertTrue(api.calls.isEmpty())
        assertNull(store.device)

        registrar.sync(first, player, enabled = true)
        assertEquals(listOf("PUT $player $first"), api.calls)
    }

    @Test
    fun registersOncePerLaunch() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)
        registrar.sync(first, player, enabled = true)
        registrar.sync(first, player, enabled = true)

        assertEquals(1, api.calls.size)
    }

    @Test
    fun confirmsAStoredEndpointOnANewLaunch() = runBlocking<Unit> {
        // The server deletes an endpoint its push service reports dead, so a launch re-registers.
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)
        registrar.sync(first, player, enabled = true)

        assertEquals(listOf("PUT $player $first"), api.calls)
    }

    @Test
    fun aFailedRegistrationIsRetriedOnTheNextCall() = runBlocking<Unit> {
        val registrar = registrar()
        api.failRegister = true

        registrar.sync(first, player, enabled = true)
        assertNull(store.device)

        api.failRegister = false
        registrar.sync(first, player, enabled = true)

        assertEquals(listOf("PUT $player $first", "PUT $player $first"), api.calls)
        assertEquals(RegisteredPushDevice(player, first), store.device)
    }

    // MARK: A new endpoint

    @Test
    fun aNewEndpointReplacesTheOldOne() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()

        registrar.sync(second, player, enabled = true)

        assertEquals(listOf("PUT $player $second", "DELETE $player $first"), api.calls)
        assertEquals(RegisteredPushDevice(player, second), store.device)
    }

    @Test
    fun aNewEndpointWithinTheLaunchReplacesTheOldOne() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)
        registrar.sync(second, player, enabled = true)

        assertEquals(
            listOf("PUT $player $first", "PUT $player $second", "DELETE $player $first"),
            api.calls,
        )
        assertEquals(RegisteredPushDevice(player, second), store.device)
    }

    @Test
    fun theOldEndpointIsKeptUntilTheNewOneIsRegistered() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()
        api.failRegister = true

        registrar.sync(second, player, enabled = true)

        // Nothing was unregistered, and the store still names the endpoint the server holds.
        assertEquals(listOf("PUT $player $second"), api.calls)
        assertEquals(RegisteredPushDevice(player, first), store.device)
    }

    @Test
    fun failingToDropTheOldEndpointDoesNotHoldTheNewOneBack() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()
        api.failUnregister = true

        registrar.sync(second, player, enabled = true)

        assertEquals(RegisteredPushDevice(player, second), store.device)
    }

    // MARK: The endpoint goes away

    @Test
    fun unregistersWhenTheEndpointGoesAway() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()

        registrar.sync(null, player, enabled = true)

        assertEquals(listOf("DELETE $player $first"), api.calls)
        assertNull(store.device)
    }

    @Test
    fun unregistersWithThePlayerItWasRegisteredFor() = runBlocking<Unit> {
        // The player flow may not have caught up; the stored pair is what the server holds.
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()

        registrar.sync(null, null, enabled = true)

        assertEquals(listOf("DELETE $player $first"), api.calls)
    }

    @Test
    fun nothingToUnregisterMakesNoCall() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(null, player, enabled = true)
        registrar.sync(null, null, enabled = true)

        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun aFailedUnregistrationIsRetriedOnTheNextCall() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()
        api.failUnregister = true

        registrar.sync(null, player, enabled = true)
        assertEquals(RegisteredPushDevice(player, first), store.device)

        api.failUnregister = false
        registrar.sync(null, player, enabled = true)

        assertEquals(listOf("DELETE $player $first", "DELETE $player $first"), api.calls)
        assertNull(store.device)
    }

    // MARK: Settings → Notifications

    @Test
    fun registersNothingWhileNotificationsAreOff() = runBlocking<Unit> {
        // The default: a fresh install never hands neoneon its endpoint.
        val registrar = registrar()

        registrar.sync(first, player, enabled = false)

        assertTrue(api.calls.isEmpty())
        assertNull(store.device)
    }

    @Test
    fun turningNotificationsOffUnregisters() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)
        registrar.sync(first, player, enabled = false)

        assertEquals(listOf("PUT $player $first", "DELETE $player $first"), api.calls)
        assertNull(store.device)
    }

    @Test
    fun aLaunchWithNotificationsOffDropsAnEndpointRegisteredBefore() = runBlocking<Unit> {
        // A build that registered on launch left this behind; the setting now says off.
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()

        registrar.sync(first, player, enabled = false)

        assertEquals(listOf("DELETE $player $first"), api.calls)
        assertNull(store.device)
    }

    @Test
    fun turningNotificationsOffBeforeThePlayerExistsStillUnregisters() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()

        registrar.sync(first, null, enabled = false)

        assertEquals(listOf("DELETE $player $first"), api.calls)
    }

    @Test
    fun turningNotificationsOnAgainRegistersAgain() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)
        registrar.sync(first, player, enabled = false)
        registrar.sync(first, player, enabled = true)

        assertEquals(
            listOf("PUT $player $first", "DELETE $player $first", "PUT $player $first"),
            api.calls,
        )
        assertEquals(RegisteredPushDevice(player, first), store.device)
    }

    @Test
    fun aFailedUnregisterAfterTurningOffIsRetried() = runBlocking<Unit> {
        store.device = RegisteredPushDevice(player, first)
        val registrar = registrar()
        api.failUnregister = true

        registrar.sync(first, player, enabled = false)
        assertEquals(RegisteredPushDevice(player, first), store.device)

        api.failUnregister = false
        registrar.sync(first, player, enabled = false)

        assertEquals(listOf("DELETE $player $first", "DELETE $player $first"), api.calls)
        assertNull(store.device)
    }

    @Test
    fun anEndpointThatComesBackIsRegisteredAgain() = runBlocking<Unit> {
        val registrar = registrar()

        registrar.sync(first, player, enabled = true)
        registrar.sync(null, player, enabled = true)
        registrar.sync(first, player, enabled = true)

        assertEquals(
            listOf("PUT $player $first", "DELETE $player $first", "PUT $player $first"),
            api.calls,
        )
        assertEquals(RegisteredPushDevice(player, first), store.device)
    }
}
