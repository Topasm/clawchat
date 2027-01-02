package com.clawchat.android.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clawchat.android.core.ui.theme.ClawChatTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xxhdpi")
class ClawPullDownPageTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun setPage(theme: String = "light") = composeRule.setContent {
        ClawChatTheme(themeModeKey = theme) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                Column(Modifier.padding(24.dp)) { repeat(20) { Text("Screen behind $it", Modifier.padding(8.dp)) } }
                ClawPullDownPage(
                    onPullStart = { calls += "start" },
                    onPullCancel = { calls += "cancel" },
                    onClose = { calls += "close" },
                ) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column {
                            Text("Title", Modifier.testTag("title").fillMaxWidth().height(64.dp).padding(20.dp))
                            LazyColumn(Modifier.testTag("list").fillMaxSize()) {
                                items(60) { Text("Row $it", Modifier.fillMaxWidth().padding(16.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun drag(tag: String, dp: Int, durationMillis: Long = 1_500) {
        composeRule.onNodeWithTag(tag).performTouchInput {
            val from = Offset(centerX, 40f)
            swipe(from, from + Offset(0f, dp * density), durationMillis)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `pulling the title far enough closes the page`() {
        setPage()
        drag("title", 320)
        assertEquals(listOf("start", "close"), calls)
    }

    @Test
    fun `a short slow pull springs back`() {
        setPage()
        drag("title", 80)
        assertEquals(listOf("start", "cancel"), calls)
        assertEquals(0f, composeRule.onNodeWithTag("title").getUnclippedBoundsInRoot().top.value, 0.5f)
    }

    @Test
    fun `a short flick closes the page`() {
        setPage()
        drag("title", 120, durationMillis = 60)
        assertEquals(listOf("start", "close"), calls)
    }

    @Test
    fun `a list at its top hands the pull to the page`() {
        setPage()
        drag("list", 320)
        assertEquals(listOf("start", "close"), calls)
    }

    @Test
    fun `a scrolled list scrolls instead`() {
        setPage()
        composeRule.onNodeWithTag("list").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        drag("list", 200)
        assertTrue(calls.toString(), calls.isEmpty())
    }

    @Test
    fun `pulling up again in one gesture puts the page back before the list moves`() {
        setPage()
        composeRule.onNodeWithTag("list").performTouchInput {
            down(Offset(centerX, 40f))
            repeat(20) { moveBy(Offset(0f, 30f)) }
            repeat(20) { moveBy(Offset(0f, -30f)) }
            advanceEventTime(500)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(listOf("start", "cancel"), calls)
        composeRule.onNodeWithText("Row 0").assertIsDisplayed()
    }

    @Test
    fun `half way down the page is a card over the screen behind`() {
        setPage("dark")
        composeRule.onNodeWithTag("title").performTouchInput {
            down(Offset(centerX, 40f))
            repeat(20) { moveBy(Offset(0f, 12 * density)) }
        }
        val title = composeRule.onNodeWithTag("title").getUnclippedBoundsInRoot()
        // The finger went 240dp; what the touch slop takes is the only gap.
        assertTrue("top ${title.top}", title.top.value in 200f..240f)
        composeRule.onRoot().captureRoboImage("src/test/screenshots/core_pull_down_page_dark.png")
    }
}
