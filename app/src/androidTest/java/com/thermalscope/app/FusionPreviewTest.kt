package com.thermalscope.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 28)
class FusionPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun demoFusesWithRearCameraAndCanReturnToThermalOnly() {
        val activity = compose.activity
        assumeTrue(activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA))
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            activity.packageName, Manifest.permission.CAMERA
        )
        compose.onNodeWithText(activity.getString(R.string.btn_try_demo)).performClick()
        compose.onNodeWithText(activity.getString(R.string.action_fusion_on)).performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("fusion_preview").fetchSemanticsNodes().isNotEmpty()
        }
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
}
