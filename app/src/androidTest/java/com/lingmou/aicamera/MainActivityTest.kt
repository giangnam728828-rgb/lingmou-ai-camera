package com.lingmou.aicamera

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

class MainActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun cameraShellIsDisplayed() {
        composeRule.onNodeWithTag("camera-shell").assertIsDisplayed()
    }

    @Test
    fun fallbackExplanationIsAccessibleWithoutStartingTheCamera() {
        composeRule.onNodeWithText("查看降级策略").performScrollTo().performClick()
        composeRule.onNodeWithText("AI 异常时将保留传统相机降级模式。")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
