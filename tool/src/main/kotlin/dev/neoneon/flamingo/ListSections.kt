package dev.neoneon.flamingo

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp

// Section headings and notes for the tool's grouped lists — the Games list's Current / Past Games
// and the archive's Remote / Local Games. The SDK has no section component for tools, so these are
// ours, built from LightText.

/**
 * A small grey label over a group of rows. Pass it upper-case, as LightOS writes such labels.
 * Marked as a heading, so TalkBack can jump between groups as VoiceOver does between iOS sections.
 */
@Composable
internal fun SectionHeading(text: String, modifier: Modifier = Modifier) {
    LightText(
        text = text,
        variant = LightTextVariant.Detail,
        lighten = true,
        modifier = modifier.semantics { heading() },
    )
}

/** Stands in for a group's rows. Lightened, so it doesn't read as a row that could be opened. */
@Composable
internal fun SectionNote(text: String) {
    LightText(
        text = text,
        variant = LightTextVariant.Copy,
        lighten = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 1f.gridUnitsAsDp())
            .padding(vertical = 0.75f.gridUnitsAsDp()),
    )
}
