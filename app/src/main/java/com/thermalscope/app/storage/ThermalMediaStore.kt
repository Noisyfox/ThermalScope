package com.thermalscope.app.storage

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.thermalscope.app.protocol.PlanckRadiometry
import com.thermalscope.app.thermal.CapturedPhoto
import com.thermalscope.app.thermal.RenderedThermalFrame
import com.thermalscope.app.thermal.RoiMeasurement
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 基于 Android MediaStore 的热成像图片保存与相册管理器 (完全兼容 Android 10-16 分区存储，无需旧存储权限)
 */
object ThermalMediaStore {

    private const val ALBUM_SUBDIR = "Pictures/ThermalScope"
    private val fileFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    /**
     * 将当前热成像画面合成高清带温标色条与最高/最低温标注的图片，写入系统相册
     */
    suspend fun saveThermalSnapshot(
        context: Context,
        frame: RenderedThermalFrame,
        palette: ThermalPalette,
        unit: TemperatureUnit,
        roiMeasurements: List<RoiMeasurement>,
        emissivity: Float
    ): Uri? = withContext(Dispatchers.IO) {
        val annotated = composeAnnotatedBitmap(frame, palette, unit, roiMeasurements, emissivity)
        val fileName = "IR_${fileFmt.format(Date())}.jpg"
        val resolver = context.contentResolver

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, ALBUM_SUBDIR)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        try {
            resolver.openOutputStream(uri)?.use { os ->
                annotated.compress(Bitmap.CompressFormat.JPEG, 94, os)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        } finally {
            annotated.recycle()
        }
    }

    suspend fun loadGalleryPhotos(context: Context): List<CapturedPhoto> = withContext(Dispatchers.IO) {
        val list = mutableListOf<CapturedPhoto>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.SIZE
        )
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        } else {
            "${MediaStore.Images.Media.DATA} LIKE ?"
        }
        val selectionArgs = arrayOf("%ThermalScope%")
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                list.add(
                    CapturedPhoto(
                        id = id,
                        name = cursor.getString(nameCol) ?: "IR_$id.jpg",
                        uri = uri,
                        dateModifiedSec = cursor.getLong(dateCol),
                        sizeBytes = cursor.getLong(sizeCol)
                    )
                )
            }
        }
        list
    }

    sealed interface DeleteResult {
        data object Deleted : DeleteResult
        data class NeedsUserApproval(val intentSender: IntentSender) : DeleteResult
        data object Failed : DeleteResult
    }

    suspend fun deletePhoto(context: Context, uri: Uri): DeleteResult = withContext(Dispatchers.IO) {
        try {
            if (context.contentResolver.delete(uri, null, null) > 0) {
                DeleteResult.Deleted
            } else {
                DeleteResult.Failed
            }
        } catch (e: SecurityException) {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    val pi = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                    DeleteResult.NeedsUserApproval(pi.intentSender)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException -> {
                    DeleteResult.NeedsUserApproval(e.userAction.actionIntent.intentSender)
                }
                else -> DeleteResult.Failed
            }
        } catch (_: Exception) {
            DeleteResult.Failed
        }
    }

    private fun composeAnnotatedBitmap(
        frame: RenderedThermalFrame,
        palette: ThermalPalette,
        unit: TemperatureUnit,
        rois: List<RoiMeasurement>,
        emissivity: Float
    ): Bitmap {
        val outW = 1280
        val outH = (outW * frame.height.toFloat() / frame.width.toFloat()).toInt().coerceIn(720, 1440)
        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        // 绘制放大后的热图
        val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(frame.bitmap, null, Rect(0, 0, outW, outH), imgPaint)

        // 右侧温标色条
        val barW = 28
        val barH = (outH * 0.62f).toInt()
        val barLeft = outW - barW - 28
        val barTop = (outH - barH) / 2
        val barBmp = palette.createColorBarBitmap(barW, barH, vertical = true)
        canvas.drawBitmap(barBmp, barLeft.toFloat(), barTop.toFloat(), null)
        barBmp.recycle()

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        val bgPaint = Paint().apply {
            color = 0xAA000000.toInt()
        }

        // 温标上下限文字
        canvas.drawText(
            PlanckRadiometry.formatTemp(frame.displayMaxC, unit),
            barLeft - 72f,
            barTop - 12f,
            textPaint
        )
        canvas.drawText(
            PlanckRadiometry.formatTemp(frame.displayMinC, unit),
            barLeft - 72f,
            barTop + barH + 34f,
            textPaint
        )

        // 顶部状态条
        canvas.drawRect(0f, 0f, outW.toFloat(), 58f, bgPaint)
        val summary = "Max: ${PlanckRadiometry.formatTemp(frame.stats.maxTempC, unit)}   " +
            "Min: ${PlanckRadiometry.formatTemp(frame.stats.minTempC, unit)}   " +
            "Center: ${PlanckRadiometry.formatTemp(frame.stats.centerTempC, unit)}   " +
            "ε=${String.format(Locale.US, "%.2f", emissivity)}"
        canvas.drawText(summary, 24f, 39f, textPaint)

        // 最高温 / 最低温十字标记
        val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
        fun drawCross(nx: Float, ny: Float, color: Int, label: String) {
            val cx = nx * outW
            val cy = ny * outH
            markerPaint.color = color
            canvas.drawLine(cx - 14f, cy, cx + 14f, cy, markerPaint)
            canvas.drawLine(cx, cy - 14f, cx, cy + 14f, markerPaint)
            canvas.drawCircle(cx, cy, 8f, markerPaint)
            textPaint.color = color
            canvas.drawText(label, cx + 16f, cy - 8f, textPaint)
        }

        drawCross(frame.stats.maxNx, frame.stats.maxNy, Color.RED, PlanckRadiometry.formatTemp(frame.stats.maxTempC, unit))
        drawCross(frame.stats.minNx, frame.stats.minNy, Color.CYAN, PlanckRadiometry.formatTemp(frame.stats.minTempC, unit))

        // ROI 标注
        rois.forEach { m ->
            textPaint.color = Color.YELLOW
            canvas.drawText(
                "${m.shape.label}: ${PlanckRadiometry.formatTemp(m.maxTempC, unit)}",
                m.maxNx * outW + 10f,
                m.maxNy * outH + 28f,
                textPaint
            )
        }

        return result
    }
}
