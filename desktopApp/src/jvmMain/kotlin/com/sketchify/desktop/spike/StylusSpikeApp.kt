package com.sketchify.desktop.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sketchify.desktop.stylus.Win32PointerBridge
import com.sketchify.domain.model.StrokePoint
import com.sketchify.ink.input.StylusInputSource
import kotlinx.coroutines.delay
import java.util.Locale

private object MochaPalette {
    val Mantle = Color(0xFF181825)
    val Crust = Color(0xFF11111B)
    val Surface0 = Color(0xFF313244)
    val Surface1 = Color(0xFF45475A)
    val Text = Color(0xFFCDD6F4)
    val Subtext0 = Color(0xFFA6ADC8)
    val Mauve = Color(0xFFCBA6F7)
    val Peach = Color(0xFFFAB387)
    val Red = Color(0xFFF38BA8)
}

private class HudBoundsHolder {
    @Volatile
    var bottomPx: Float = 0f
}

fun main() = application {
    val hudBounds = remember { HudBoundsHolder() }
    val bridge = remember {
        Win32PointerBridge(consumePredicate = { _, clientYPx -> clientYPx > hudBounds.bottomPx })
    }
    var bridgeError by remember { mutableStateOf<String?>(null) }

    Window(
        onCloseRequest = {
            bridge.detach()
            exitApplication()
        },
        title = "Sketchify Stylus Spike",
        state = rememberWindowState(width = 1200.dp, height = 800.dp),
    ) {
        LaunchedEffect(window) {
            while (!window.isDisplayable) {
                delay(16L)
            }
            try {
                bridge.attach(window)
                bridgeError = null
            } catch (t: Throwable) {
                bridgeError = t.message ?: t::class.simpleName
            }
        }

        DisposableEffect(window) {
            onDispose {
                bridge.detach()
            }
        }

        StylusSpikeScreen(
            inputSource = bridge,
            onHudBottomChanged = { hudBounds.bottomPx = it },
            bridgeError = bridgeError,
        )
    }
}

@Composable
internal fun StylusSpikeScreen(
    inputSource: StylusInputSource,
    onHudBottomChanged: (Float) -> Unit,
    bridgeError: String? = null,
) {
    val spikeState = remember { StylusSpikeState() }
    var snapshot by remember { mutableStateOf(spikeState.snapshot()) }
    var canvasOriginPx by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(inputSource) {
        inputSource.samples.collect { batch ->
            spikeState.onSamples(batch)
            snapshot = spikeState.snapshot()
        }
    }

    LaunchedEffect(spikeState) {
        while (true) {
            delay(150L)
            val previousPps = snapshot.pps
            if (previousPps > 0) {
                spikeState.prune()
                val updated = spikeState.snapshot()
                if (updated.pps != previousPps) {
                    snapshot = updated
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MochaPalette.Mantle),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    canvasOriginPx = coords.boundsInWindow().topLeft
                },
        ) {
            drawDarkPaperGrid(spacingPx = 32f * density)
            for (stroke in snapshot.completedStrokes) {
                drawRawPressureStroke(stroke, canvasOriginPx, MochaPalette.Text)
            }
            drawRawPressureStroke(snapshot.activeStroke, canvasOriginPx, MochaPalette.Text)
        }

        StylusHudBar(
            snapshot = snapshot,
            bridgeError = bridgeError,
            onClear = {
                spikeState.clear()
                snapshot = spikeState.snapshot()
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    onHudBottomChanged(coords.boundsInWindow().bottom)
                },
        )
    }
}

@Composable
private fun StylusHudBar(
    snapshot: StylusSpikeSnapshot,
    bridgeError: String?,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pressureText = String.format(Locale.US, "%.3f", snapshot.pressure)
    Row(
        modifier = modifier
            .background(MochaPalette.Crust)
            .border(width = 1.dp, color = MochaPalette.Surface0)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HudBadge(
            text = "PPS: ${snapshot.pps}",
            accent = MochaPalette.Mauve,
            highlighted = snapshot.pps > 0,
        )
        HudBadge(
            text = "Pressure: $pressureText",
            accent = MochaPalette.Text,
            highlighted = snapshot.pressure > 0f,
        )
        HudBadge(
            text = "Barrel: ${if (snapshot.isBarrelPressed) "ON" else "OFF"}",
            accent = MochaPalette.Peach,
            highlighted = snapshot.isBarrelPressed,
        )
        HudBadge(
            text = "Eraser: ${if (snapshot.isEraserTip) "ON" else "OFF"}",
            accent = MochaPalette.Red,
            highlighted = snapshot.isEraserTip,
        )

        if (bridgeError != null) {
            HudBadge(
                text = "Bridge error: $bridgeError",
                accent = MochaPalette.Red,
                highlighted = true,
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MochaPalette.Surface1)
                .border(1.dp, MochaPalette.Surface0, RoundedCornerShape(6.dp))
                .clickable(onClick = onClear)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = "Clear",
                style = TextStyle(
                    color = MochaPalette.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                ),
            )
        }
    }
}

@Composable
private fun HudBadge(
    text: String,
    accent: Color,
    highlighted: Boolean,
) {
    val borderColor = if (highlighted) accent else MochaPalette.Surface0
    val textColor = if (highlighted) accent else MochaPalette.Subtext0
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MochaPalette.Mantle)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        BasicText(
            text = text,
            style = TextStyle(
                color = textColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
            ),
        )
    }
}

private fun DrawScope.drawDarkPaperGrid(spacingPx: Float) {
    if (spacingPx <= 0f) return
    var x = 0f
    while (x <= size.width) {
        drawLine(
            color = MochaPalette.Surface0,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = 1f,
        )
        x += spacingPx
    }
    var y = 0f
    while (y <= size.height) {
        drawLine(
            color = MochaPalette.Surface0,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1f,
        )
        y += spacingPx
    }
}

private fun DrawScope.drawRawPressureStroke(
    points: List<StrokePoint>,
    originPx: Offset,
    inkColor: Color,
) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        val pt = points[0]
        drawCircle(
            color = inkColor,
            radius = strokeWidthPx(pt.pressure) * 0.5f,
            center = Offset(pt.x - originPx.x, pt.y - originPx.y),
        )
        return
    }

    for (i in 0 until points.lastIndex) {
        val start = points[i]
        val end = points[i + 1]
        val width = strokeWidthPx((start.pressure + end.pressure) * 0.5f)
        drawLine(
            color = inkColor,
            start = Offset(start.x - originPx.x, start.y - originPx.y),
            end = Offset(end.x - originPx.x, end.y - originPx.y),
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
    }
}
