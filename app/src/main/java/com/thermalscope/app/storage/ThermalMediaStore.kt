package com.thermalscope.app.storage

import android.app.RecoverableSecurityException
import android.content.ContentProviderOperation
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
import com.thermalscope.app.thermal.FusionAlignment
import com.thermalscope.app.thermal.FusionRenderer
import com.thermalscope.app.thermal.RenderedThermalFrame
import com.thermalscope.app.thermal.RoiMeasurement
import com.thermalscope.app.thermal.RoiShape
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 基于 Android MediaStore 的热成像图片保存与相册管理器 (完全兼容 Android 10-16 分区存储，无需旧存储权限)
 */
object ThermalMediaStore {

    private const val ALBUM_SUBDIR = "Pictures/ThermalScope"

    /**
     * 将当前热成像画面合成高清带温标色条与最高/最低温标注的图片，写入系统相册
     */
    suspend fun saveThermalSnapshot(
        context: Context,
        frame: RenderedThermalFrame,
        palette: ThermalPalette,
        unit: TemperatureUnit,
        roiMeasurements: List<RoiMeasurement>,
        emissivity: Float,
        showCenterCross: Boolean
    ): Uri? = withContext(Dispatchers.IO) {
        val annotated = composeAnnotatedBitmap(frame, palette, unit, roiMeasurements, emissivity, showCenterCross)
        return@withContext writeBitmapToGallery(context, annotated)
    }

    /**
     * 直接保存海康 UVC 硬件 OSD 原画（按长边 1280 严格等比放大，不叠加第二套 App 水印/色标）
     */
    suspend fun saveRawUvcSnapshot(
        context: Context,
        srcBitmap: Bitmap
    ): Uri? = withContext(Dispatchers.IO) {
        val (outW, outH) = computeAspectPreservingSize(srcBitmap.width, srcBitmap.height, longEdge = 1280)
        val scaled = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(scaled)
        canvas.drawBitmap(srcBitmap, null, Rect(0, 0, outW, outH), Paint(Paint.FILTER_BITMAP_FLAG))
        return@withContext writeBitmapToGallery(context, scaled)
    }

    suspend fun saveFusionPair(
        context: Context,
        frame: RenderedThermalFrame,
        visible: Bitmap,
        alignment: FusionAlignment,
        thermalOpacity: Float,
        palette: ThermalPalette,
        unit: TemperatureUnit,
        roiMeasurements: List<RoiMeasurement>,
        emissivity: Float,
        showCenterCross: Boolean,
        includeScale: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val (width, height) = computeAspectPreservingSize(frame.width, frame.height)
        val fused = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            FusionRenderer().draw(Canvas(fused), width.toFloat(), height.toFloat(), frame.bitmap, visible, alignment, thermalOpacity)
            val thermal = composeAnnotatedBitmap(
                frame, palette, unit, roiMeasurements, emissivity, showCenterCross, includeScale
            )
            try {
                val pairId = "${timestamp()}_${UUID.randomUUID().toString().take(8)}"
                writeBitmapsToGallery(context, "IR_$pairId.jpg" to thermal, "Fusion_$pairId.jpg" to fused) != null
            } finally {
                thermal.recycle()
            }
        } finally {
            fused.recycle()
        }
    }

    private fun timestamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun writeBitmapToGallery(context: Context, bitmap: Bitmap): Uri? = try {
        writeBitmapsToGallery(context, "IR_${timestamp()}.jpg" to bitmap)?.single()
    } finally {
        bitmap.recycle()
    }

    private fun writeBitmapsToGallery(context: Context, vararg photos: Pair<String, Bitmap>): List<Uri>? {
        val resolver = context.contentResolver
        val pending = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val inserted = mutableListOf<Uri>()

        return try {
            for ((fileName, bitmap) in photos) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (pending) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, ALBUM_SUBDIR)
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val folder = File(Environment.getExternalStorageDirectory(), ALBUM_SUBDIR)
                        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) {
                            throw IOException("Could not create the thermal album")
                        }
                        @Suppress("DEPRECATION")
                        put(MediaStore.Images.Media.DATA, File(folder, fileName).absolutePath)
                    }
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Could not create $fileName")
                inserted.add(uri)
                val written = resolver.openOutputStream(uri)?.use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)
                }
                if (written != true) throw IOException("Could not write $fileName")
            }
            if (pending) {
                val publish = inserted.mapTo(ArrayList()) { uri ->
                    ContentProviderOperation.newUpdate(uri)
                        .withValue(MediaStore.Images.Media.IS_PENDING, 0)
                        .withExpectedCount(1)
                        .build()
                }
                resolver.applyBatch(MediaStore.AUTHORITY, publish)
            }
            inserted
        } catch (_: Exception) {
            inserted.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
            null
        }
    }

    private fun computeAspectPreservingSize(srcW: Int, srcH: Int, longEdge: Int = 1280): Pair<Int, Int> {
        val safeW = srcW.coerceAtLeast(1)
        val safeH = srcH.coerceAtLeast(1)
        return if (safeW >= safeH) {
            val outW = longEdge
            val outH = (longEdge * safeH.toFloat() / safeW.toFloat()).toInt().coerceAtLeast(1)
            outW to outH
        } else {
            val outH = longEdge
            val outW = (longEdge * safeW.toFloat() / safeH.toFloat()).toInt().coerceAtLeast(1)
            outW to outH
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
        emissivity: Float,
        showCenterCross: Boolean,
        includeScale: Boolean = true
    ): Bitmap {
        val (outW, outH) = computeAspectPreservingSize(frame.width, frame.height, longEdge = 1280)
        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        // 绘制严格等比放大后的热图
        val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(frame.bitmap, null, Rect(0, 0, outW, outH), imgPaint)

        // 右侧温标色条
        val barW = 28
        val barH = (outH * 0.62f).toInt()
        val barLeft = outW - barW - 28
        val barTop = (outH - barH) / 2

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        val bgPaint = Paint().apply {
            color = 0xAA000000.toInt()
        }

        // 温标上下限文字
        if (includeScale) {
            val barBmp = palette.createColorBarBitmap(barW, barH, vertical = true)
            canvas.drawBitmap(barBmp, barLeft.toFloat(), barTop.toFloat(), null)
            barBmp.recycle()
            canvas.drawText(PlanckRadiometry.formatTemp(frame.displayMaxC, unit), barLeft - 72f, barTop - 12f, textPaint)
            canvas.drawText(PlanckRadiometry.formatTemp(frame.displayMinC, unit), barLeft - 72f, barTop + barH + 34f, textPaint)
        }

        // 顶部状态条
        canvas.drawRect(0f, 0f, outW.toFloat(), 58f, bgPaint)
        val centerTemp = PlanckRadiometry.formatTemp(frame.stats.centerTempC, unit)
        val summary = "Max: ${PlanckRadiometry.formatTemp(frame.stats.maxTempC, unit)}   " +
            "Min: ${PlanckRadiometry.formatTemp(frame.stats.minTempC, unit)}   " +
            "Center: $centerTemp   " +
            "ε=${String.format(Locale.US, "%.2f", emissivity)}"
        canvas.drawText(summary, 24f, 39f, textPaint)

        // 最高温 / 最低温 / 中心点十字标记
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
        if (showCenterCross) drawCross(0.5f, 0.5f, Color.WHITE, centerTemp)

        // ROI 图形（点 / 线 / 框）与标注
        val roiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.YELLOW
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
        }
        val roiFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.YELLOW
            style = Paint.Style.FILL
        }
        rois.forEach { m ->
            textPaint.color = Color.YELLOW
            when (val shape = m.shape) {
                is RoiShape.Spot -> {
                    val sx = shape.nx * outW
                    val sy = shape.ny * outH
                    canvas.drawCircle(sx, sy, 8f, roiPaint)
                    canvas.drawCircle(sx, sy, 3f, roiFillPaint)
                    canvas.drawText(
                        "${shape.label}: ${PlanckRadiometry.formatTemp(m.maxTempC, unit)}",
                        sx + 14f,
                        sy - 10f,
                        textPaint
                    )
                }
                is RoiShape.Line -> {
                    val x1 = shape.nx1 * outW
                    val y1 = shape.ny1 * outH
                    val x2 = shape.nx2 * outW
                    val y2 = shape.ny2 * outH
                    canvas.drawLine(x1, y1, x2, y2, roiPaint)
                    canvas.drawCircle(x1, y1, 5f, roiFillPaint)
                    canvas.drawCircle(x2, y2, 5f, roiFillPaint)
                    val mx = m.maxNx * outW
                    val my = m.maxNy * outH
                    canvas.drawCircle(mx, my, 7f, roiPaint)
                    canvas.drawText(
                        "${shape.label}: Max ${PlanckRadiometry.formatTemp(m.maxTempC, unit)} / Min ${PlanckRadiometry.formatTemp(m.minTempC, unit)}",
                        ((x1 + x2) * 0.5f + 10f).coerceAtMost(outW - 280f),
                        ((y1 + y2) * 0.5f - 10f).coerceAtLeast(80f),
                        textPaint
                    )
                }
                is RoiShape.Rect -> {
                    val l = shape.left * outW
                    val t = shape.top * outH
                    val r = shape.right * outW
                    val b = shape.bottom * outH
                    canvas.drawRect(l, t, r, b, roiPaint)
                    canvas.drawText(
                        "${shape.label}: Max ${PlanckRadiometry.formatTemp(m.maxTempC, unit)} / Avg ${PlanckRadiometry.formatTemp(m.avgTempC, unit)}",
                        l.coerceAtMost(outW - 300f),
                        (t - 10f).coerceAtLeast(80f),
                        textPaint
                    )
                }
            }
        }

        return result
    }
}
