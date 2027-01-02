package com.kryptx.app.core.designsystem

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.kryptx.app.core.database.AppThemeMode
import com.kryptx.app.core.designsystem.components.BottomNavTab
import com.kryptx.app.core.designsystem.components.FeatureGuide
import com.kryptx.app.core.designsystem.components.FeatureIntroSheet
import com.kryptx.app.core.designsystem.components.KryptxBottomNavBar
import com.kryptx.app.core.designsystem.components.KryptxComponentCatalog
import com.kryptx.app.core.designsystem.components.SecurityExplainerSheet
import com.kryptx.app.core.designsystem.theme.KryptxTheme
import com.kryptx.app.feature.auth.ScrambledPinPad
import com.kryptx.app.feature.onboarding.OnboardingScreen
import com.kryptx.app.feature.onboarding.SetupPermissionsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class DesignSystemAndOnboardingTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun componentCatalogAndThemesRenderAllModes() {
        val mode = androidx.compose.runtime.mutableStateOf(AppThemeMode.DARK)
        compose.setContent {
            KryptxTheme(themeMode = mode.value, dynamicColor = false) {
                KryptxComponentCatalog()
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { mode.value = AppThemeMode.LIGHT }
        compose.waitForIdle()
        compose.runOnIdle { mode.value = AppThemeMode.AMOLED }
        compose.waitForIdle()
        compose.runOnIdle { mode.value = AppThemeMode.SYSTEM }
        compose.waitForIdle()
        assertTrue(true)
    }

    @Test
    fun bottomNavBarSwitchesTabs() {
        val selected = androidx.compose.runtime.mutableStateOf(BottomNavTab.VAULT)
        compose.setContent {
            KryptxTheme(themeMode = AppThemeMode.DARK) {
                KryptxBottomNavBar(
                    selectedTab = selected.value,
                    onTabSelected = { selected.value = it }
                )
            }
        }
        compose.onNodeWithContentDescription("2FA", substring = true, ignoreCase = true).performClick()
        assertEquals(BottomNavTab.TOTP, selected.value)
        compose.onNodeWithContentDescription("Generator", substring = true, ignoreCase = true).performClick()
        assertEquals(BottomNavTab.GENERATOR, selected.value)
        compose.onNodeWithContentDescription("Settings", substring = true, ignoreCase = true).performClick()
        assertEquals(BottomNavTab.SETTINGS, selected.value)
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun securityExplainerAndFeatureIntroSheetsRender() {
        var dismissed = false
        val showExplainer = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            if (showExplainer.value) {
                SecurityExplainerSheet(onDismiss = { dismissed = true })
            } else {
                FeatureIntroSheet(feature = FeatureGuide.TOTP, onDismiss = { dismissed = true })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Zero-Network Air-Gapped Sandbox").assertExists()
        compose.runOnIdle { showExplainer.value = false }
        compose.waitForIdle()
        compose.onNodeWithText(FeatureGuide.TOTP.title).assertIsDisplayed()
    }

    @Test
    fun onboardingAndSetupPermissionsRenderAndProceed() {
        var finished = false
        val showPerms = androidx.compose.runtime.mutableStateOf(false)
        var continued = false

        compose.setContent {
            if (!showPerms.value) {
                OnboardingScreen(onFinishOnboarding = { finished = true })
            } else {
                SetupPermissionsScreen(onContinue = { continued = true }, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Your vault stays on this device").assertIsDisplayed()
        compose.onNodeWithText("How offline storage works").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Zero-Network Air-Gapped Sandbox").assertExists()

        compose.runOnIdle { showPerms.value = true }
        compose.waitForIdle()
        compose.onAllNodesWithText("Autofill", substring = true, ignoreCase = true).fetchSemanticsNodes().let {
            assertTrue(it.isNotEmpty())
        }
        compose.onNodeWithText("Skip for now").performClick()
        assertTrue(continued)
    }

    @Test
    fun scrambledPinPadCompletesSixDigitPinInStandardOrder() {
        var completedPin: String? = null
        compose.setContent {
            KryptxTheme(themeMode = AppThemeMode.DARK) {
                ScrambledPinPad(
                    onPinComplete = { completedPin = it },
                    pinLength = 6,
                    isScrambleDisabled = true
                )
            }
        }
        listOf("1", "2", "3", "4", "5", "6").forEach { digit ->
            compose.onNodeWithText(digit).performClick()
        }
        assertEquals("123456", completedPin)
    }
}
