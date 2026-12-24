package dev.neoneon.flamingo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp

/** What the Feedback screen says. Plain data, so it can be tested. */
object Feedback {
    const val ADDRESS = "flamingo@neoneon.dev"

    const val EYEBROW = "FEEDBACK"
    const val HEADLINE = "Tell us what you think."
    const val DESCRIPTION =
        "Flamingo Chess is chess for two, on this phone or remotely. Play on one phone with a " +
            "friend, or send an invite code and play a game across any distance."
    const val INVITATION =
        "Feedback, suggestions or questions about Flamingo Chess? Send us an email at $ADDRESS."
    const val TIP =
        "If Flamingo Chess sparks joy or solves a problem for you, I'd be more than happy if you consider leaving a tip. " +
            "Anything helps cover the server costs. You'll find the Ko-fi link (flamingochess) on " +
            "the Flamingo Chess page in the Light Phone tools library."
    const val THANKS = "Thanks for reaching out."
}

/** Reached from Flamingo Chess → Feedback: a short word about Flamingo Chess, the address to email its makers and where to find the tip link (plain text, not tappable). */
class FeedbackScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()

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
                        contentDescription = "Back to Flamingo Chess",
                    ),
                    center = LightTopBarCenter.Text("Feedback"),
                    modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
                )

                LightScrollView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 1f.gridUnitsAsDp()),
                ) {
                    LightText(
                        text = Feedback.EYEBROW,
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
                    )
                    LightText(
                        text = Feedback.HEADLINE,
                        variant = LightTextVariant.Heading,
                        modifier = Modifier.padding(
                            top = 0.5f.gridUnitsAsDp(),
                            bottom = 1f.gridUnitsAsDp(),
                        ),
                    )
                    LightText(
                        text = Feedback.DESCRIPTION,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
                    )
                    LightText(
                        text = Feedback.INVITATION,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
                    )
                    LightText(
                        text = Feedback.TIP,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
                    )
                    LightText(
                        text = Feedback.THANKS,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
                    )
                }
            }
        }
    }
}
