package com.lingmou.aicamera

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class MainActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun firstLaunchWithoutPermissionShowsPermissionFlow() {
        composeRule.onNodeWithTag("permission-screen").assertIsDisplayed()
        composeRule.onNodeWithTag("grant-permission-button").assertIsDisplayed()
        composeRule.onNodeWithTag("open-settings-button").assertIsDisplayed()
        composeRule.onNodeWithText("灵眸相机").assertIsDisplayed()
    }
}
