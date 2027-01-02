package com.clawchat.android.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp

/** Shared mobile dimensions. Use minimum heights so system font scaling can grow rows. */
object ClawMobileLayout {
    val PageInset = 16.dp
    val ContentInset = 16.dp
    val ItemGap = 8.dp
    val TouchTarget = 48.dp
    val TopBarHeight = 62.dp
    /** Bottom padding of a list that scrolls under the floating tab bar. */
    val TabBarClearance = 104.dp
    val IconSize = 24.dp
    const val ComposerLines = 4
    const val MaxOutlineIndent = 3
}

/**
 * One rounded field with a round action button. [floating] places it at the
 * bottom of a screen, over the content and above the keyboard; without it the
 * field is a plain part of a card.
 */
@Composable
fun ClawComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    actionEnabled: Boolean,
    actionIcon: ImageVector,
    actionLabel: String,
    onAction: () -> Unit,
    focusOnOpen: Boolean = false,
    floating: Boolean = true,
    supportingContent: @Composable ColumnScope.() -> Unit = {},
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var requestedFocus by remember { mutableStateOf(false) }
    LaunchedEffect(focusOnOpen, enabled) {
        if (focusOnOpen && enabled && !requestedFocus) {
            withFrameNanos { }
            focusRequester.requestFocus()
            keyboard?.show()
            requestedFocus = true
        }
    }
    val background = MaterialTheme.colorScheme.background
    Column(
        Modifier
            .then(
                if (floating) {
                    Modifier
                        .background(Brush.verticalGradient(0f to background.copy(alpha = 0f), 0.5f to background))
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = ClawMobileLayout.ContentInset, vertical = 10.dp)
                } else {
                    Modifier
                },
            )
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ClawFloatingSurface(shape = RoundedCornerShape(28.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                TextField(
                    value = value, onValueChange = onValueChange, enabled = enabled,
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    placeholder = { Text(placeholder) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    maxLines = ClawMobileLayout.ComposerLines,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )
                FilledIconButton(
                    onClick = onAction,
                    enabled = actionEnabled,
                    modifier = Modifier.padding(4.dp).size(ClawMobileLayout.TouchTarget),
                ) {
                    Icon(actionIcon, contentDescription = actionLabel, modifier = Modifier.size(22.dp))
                }
            }
        }
        Column(Modifier.padding(horizontal = ClawMobileLayout.PageInset), content = supportingContent)
    }
}
