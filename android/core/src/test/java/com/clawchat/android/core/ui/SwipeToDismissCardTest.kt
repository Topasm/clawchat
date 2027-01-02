package com.clawchat.android.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clawchat.android.core.ui.theme.ClawChatTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h500dp-xxhdpi")
class SwipeToDismissCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var toggled = 0
    private var deleted = 0

    @Test
    fun `swiping right completes once and the row comes back`() {
        show { SwipeRow("Row") }
        swipe("Row", 110)
        composeRule.runOnIdle { assertEquals(1, toggled) }
        swipe("Row", 110)
        composeRule.runOnIdle { assertEquals(2, toggled) }
        assertEquals(0, deleted)
    }

    @Test
    fun `a short swipe does nothing`() {
        show { SwipeRow("Row") }
        swipe("Row", 30)
        swipe("Row", -25)
        composeRule.runOnIdle { assertEquals(0 to 0, toggled to deleted) }
    }

    @Test
    fun `swiping left deletes only when the tile is tapped`() {
        show { SwipeRow("Row") }
        swipe("Row", -110)
        composeRule.runOnIdle { assertEquals(0, deleted) }
        composeRule.onNodeWithText("Delete").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1 to 0, deleted to toggled) }
    }

    @Test
    fun `a row without completion only swipes left`() {
        show { SwipeToDismissCard(onDelete = { deleted++ }) { RowText("Row") } }
        swipe("Row", 110)
        composeRule.runOnIdle { assertEquals(0 to 0, toggled to deleted) }
    }

    @Test
    fun tilesLight() = captureTiles("light")

    @Test
    @Config(qualifiers = "+ko")
    fun tilesDarkKorean() = captureTiles("dark_ko")

    /** Fingers still down, so each row shows its tile at full reveal. */
    private fun captureTiles(name: String) {
        show(name.substringBefore('_')) {
            SwipeRow("Card, right")
            SwipeRow("Card, left")
            SwipeRow("Card, reopen", completed = true)
            ClawListSection(header = { ClawSectionHeader(title = "Section") }) {
                SwipeRow("Section, right")
                SwipeRow("Section, left")
                SwipeRow("Section, at rest")
            }
        }
        listOf("Card, right" to 200, "Card, left" to -200, "Card, reopen" to 200, "Section, right" to 200, "Section, left" to -200)
            .forEachIndexed { pointer, (text, dx) ->
                composeRule.onNodeWithText(text).performTouchInput { drag(dx, pointer) }
            }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/screenshots/core_swipe_tiles_$name.png")
    }

    private fun swipe(text: String, dx: Int) {
        composeRule.onNodeWithText(text).performTouchInput {
            drag(dx, 0)
            // Held still before letting go, so distance decides and not speed.
            advanceEventTime(500)
            move(0)
            up(0)
        }
        composeRule.waitForIdle()
    }

    private fun TouchInjectionScope.drag(dx: Int, pointer: Int) {
        down(pointer, center)
        val step = Offset(dx.dp.toPx() / 10, 0f)
        repeat(10) { moveBy(pointer, step) }
    }

    private fun show(theme: String = "light", content: @Composable () -> Unit) {
        composeRule.setContent {
            ClawChatTheme(themeModeKey = theme) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
                }
            }
        }
    }

    @Composable
    private fun SwipeRow(text: String, completed: Boolean = false) {
        SwipeToDismissCard(
            onDelete = { deleted++ },
            onToggleComplete = { toggled++ },
            completed = completed,
        ) { RowText(text) }
    }

    @Composable
    private fun RowText(text: String) = ClawListItemSurface(onClick = {}) { Text(text) }
}
