package ly.anoma.hex

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** One row of the dictation-language or keyboard-layout list: the name and tick pick it, and the visible pin button
 * pins or unpins that language for both lists. */
internal data class LanguageOption(val code: String, val label: String, val selected: Boolean, val pick: () -> Unit)

@Composable internal fun LanguageHeading(text: String) {
    Label(text, size = 13, weight = androidx.compose.ui.text.font.FontWeight.Medium, muted = true,
        mod = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 2.dp))
}

@Composable internal fun LanguageOptionRow(option: LanguageOption, pinned: Boolean, onTogglePin: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 52.dp).clickable(role = Role.Button, onClick = option.pick)
            .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(option.label, mod = Modifier.weight(1f), lines = 1)
            if (option.selected) Label("✓", muted = true, size = 15)
        }
        Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onTogglePin),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_pin),
                contentDescription = stringResource(if (pinned) R.string.language_unpin_description else R.string.language_pin_description,
                    option.label),
                modifier = Modifier.size(20.dp),
                tint = colorResource(if (pinned) R.color.ink else R.color.quiet))
        }
    }
}
