package com.zbit.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zbit.app.model.Emotion
import com.zbit.app.model.ZBitUiState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val BgDeep = Color(0xFF040A10)
private val HudGrid = Color(0x1638F6FF)
private val HudAccent = Color(0x6638F6FF)
private val CyanCore = Color(0xFF66F7FF)
private val CyanGlow = Color(0x4400E5FF)

@Composable
fun ZBitFaceScreen(
    state: ZBitUiState,
    onPetting: () -> Unit,
    onTapInterrupt: () -> Unit
) {
    var blinkProgress by remember { mutableFloatStateOf(0f) }
    var animClockMs by remember { mutableLongStateOf(0L) }

    // Reloj suave para ondas de boca y espirales
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            animClockMs = System.currentTimeMillis() - start
            delay(16L)
        }
    }

    // Parpadeo natural aleatorio
    LaunchedEffect(state.emotion) {
        while (true) {
            delay(Random.nextLong(2400L, 5400L))
            if (state.emotion == Emotion.NEUTRAL || state.emotion == Emotion.LISTENING || state.emotion == Emotion.THINKING) {
                blinkProgress = 1f
                delay(120L)
                blinkProgress = 0f
            }
        }
    }

    val smoothGazeX by animateFloatAsState(
        targetValue = state.gazeX,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "gazeX"
    )
    val smoothGazeY by animateFloatAsState(
        targetValue = state.gazeY,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "gazeY"
    )
    val smoothMouth by animateFloatAsState(
        targetValue = state.mouthOpenness,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "mouth"
    )
    val smoothBlink by animateFloatAsState(
        targetValue = blinkProgress,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "blink"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTapInterrupt() })
            }
            .pointerInput(Unit) {
                var accumDrag = 0f
                detectHorizontalDragGestures(
                    onDragEnd = { accumDrag = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        if (change.position.y < size.height * 0.35f) {
                            accumDrag += abs(dragAmount)
                            if (accumDrag > 140f) {
                                accumDrag = 0f
                                onPetting()
                            }
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawHudBackground(state.batteryLevel)

            val cx = size.width / 2f
            val eyeY = size.height * 0.42f + smoothGazeY * 26f
            val eyeSpacing = size.width * 0.22f
            val gazeShiftX = smoothGazeX * 34f

            // Ojo izquierdo
            drawZBitEye(
                center = Offset(cx - eyeSpacing + gazeShiftX, eyeY),
                isLeft = true,
                emotion = state.emotion,
                blink = smoothBlink,
                gazeX = smoothGazeX,
                gazeY = smoothGazeY,
                clockMs = animClockMs
            )

            // Ojo derecho (guiña en WINK)
            drawZBitEye(
                center = Offset(cx + eyeSpacing + gazeShiftX, eyeY),
                isLeft = false,
                emotion = state.emotion,
                blink = smoothBlink,
                gazeX = smoothGazeX,
                gazeY = smoothGazeY,
                clockMs = animClockMs
            )

            // Sonrojo estilo Z-BIT (líneas diagonales cian bajo los ojos)
            if (state.emotion == Emotion.WINK || state.emotion == Emotion.HAPPY || state.emotion == Emotion.NEUTRAL) {
                drawBlush(Offset(cx - eyeSpacing * 1.15f + gazeShiftX * 0.5f, eyeY + 84f))
                drawBlush(Offset(cx + eyeSpacing * 1.15f + gazeShiftX * 0.5f, eyeY + 84f))
            }

            // Boca dinámica sincronizada a RMS
            drawZBitMouth(
                center = Offset(cx + gazeShiftX * 0.35f, size.height * 0.59f + smoothGazeY * 12f),
                openness = smoothMouth,
                emotion = state.emotion,
                clockMs = animClockMs
            )
        }

        // Pie de HUD estilo Z-BIT // CORE-OS v1.4
        Text(
            text = "Z-BIT // ${state.statusLabel}",
            color = Color(0xAA7CEEFF),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
        )
    }
}

private fun DrawScope.drawHudBackground(batteryLevel: Int) {
    // Grilla táctica sutil
    val step = size.width / 7f
    var x = step
    while (x < size.width) {
        drawLine(HudGrid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5f)
        x += step
    }
    var y = step
    while (y < size.height) {
        drawLine(HudGrid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5f)
        y += step
    }

    // Marco HUD superior e inferior
    val pad = 34f
    val hudPath = Path().apply {
        moveTo(pad, pad + 36f)
        lineTo(pad, pad)
        lineTo(size.width - pad, pad)
        lineTo(size.width - pad, pad + 36f)
    }
    drawPath(hudPath, HudAccent, style = Stroke(width = 2.5f))

    // Barras de señal arriba a la izquierda
    for (i in 0..3) {
        val barH = 10f + i * 6f
        drawRect(
            color = CyanCore.copy(alpha = 0.75f),
            topLeft = Offset(pad + 18f + i * 11f, pad + 32f - barH),
            size = Size(6f, barH)
        )
    }

    // Ícono de batería arriba a la derecha
    val batW = 46f
    val batH = 20f
    val batX = size.width - pad - batW - 18f
    val batY = pad + 14f
    drawRoundRect(
        color = HudAccent,
        topLeft = Offset(batX, batY),
        size = Size(batW, batH),
        cornerRadius = CornerRadius(4f, 4f),
        style = Stroke(width = 2.5f)
    )
    drawRect(
        color = CyanCore.copy(alpha = 0.75f),
        topLeft = Offset(batX + 4f, batY + 4f),
        size = Size((batW - 8f) * (batteryLevel / 100f), batH - 8f)
    )
}

private fun DrawScope.drawZBitEye(
    center: Offset,
    isLeft: Boolean,
    emotion: Emotion,
    blink: Float,
    gazeX: Float,
    gazeY: Float,
    clockMs: Long
) {
    // Ceja expresiva arriba del ojo
    val browY = center.y - 84f
    val browTilt = when (emotion) {
        Emotion.ANGRY -> if (isLeft) 22f else -22f
        Emotion.SURPRISED -> -16f
        Emotion.WINK -> if (!isLeft) 16f else -10f
        else -> 0f
    }
    val browPath = Path().apply {
        moveTo(center.x - 54f, browY + (if (isLeft) -browTilt * 0.4f else browTilt * 0.4f))
        quadraticBezierTo(center.x, browY - 22f, center.x + 54f, browY + (if (isLeft) browTilt * 0.4f else -browTilt * 0.4f))
    }
    drawPath(browPath, CyanGlow, style = Stroke(width = 18f, cap = StrokeCap.Round))
    drawPath(browPath, CyanCore, style = Stroke(width = 9f, cap = StrokeCap.Round))

    // Ojo guiñado (derecho en WINK) o feliz cerrado
    if ((!isLeft && emotion == Emotion.WINK) || emotion == Emotion.HAPPY) {
        val winkPath = Path().apply {
            moveTo(center.x - 46f, center.y + 8f)
            quadraticBezierTo(center.x, center.y - 34f, center.x + 46f, center.y + 8f)
        }
        drawPath(winkPath, CyanGlow, style = Stroke(width = 24f, cap = StrokeCap.Round))
        drawPath(winkPath, CyanCore, style = Stroke(width = 12f, cap = StrokeCap.Round))
        return
    }

    if (emotion == Emotion.SLEEPY) {
        drawLine(CyanGlow, Offset(center.x - 48f, center.y), Offset(center.x + 48f, center.y), 20f, StrokeCap.Round)
        drawLine(CyanCore, Offset(center.x - 48f, center.y), Offset(center.x + 48f, center.y), 10f, StrokeCap.Round)
        return
    }

    if (emotion == Emotion.DIZZY) {
        val angle = (clockMs * 0.01f) * (if (isLeft) 1f else -1f)
        drawArc(
            color = CyanCore,
            startAngle = (angle * 180f / PI).toFloat(),
            sweepAngle = 250f,
            useCenter = false,
            topLeft = Offset(center.x - 42f, center.y - 42f),
            size = Size(84f, 84f),
            style = Stroke(width = 11f, cap = StrokeCap.Round)
        )
        return
    }

    // Ojo abierto estilo Z-BIT con halo + iris + pupila
    val eyeW = if (emotion == Emotion.SURPRISED) 118f else 108f
    val baseH = if (emotion == Emotion.SURPRISED) 132f else 112f
    val eyeH = (baseH * (1f - blink)).coerceAtLeast(12f)

    // Halo
    drawCircle(
        brush = Brush.radialGradient(listOf(CyanGlow, Color.Transparent), center, eyeW),
        radius = eyeW,
        center = center
    )

    // Contorno luminoso del ojo
    drawRoundRect(
        color = CyanCore,
        topLeft = Offset(center.x - eyeW / 2f, center.y - eyeH / 2f),
        size = Size(eyeW, eyeH),
        cornerRadius = CornerRadius(42f, 42f)
    )

    // Pupila oscura desplazada según mirada (solo si no está parpadeando)
    if (eyeH > 38f) {
        val pupilCenter = Offset(center.x + gazeX * 14f, center.y + gazeY * 12f)
        drawCircle(
            color = BgDeep,
            radius = 28f,
            center = pupilCenter
        )
        // Brillo especular
        drawCircle(
            color = Color.White.copy(alpha = 0.9f),
            radius = 9f,
            center = Offset(pupilCenter.x + 12f, pupilCenter.y - 12f)
        )
    }
}

private fun DrawScope.drawBlush(center: Offset) {
    for (i in -2..2) {
        val dx = i * 10f
        drawLine(
            color = CyanCore.copy(alpha = 0.28f),
            start = Offset(center.x + dx - 4f, center.y + 10f),
            end = Offset(center.x + dx + 6f, center.y - 10f),
            strokeWidth = 3.5f,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawZBitMouth(
    center: Offset,
    openness: Float,
    emotion: Emotion,
    clockMs: Long
) {
    if (openness < 0.06f) {
        // Boca en reposo
        val path = Path()
        when (emotion) {
            Emotion.ANGRY -> {
                path.moveTo(center.x - 44f, center.y + 16f)
                path.quadraticBezierTo(center.x, center.y - 18f, center.x + 44f, center.y + 16f)
            }
            Emotion.SURPRISED -> {
                drawCircle(CyanGlow, 28f, center, style = Stroke(width = 16f))
                drawCircle(CyanCore, 22f, center, style = Stroke(width = 8f))
                return
            }
            Emotion.THINKING -> {
                path.moveTo(center.x - 36f, center.y + 4f)
                path.quadraticBezierTo(center.x, center.y - 8f, center.x + 36f, center.y + 8f)
            }
            else -> {
                // Sonrisa luminosa estilo Z-BIT
                path.moveTo(center.x - 54f, center.y - 4f)
                path.quadraticBezierTo(center.x, center.y + 38f, center.x + 54f, center.y - 4f)
            }
        }
        drawPath(path, CyanGlow, style = Stroke(width = 22f, cap = StrokeCap.Round))
        drawPath(path, CyanCore, style = Stroke(width = 10f, cap = StrokeCap.Round))
    } else {
        // Boca abierta sincronizada con onda de voz
        val width = 110f + openness * 44f
        val height = 18f + openness * 76f
        val waveShift = sin(clockMs * 0.025f) * 6f * openness

        val mouthPath = Path().apply {
            moveTo(center.x - width / 2f, center.y)
            quadraticBezierTo(center.x, center.y - height * 0.45f + waveShift, center.x + width / 2f, center.y)
            quadraticBezierTo(center.x, center.y + height * 0.95f - waveShift, center.x - width / 2f, center.y)
            close()
        }
        drawPath(mouthPath, CyanCore.copy(alpha = 0.22f))
        drawPath(mouthPath, CyanGlow, style = Stroke(width = 16f, cap = StrokeCap.Round))
        drawPath(mouthPath, CyanCore, style = Stroke(width = 7f, cap = StrokeCap.Round))

        // Onda interna dentro de la boca
        val wavePath = Path()
        for (i in -3..3) {
            val px = center.x + i * (width / 8f)
            val amp = (1f - abs(i) / 4f) * height * 0.42f
            val py = center.y + cos(clockMs * 0.035f + i * 1.1f) * amp
            if (i == -3) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
        }
        drawPath(wavePath, CyanCore.copy(alpha = 0.85f), style = Stroke(width = 4.5f, cap = StrokeCap.Round))
    }
}
