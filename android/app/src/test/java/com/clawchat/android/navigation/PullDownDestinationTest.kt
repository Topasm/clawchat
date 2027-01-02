package com.clawchat.android.navigation

import android.app.Application
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The pull drives a real NavHost, which is what shows the screen behind the page. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h851dp-xxhdpi")
class PullDownDestinationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var nav: NavHostController

    @Before
    fun openPage() {
        composeRule.setContent {
            nav = rememberNavController()
            val back = rememberPullDownBack()
            NavHost(
                navController = nav,
                startDestination = "today",
                modifier = Modifier.fillMaxSize(),
                predictivePopEnterTransition = { EnterTransition.None },
                predictivePopExitTransition = { ExitTransition.KeepUntilTransitionsFinished },
            ) {
                composable("today") { Text("Today", Modifier.fillMaxSize()) }
                composable("sessions") {
                    PullDownDestination(back) { Text("Sessions", Modifier.fillMaxSize().testTag("page")) }
                }
            }
        }
        composeRule.runOnIdle { nav.navigate("sessions") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Today").assertDoesNotExist()
    }

    private fun pull(dp: Int) = composeRule.onNodeWithTag("page").performTouchInput {
        down(Offset(centerX, 100f))
        repeat(10) { moveBy(Offset(0f, dp / 10 * density), delayMillis = 100) }
    }

    private fun letGo() {
        composeRule.onNodeWithTag("page").performTouchInput {
            advanceEventTime(500)
            up()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `the previous screen shows during the pull and stays after it`() {
        pull(300)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Today").assertIsDisplayed()
        composeRule.onNodeWithTag("page").assertIsDisplayed()
        assertEquals("sessions", nav.currentDestination?.route)

        letGo()
        assertEquals("today", nav.currentDestination?.route)
        composeRule.onNodeWithTag("page").assertDoesNotExist()
    }

    @Test
    fun `letting go early keeps the page and it can be pulled again`() {
        pull(80)
        letGo()
        assertEquals("sessions", nav.currentDestination?.route)
        composeRule.onNodeWithText("Today").assertDoesNotExist()

        pull(300)
        letGo()
        assertEquals("today", nav.currentDestination?.route)
    }
}
