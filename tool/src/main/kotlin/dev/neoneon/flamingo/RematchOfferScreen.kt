package dev.neoneon.flamingo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import dev.neoneon.chesskit.Piece
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * The body of the accept / dismiss screen, hand-broken like the other confirmations (about thirty
 * characters fill the Light Phone's width at the copy size). The name gets a line of its own: it
 * can be 24 characters long.
 */
internal fun rematchOfferMessage(offer: RematchOfferPush, now: Instant): String =
    listOfNotNull(
        offer.opponentName,
        "wants a rematch.",
        offer.color?.let { "You'd play $it." },
        rematchTimeLeft(offer.expiresAt, now)?.let { "$it." },
    ).joinToString("\n")

/**
 * Accept / dismiss for a rematch offer, built from the offer push alone ([RematchOfferPush]), so it
 * works for a game that isn't loaded or that sits in the archive.
 *
 * Opened by the games list when the notification showing is a rematch offer: a tap on a Light
 * Phone notification opens nothing of the tool's, so this is what the tap would have opened.
 * **Accept** accepts and hands the new game back for the list to open. **Dismiss** only closes:
 * no server call, the offer stays open, and the game offers it again whenever it is opened.
 */
class RematchOfferViewModel(
    private val offer: RematchOfferPush,
    private val identityStore: PlayerIdentityStore,
) : LightViewModel<NewGameDestination>() {
    private val api = FlamingoApi()

    sealed interface State {
        data object Asking : State
        data object Accepting : State
        data class Accepted(val destination: NewGameDestination) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Asking)
    val state: StateFlow<State> = _state

    fun accept() {
        if (_state.value != State.Asking) return
        _state.value = State.Accepting
        viewModelScope.launch(Dispatchers.IO) {
            val playerId = identityStore.getOrCreate()
            // Signed, so the server must hold this install's key; a no-op once registered.
            identityStore.ensureRegistered(api, playerId)
            // An offer that changed mid-request, or a reused nonce: once more, with a fresh nonce.
            retryingOnceIfChanged(call = { api.acceptRematch(offer.gameId, playerId) }).fold(
                onSuccess = { result ->
                    val game = result.rematchGame
                    _state.value = if (game == null) {
                        // Not what the contract answers to an accept; the game screen can sort it out.
                        State.Failed("No rematch game came back")
                    } else {
                        val color = if (samePlayer(game.whitePlayerID, playerId)) Piece.Color.white else Piece.Color.black
                        State.Accepted(NewGameDestination(game.id, color))
                    }
                },
                onFailure = { error ->
                    _state.value = State.Failed(error.message ?: "Couldn't accept")
                },
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        api.close()
    }
}

class RematchOfferScreen(
    sealedActivity: SealedLightActivity,
    private val offer: RematchOfferPush,
) : LightScreen<NewGameDestination, RematchOfferViewModel>(sealedActivity) {

    override val viewModelClass: Class<RematchOfferViewModel>
        get() = RematchOfferViewModel::class.java

    override fun createViewModel() = RematchOfferViewModel(offer, PlayerIdentityStore(lightContext.dataStore))

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val state by viewModel.state.collectAsState()

        LaunchedEffect(state) {
            (state as? RematchOfferViewModel.State.Accepted)?.let { goBack(it.destination) }
        }

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { goBack() },
                        contentDescription = "Dismiss",
                    ),
                    center = LightTopBarCenter.Text("Rematch"),
                )
                when (val current = state) {
                    RematchOfferViewModel.State.Asking -> {
                        CenteredMessage(rematchOfferMessage(offer, Instant.now()))
                        LightBottomBar(
                            items = listOf(
                                // Dismissing is local only: the offer stays open on the server.
                                LightBarButton.Text(text = "DISMISS", onClick = { goBack() }),
                                LightBarButton.Text(text = "ACCEPT", onClick = { viewModel.accept() }),
                            ),
                        )
                    }
                    RematchOfferViewModel.State.Accepting,
                    is RematchOfferViewModel.State.Accepted -> CenteredMessage("Starting the rematch…")
                    is RematchOfferViewModel.State.Failed -> {
                        CenteredMessage(current.message)
                        LightBottomBar(
                            items = listOf(LightBarButton.Text(text = "CLOSE", onClick = { goBack() })),
                        )
                    }
                }
            }
        }
    }
}
