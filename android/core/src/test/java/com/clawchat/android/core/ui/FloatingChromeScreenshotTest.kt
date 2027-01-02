package com.clawchat.android.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clawchat.android.core.ui.icons.ClawIcons
import com.clawchat.android.core.ui.theme.ClawChatTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The floating top bar, tab bar and drawer around a scrolled list. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xxhdpi")
class FloatingChromeScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val drawer = DrawerState(DrawerValue.Closed)

    @Test
    fun scrolledLight() = capture("light")

    @Test
    fun scrolledDark() = capture("dark")

    @Test
    fun drawerOpenDark() {
        show("dark")
        composeRule.onNodeWithText("Drawer row").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Open menu, something needs you").performClick()
        composeRule.onNodeWithText("Drawer row").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("src/test/screenshots/core_chrome_drawer_dark.png")
        Espresso.pressBack()
        composeRule.waitForIdle()
        assertEquals(DrawerValue.Closed, drawer.currentValue)
    }

    private fun capture(theme: String) {
        show(theme)
        composeRule.onRoot().captureRoboImage("src/test/screenshots/core_chrome_$theme.png")
    }

    private fun show(theme: String) = composeRule.setContent {
        ClawChatTheme(themeModeKey = theme) {
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(
                LocalClawMenu provides ClawMenu(hasNews = true) { scope.launch { drawer.open() } },
            ) {
                ClawPushDrawer(
                    drawerState = drawer,
                    drawerContent = { Text("Drawer row", Modifier.padding(24.dp)) },
                ) { Screen() }
            }
        }
    }
}

@Composable
private fun Screen() {
    Box {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                ClawTopBar(
                    title = { Text("Tasks", style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = { ClawMenuButton() },
                    actions = { IconButton(onClick = {}) { Icon(Icons.Default.Search, contentDescription = "Search") } },
                )
            },
        ) { padding ->
            LazyColumn(
                state = rememberLazyListState(initialFirstVisibleItemIndex = 2, initialFirstVisibleItemScrollOffset = 60),
                contentPadding = padding.plusContent(bottom = ClawMobileLayout.TabBarClearance),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(20) { index -> ClawListItemSurface(onClick = {}) { Text("Row $index") } }
            }
        }
        ClawTabBar(
            tabs = listOf(
                ClawTab("Today", ClawIcons.Calendar),
                ClawTab("Tasks", ClawIcons.Checklist),
                ClawTab("Progress", ClawIcons.Schedule, hasNews = true),
                ClawTab("Chat", ClawIcons.Chat),
            ),
            selectedIndex = 1,
            onSelect = {},
            modifier = Modifier.align(Alignment.BottomCenter),
            action = PrimaryAction("New task") {},
        )
    }
}
