package com.thermalscope.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Rule
import org.junit.Test

class SettingsScrollTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun repeatedTapsThenDragOnlyDismissesWhenStartingAtTop() {
        val title = compose.activity.getString(R.string.sheet_settings_title)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_settings)).performClick()
        val sheet = compose.onNode(isDialog())
        sheet.performTouchInput {
            swipe(center, center.copy(y = height * 0.15f), durationMillis = 800)
        }
        compose.onNodeWithText(title).assertIsNotDisplayed()

        // 两组快速点击，模拟中间两次触摸轻微移动，第四次按下后直接下拉。
        sheet.performTouchInput {
            val start = Offset(width * 0.02f, height * 0.25f)
            click(start)
            repeat(2) {
                advanceEventTime(120)
                swipe(start, start.copy(y = start.y + viewConfiguration.touchSlop * 1.5f), 60)
            }
            advanceEventTime(120)
            swipe(start, start.copy(y = height * 0.9f), 220)
        }
        compose.onNodeWithText(title).assertIsDisplayed()

        sheet.performTouchInput {
            swipe(center, center.copy(y = height * 0.9f), durationMillis = 220)
        }
        sheet.assertDoesNotExist()
    }
}
