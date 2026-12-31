package com.thermalscope.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.thermalscope.app.storage.ThermalMediaStore
import com.thermalscope.app.thermal.CapturedPhoto
import com.thermalscope.app.thermal.FusionAlignment
import com.thermalscope.app.thermal.FusionRenderer
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun shutterSavesOneMatchedPairAndThermalOnlyStillSavesOnePhoto() {
        openDemoFusion()
        val activity = compose.activity
        fun photos() = runBlocking { ThermalMediaStore.loadGalleryPhotos(activity) }
        val original = photos().map { it.id }.toSet()
        fun newPhotos() = photos().filterNot { it.id in original }

        try {
            compose.onNodeWithContentDescription(activity.getString(R.string.action_freeze)).performClick()
            compose.onNodeWithContentDescription(activity.getString(R.string.cd_capture)).performClick()
            compose.waitUntil(15_000) { newPhotos().size == 2 }
            val pair = newPhotos()
            val thermal = pair.single { it.name.startsWith("IR_") }
            val fused = pair.single { it.name.startsWith("Fusion_") }
            assertEquals(thermal.name.removePrefix("IR_"), fused.name.removePrefix("Fusion_"))

            fun decode(photo: CapturedPhoto) = checkNotNull(
                activity.contentResolver.openInputStream(photo.uri)?.use { BitmapFactory.decodeStream(it) }
            )
            val thermalBitmap = decode(thermal)
            val fusedBitmap = decode(fused)
            try {
                assertEquals(1280, maxOf(fusedBitmap.width, fusedBitmap.height))
                assertEquals(thermalBitmap.width, fusedBitmap.width)
                assertEquals(thermalBitmap.height, fusedBitmap.height)
                val x = fusedBitmap.width / 4
                val y = fusedBitmap.height / 2
                assertNotEquals(thermalBitmap.getPixel(x, y), fusedBitmap.getPixel(x, y))
            } finally {
                thermalBitmap.recycle()
                fusedBitmap.recycle()
            }

            val confirmation = activity.getString(R.string.msg_fusion_pair_saved)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(confirmation).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(confirmation).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithText(activity.getString(R.string.action_fusion_off)).performClick()
            compose.onNodeWithText(activity.getString(R.string.action_fusion_on)).assertIsDisplayed()
            compose.onNodeWithContentDescription(activity.getString(R.string.cd_capture)).performClick()
            compose.waitUntil(15_000) { newPhotos().size == 3 }
            assertEquals(1, newPhotos().count { it.name.startsWith("Fusion_") })
        } finally {
            newPhotos().forEach { activity.contentResolver.delete(it.uri, null, null) }
        }
    }

    @Test
    fun fusionShutterWaitsWhenRearCameraHasNoFrame() {
        val activity = compose.activity
        openDemo()
        val fusionLabel = activity.getString(R.string.action_fusion_on)
        compose.onNodeWithContentDescription(activity.getString(R.string.action_freeze)).performClick()
        compose.onNodeWithText(fusionLabel).performClick()
        compose.onNodeWithContentDescription(activity.getString(R.string.cd_capture)).performClick()
        compose.onNodeWithText(activity.getString(R.string.msg_fusion_wait_camera)).assertIsDisplayed()
    }

    @Test
    fun compositorKeepsThermalPixelsOutsideTheOverlap() {
        val heat = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val visible = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val output = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        try {
            FusionRenderer().draw(Canvas(output), 4f, 4f, heat, visible, FusionAlignment(offsetX = 0.5f), 0.5f)
            assertEquals(Color.RED, output.getPixel(0, 2))
            val blended = output.getPixel(3, 2)
            assertTrue("Unexpected blend ${Integer.toHexString(blended)}", Color.red(blended) in 120..135 && Color.blue(blended) in 120..135)
        } finally {
            heat.recycle()
            visible.recycle()
            output.recycle()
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
        openDemo()
        compose.onNodeWithText(compose.activity.getString(R.string.action_fusion_on)).performClick()
        waitForFusion()
    }

    private fun openDemo() {
        val activity = compose.activity
        grantCameraPermission()
        compose.onNodeWithText(activity.getString(R.string.btn_try_demo)).performClick()
        val fusionLabel = activity.getString(R.string.action_fusion_on)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(fusionLabel).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun grantCameraPermission() {
        val activity = compose.activity
        assumeTrue(activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA))
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            activity.packageName, Manifest.permission.CAMERA
        )
    }

    private fun waitForFusion() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("fusion_preview").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
