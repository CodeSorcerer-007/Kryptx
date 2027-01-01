package com.kryptx.app.feature.onboarding

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.kryptx.app.core.designsystem.components.KryptxPrimaryButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w320dp-h480dp")
class OnboardingControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun disabledPrimaryActionDoesNotRespondToTouches() {
        var clicks = 0
        compose.setContent {
            KryptxPrimaryButton(text = "Continue", onClick = { clicks++ }, enabled = false)
        }
        compose.onNodeWithText("Continue").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, clicks) }
    }

    @Test
    fun setupRemainsReachableOnACompactScreen() {
        var finished = 0
        compose.setContent { OnboardingScreen(onFinishOnboarding = { finished++ }) }
        repeat(3) {
            compose.onNodeWithText("Continue").assertIsDisplayed().performClick()
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(0, finished) }
        compose.onNodeWithText("Start setup").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, finished) }
    }
}
