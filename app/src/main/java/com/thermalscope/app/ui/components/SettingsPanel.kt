package com.thermalscope.app.ui.components

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.thermalscope.app.ui.theme.ThermalSurface
import kotlin.math.roundToInt

// 面板整块可拖动时，连续触摸会在回弹动画期间抢走列表手势。
// 把手直接拖动面板，内容区只在从顶部起手下拉时联动面板。
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
private class SettingsScrollConnection(
    private val drag: AnchoredDraggableState<SheetValue>
) : NestedScrollConnection {
    var canDragSheet = false

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!canDragSheet || source != NestedScrollSource.UserInput) return Offset.Zero
        val delta = drag.dispatchRawDelta(available.y)
        // 反向上滑并开始滚动列表后，本次手势不再拖动面板。
        if (available.y < 0f && drag.requireOffset() == 0f) canDragSheet = false
        return Offset(0f, delta)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!canDragSheet || drag.requireOffset() == 0f) return Velocity.Zero
        drag.settle(available.y)
        return Velocity(0f, available.y)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPanel(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val density = LocalDensity.current
        val drag = remember(density) {
            AnchoredDraggableState(
                initialValue = SheetValue.Expanded,
                positionalThreshold = { with(density) { 56.dp.toPx() } },
                velocityThreshold = { with(density) { 125.dp.toPx() } },
                snapAnimationSpec = tween(220),
                decayAnimationSpec = exponentialDecay()
            )
        }
        LaunchedEffect(drag.settledValue) {
            if (drag.settledValue == SheetValue.Hidden) onDismiss()
        }
        val scrollState = rememberScrollState()
        val connection = remember(drag) { SettingsScrollConnection(drag) }
        Surface(
            modifier = Modifier
                .widthIn(max = BottomSheetDefaults.SheetMaxWidth)
                .fillMaxSize()
                .onSizeChanged { size ->
                    drag.updateAnchors(DraggableAnchors {
                        SheetValue.Expanded at 0f
                        SheetValue.Hidden at size.height.toFloat()
                    })
                }
                .offset { IntOffset(0, drag.requireOffset().roundToInt()) },
            shape = BottomSheetDefaults.ExpandedShape,
            color = ThermalSurface
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .anchoredDraggable(drag, Orientation.Vertical)
                        .semantics(mergeDescendants = true) {
                            dismiss {
                                onDismiss()
                                true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    BottomSheetDefaults.DragHandle()
                }
                Box(
                    Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                        .pointerInput(scrollState, connection) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                connection.canDragSheet = !scrollState.canScrollBackward
                            }
                        }
                        .nestedScroll(connection)
                        .verticalScroll(scrollState)
                ) {
                    content()
                }
            }
        }
    }
}
