package com.thermalscope.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.thermalscope.app.thermal.FusionAlignment
import com.thermalscope.app.thermal.FusionRenderer
import androidx.compose.ui.unit.sp
import com.thermalscope.app.R
import com.thermalscope.app.protocol.PlanckRadiometry
import com.thermalscope.app.thermal.RenderedThermalFrame
import com.thermalscope.app.thermal.RoiMeasurement
import com.thermalscope.app.thermal.RoiShape
import com.thermalscope.app.thermal.RoiToolMode
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import com.thermalscope.app.ui.str
import com.thermalscope.app.ui.theme.ThermalCyan
import com.thermalscope.app.ui.theme.ThermalHotRed
import com.thermalscope.app.ui.theme.ThermalTextPrimary
import com.thermalscope.app.ui.theme.ThermalTextSecondary

/**
 * 极简相机版热成像取景器：
 * 大圆角沉浸画幅 + 右侧悬浮白底温标条 + 底部悬浮「高/中/低」温度胶囊 + 触摸 ROI 标注
 */
@Composable
fun ThermalCanvasView(
    frame: RenderedThermalFrame,
    palette: ThermalPalette,
    unit: TemperatureUnit,
    showMaxMinTrace: Boolean,
    showCenterCross: Boolean,
    showTempOverlayChrome: Boolean = true,
    roiToolMode: RoiToolMode,
    roiMeasurements: List<RoiMeasurement>,
    onAddSpot: (Float, Float) -> Unit,
    onAddLine: (Float, Float, Float, Float) -> Unit,
    onAddRect: (Float, Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    visibleFrame: Bitmap? = null,
    thermalOpacity: Float = 0.55f,
    fusionAlignment: FusionAlignment = FusionAlignment(),
    onCalibrateFusion: ((FusionAlignment) -> Unit)? = null
) {
    val aspect = (frame.width.toFloat() / frame.height.toFloat()).coerceIn(0.45f, 2.2f)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    val currentAlignment by rememberUpdatedState(fusionAlignment)
    val updateAlignment by rememberUpdatedState(onCalibrateFusion)

    Box(
        modifier = modifier
            .fillMaxSize()
            .shadow(12.dp, RoundedCornerShape(26.dp), ambientColor = Color(0x1F0F172A), spotColor = Color(0x1F0F172A))
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0xFF0A0C12)),
        contentAlignment = Alignment.Center
    ) {
        // 保持精确探测器比例的热图交互画布
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .onSizeChanged { canvasSize = it }
                .pointerInput(roiToolMode, canvasSize) {
                    if (roiToolMode == RoiToolMode.SPOT) {
                        detectTapGestures { offset ->
                            if (canvasSize.width > 0 && canvasSize.height > 0) {
                                onAddSpot(
                                    (offset.x / canvasSize.width).coerceIn(0f, 1f),
                                    (offset.y / canvasSize.height).coerceIn(0f, 1f)
                                )
                            }
                        }
                    }
                }
                .pointerInput(roiToolMode, canvasSize) {
                    if (roiToolMode == RoiToolMode.LINE || roiToolMode == RoiToolMode.RECT) {
                        detectDragGestures(
                            onDragStart = { start ->
                                dragStart = start
                                dragEnd = start
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragEnd = change.position
                            },
                            onDragEnd = {
                                val s = dragStart
                                val e = dragEnd
                                if (s != null && e != null && canvasSize.width > 0 && canvasSize.height > 0) {
                                    val x1 = (s.x / canvasSize.width).coerceIn(0f, 1f)
                                    val y1 = (s.y / canvasSize.height).coerceIn(0f, 1f)
                                    val x2 = (e.x / canvasSize.width).coerceIn(0f, 1f)
                                    val y2 = (e.y / canvasSize.height).coerceIn(0f, 1f)
                                    if (roiToolMode == RoiToolMode.LINE) {
                                        onAddLine(x1, y1, x2, y2)
                                    } else {
                                        onAddRect(x1, y1, x2, y2)
                                    }
                                }
                                dragStart = null
                                dragEnd = null
                            },
                            onDragCancel = {
                                dragStart = null
                                dragEnd = null
                            }
                        )
                    }
                }
        ) {
            if (visibleFrame != null) {
                val renderer = remember { FusionRenderer() }
                val calibrating = onCalibrateFusion != null
                val gestureModifier = if (calibrating) {
                    Modifier.testTag("fusion_calibration").pointerInput(Unit) {
                        var alignment = currentAlignment
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            alignment = alignment.moveThermal(
                                centroid.x / size.width, centroid.y / size.height,
                                pan.x / size.width, pan.y / size.height, zoom
                            )
                            updateAlignment?.invoke(alignment)
                        }
                    }
                } else Modifier.testTag("fusion_preview")
                Canvas(Modifier.fillMaxSize().then(gestureModifier)) {
                    drawIntoCanvas { canvas ->
                        renderer.draw(
                            canvas.nativeCanvas, size.width, size.height,
                            frame.bitmap, visibleFrame, fusionAlignment, thermalOpacity, calibrating
                        )
                    }
                }
            } else {
                Image(
                    bitmap = frame.bitmap.asImageBitmap(),
                    contentDescription = "实时热成像画面",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                if (showCenterCross) {
                    val cx = w / 2f
                    val cy = h / 2f
                    val r = 13f
                    val gap = 4f
                    drawLine(Color.White.copy(alpha = 0.88f), Offset(cx - r, cy), Offset(cx - gap, cy), 2f)
                    drawLine(Color.White.copy(alpha = 0.88f), Offset(cx + gap, cy), Offset(cx + r, cy), 2f)
                    drawLine(Color.White.copy(alpha = 0.88f), Offset(cx, cy - r), Offset(cx, cy - gap), 2f)
                    drawLine(Color.White.copy(alpha = 0.88f), Offset(cx, cy + gap), Offset(cx, cy + r), 2f)
                }

                if (showMaxMinTrace) {
                    drawPinDot(frame.stats.maxNx * w, frame.stats.maxNy * h, ThermalHotRed)
                    drawPinDot(frame.stats.minNx * w, frame.stats.minNy * h, ThermalCyan)
                }

                roiMeasurements.forEach { m ->
                    when (val shape = m.shape) {
                        is RoiShape.Spot -> {
                            drawPinDot(shape.nx * w, shape.ny * h, Color(0xFFFFD60A))
                        }
                        is RoiShape.Line -> {
                            drawLine(
                                color = Color(0xFFFFD60A),
                                start = Offset(shape.nx1 * w, shape.ny1 * h),
                                end = Offset(shape.nx2 * w, shape.ny2 * h),
                                strokeWidth = 3f
                            )
                            drawCircle(Color.White, 5f, Offset(shape.nx1 * w, shape.ny1 * h))
                            drawCircle(Color.White, 5f, Offset(shape.nx2 * w, shape.ny2 * h))
                        }
                        is RoiShape.Rect -> {
                            val left = shape.left * w
                            val top = shape.top * h
                            val rw = (shape.right - shape.left) * w
                            val rh = (shape.bottom - shape.top) * h
                            drawRect(
                                color = Color(0xFFFFD60A),
                                topLeft = Offset(left, top),
                                size = Size(rw, rh),
                                style = Stroke(width = 3f)
                            )
                        }
                    }
                }

                val s = dragStart
                val e = dragEnd
                if (s != null && e != null) {
                    if (roiToolMode == RoiToolMode.LINE) {
                        drawLine(Color.White, s, e, strokeWidth = 3f)
                    } else if (roiToolMode == RoiToolMode.RECT) {
                        val l = minOf(s.x, e.x)
                        val t = minOf(s.y, e.y)
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(l, t),
                            size = Size(kotlin.math.abs(e.x - s.x), kotlin.math.abs(e.y - s.y)),
                            style = Stroke(width = 3f)
                        )
                    }
                }
            }
        }

        if (showTempOverlayChrome) {
            // 右侧悬浮白色微透明细温标条
            val colorBarBmp = remember(palette) {
                palette.createColorBarBitmap(16, 200, vertical = true).asImageBitmap()
            }
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp)
                    .shadow(4.dp, RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.90f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = PlanckRadiometry.formatTemp(frame.displayMaxC, unit),
                    color = ThermalHotRed,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                Image(
                    bitmap = colorBarBmp,
                    contentDescription = "温标色条",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .width(8.dp)
                        .fillMaxHeight(0.36f)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    text = PlanckRadiometry.formatTemp(frame.displayMinC, unit),
                    color = ThermalCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // 视口底部悬浮「高 / 中 / 低」极简白色温度胶囊
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .shadow(6.dp, RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.93f))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                InlineTempItem(str(R.string.temp_high_short), PlanckRadiometry.formatTemp(frame.stats.maxTempC, unit), ThermalHotRed)
                InlineTempItem(str(R.string.temp_center_short), PlanckRadiometry.formatTemp(frame.stats.centerTempC, unit), ThermalTextPrimary)
                InlineTempItem(str(R.string.temp_low_short), PlanckRadiometry.formatTemp(frame.stats.minTempC, unit), ThermalCyan)
            }
        }
    }
}

@Composable
private fun InlineTempItem(label: String, value: String, color: Color) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(label, fontSize = 11.sp, color = ThermalTextSecondary, fontWeight = FontWeight.SemiBold)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = color)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPinDot(
    x: Float,
    y: Float,
    color: Color
) {
    drawCircle(Color.White.copy(alpha = 0.95f), 7f, Offset(x, y), style = Stroke(2.5f))
    drawCircle(color, 3.5f, Offset(x, y))
}
