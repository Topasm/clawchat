package com.clawchat.android.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State

private const val CompletedAlpha = 0.65f

/** How strongly a task row shows: a completed one fades back, the same way on every list. */
@Composable
fun animateCompletionAlpha(isCompleted: Boolean): State<Float> = animateFloatAsState(
    targetValue = if (isCompleted) CompletedAlpha else 1f,
    animationSpec = tween(ClawMotion.EnterMillis),
    label = "task_alpha",
)
