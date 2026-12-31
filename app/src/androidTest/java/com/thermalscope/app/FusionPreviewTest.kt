package com.thermalscope.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 28)
class FusionPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun demoFusesWithRearCameraAndCanReturnToThermalOnly() {
        openDemoFusion()
        val activity = compose.activity
        compose.onNodeWithTag("fusion_preview").assertIsDisplayed()
        compose.onNodeWithContentDescription(activity.getString(R.string.label_fusion_opacity))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0.2f) }

        compose.onNodeWithContentDescription(activity.getString(R.string.action_freeze)).performClick()
        compose.onNodeWithTag("fusion_preview").assertIsDisplayed()
        compose.onNodeWithContentDescription(activity.getString(R.string.action_resume)).performClick()

        compose.onNodeWithText(activity.getString(R.string.action_fusion_off)).performClick()
        compose.onAllNodesWithTag("fusion_preview").assertCountEquals(0)
        compose.onNodeWithText(activity.getString(R.string.action_fusion_on)).assertIsDisplayed()
    }

    @Test
    fun farAndNearCalibrationsAreIndependentAndCancelDoesNotOverwrite() {
        val activity = compose.activity
        val preferences = activity.getSharedPreferences("thermalscope_prefs", Context.MODE_PRIVATE)
        fun demoAlignments() = preferences.all.filterKeys { it.startsWith("fusion_demo/") }
        val original = demoAlignments()
        preferences.edit().apply { original.keys.forEach { remove(it) } }.apply()
        try {
            openDemoFusion()
            compose.onNodeWithText(activity.getString(R.string.fusion_far)).assertIsSelected()
            alignAndFinish(R.string.fusion_align, R.string.fusion_save_alignment, 0.25f)
            val savedFar = demoAlignments().entries.single()
            compose.onNodeWithText(activity.getString(R.string.fusion_near)).performClick()
            alignAndFinish(R.string.fusion_align, R.string.fusion_save_alignment, -0.25f)
            val savedNear = demoAlignments().entries.single { it.key != savedFar.key }
            assertNotEquals(savedFar.value, savedNear.value)
            alignAndFinish(R.string.fusion_realign, R.string.fusion_cancel_alignment, 0.25f)
            assertEquals(mapOf(savedFar.toPair(), savedNear.toPair()), demoAlignments())

            compose.activityRule.scenario.recreate()
            waitForFusion()
            compose.onNodeWithText(activity.getString(R.string.fusion_near)).assertIsSelected()
            compose.onNodeWithText(activity.getString(R.string.fusion_realign)).assertIsDisplayed()
            compose.onNodeWithText(activity.getString(R.string.fusion_far)).performClick()
            compose.onNodeWithText(activity.getString(R.string.fusion_realign)).assertIsDisplayed()
        } finally {
            preferences.edit().apply {
                demoAlignments().keys.forEach { remove(it) }
                original.forEach { (key, value) -> putString(key, value as String) }
            }.apply()
        }
    }

    private fun alignAndFinish(action: Int, finishAction: Int, fraction: Float) {
        compose.onNodeWithText(compose.activity.getString(action)).performClick()
        compose.onNodeWithTag("fusion_calibration").performTouchInput {
            swipe(center, center.copy(x = center.x + width * fraction), durationMillis = 450)
        }
        compose.onNodeWithText(compose.activity.getString(finishAction)).performClick()
    }

    private fun openDemoFusion() {
        val activity = compose.activity
        assumeTrue(activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA))
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            activity.packageName, Manifest.permission.CAMERA
        )
        compose.onNodeWithText(activity.getString(R.string.btn_try_demo)).performClick()
        compose.onNodeWithText(activity.getString(R.string.action_fusion_on)).performClick()
        waitForFusion()
    }

    private fun waitForFusion() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("fusion_preview").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
