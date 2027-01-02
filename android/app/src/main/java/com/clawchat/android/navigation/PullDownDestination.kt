package com.clawchat.android.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.navigation.NavBackStackEntry
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.clawchat.android.core.ui.ClawPullDownPage

/**
 * Tells the NavHost about a pull as a back gesture, which makes it show the
 * previous screen behind the page until the gesture is completed or cancelled.
 */
@Stable
internal class PullDownBack {
    internal val input = DirectNavigationEventInput()

    /** True while the back gesture in progress is a pull, which moves the page itself. */
    var isPulling = false
        private set

    fun start() {
        isPulling = true
        input.backStarted(NavigationEvent())
    }

    fun cancel() {
        input.backCancelled()
        isPulling = false
    }

    fun complete() {
        input.backCompleted()
        isPulling = false
    }
}

@Composable
internal fun rememberPullDownBack(): PullDownBack {
    val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
    val back = remember(dispatcher) { PullDownBack() }
    DisposableEffect(dispatcher, back) {
        dispatcher.addInput(back.input)
        onDispose { dispatcher.removeInput(back.input) }
    }
    return back
}

@Composable
internal fun PullDownDestination(back: PullDownBack, content: @Composable () -> Unit) {
    ClawPullDownPage(
        onPullStart = back::start,
        onPullCancel = back::cancel,
        onClose = back::complete,
        content = content,
    )
}

internal val NavBackStackEntry.closesByPullDown: Boolean
    get() = NavigationCapabilities.closesByPullDown(destination.route)
