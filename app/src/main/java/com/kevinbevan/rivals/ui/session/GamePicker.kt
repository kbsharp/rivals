package com.kevinbevan.rivals.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.ui.components.Label
import com.kevinbevan.rivals.ui.components.SecondaryButton
import com.kevinbevan.rivals.ui.components.TextAction
import com.kevinbevan.rivals.ui.components.ToggleChip
import com.kevinbevan.rivals.ui.theme.Rivals
import com.kevinbevan.rivals.ui.theme.RivalsTheme
import com.kevinbevan.rivals.ui.theme.Shapes
import com.kevinbevan.rivals.ui.theme.Space
import androidx.compose.ui.tooling.preview.Preview

/**
 * The game as two chips side by side: the one picker everywhere a session is set up or
 * changed (starting one, and the ≡ sheet).
 *
 * A game is optional: nothing is picked until you pick one, and tapping the chosen game again
 * clears it, leaving a session that only tracks a score. [action] ends the row, so a button
 * beside the picker (the sheet's End session) lines up with the chips rather than floating.
 */
@Composable
fun GamePicker(
    gameType: GameType?,
    onChange: (GameType?) -> Unit,
    modifier: Modifier = Modifier,
    action: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s8)) {
        Label(if (gameType == null) "Game · optional" else "Game")
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s8)) {
            GameType.entries.forEach { type ->
                val chosen = gameType == type
                ToggleChip(
                    text = type.label,
                    selected = chosen,
                    onClick = { onChange(if (chosen) null else type) },
                    modifier = Modifier.weight(1f),
                    role = Role.RadioButton,
                )
            }
            action?.invoke(this)
        }
    }
}

/** Confirming something that can't simply be undone: say what it will mean, then ask. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    RivalsDialog(
        title = title,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = destructive,
    ) {
        if (text.isNotBlank()) {
            Text(text, style = Rivals.type.body, color = Rivals.colors.fg2)
        }
    }
}

/** The app's one dialog shape: a `surface` panel, a Montserrat title, one confirming action. */
@Composable
fun RivalsDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Rivals.colors.surface,
        shape = Shapes.panel,
        title = { Text(title, style = Rivals.type.headline, color = Rivals.colors.fg) },
        text = { content() },
        confirmButton = {
            SecondaryButton(
                confirmLabel,
                onConfirm,
                enabled = confirmEnabled,
                destructive = destructive,
            )
        },
        dismissButton = { TextAction("Cancel", onDismiss) },
    )
}

@Preview(showBackground = true)
@Composable
private fun GamePickerPreview() {
    RivalsTheme {
        Box(Modifier.background(Rivals.colors.base).padding(Space.s16)) {
            GamePicker(GameType.NINE_BALL, {})
        }
    }
}
