package com.zbit.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zbit.app.model.Emotion
import com.zbit.app.model.ZBitUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val BgDeep = Color(0xFF040A10)
private val HudSurface = Color(0xFF08141E)
private val HudGrid = Color(0x1638F6FF)
private val HudAccent = Color(0x6638F6FF)
private val CyanCore = Color(0xFF66F7FF)
private val CyanGlow = Color(0x4400E5FF)

private const val HIDDEN_MENU_HOLD_MS = 3000L

@Composable
fun ZBitFaceScreen(
    state: ZBitUiState,
    onPetting: () -> Unit,
    onTapInterrupt: () -> Unit,
    onOpenConfig: () -> Unit,
    onSaveConfig: (apiKey: String, model: String) -> Unit,
    onClearApiKey: () -> Unit,
    onDismissConfig: () -> Unit,
    onDismissInfoWindow: () -> Unit = {}
) {
    var blinkProgress by remember { mutableFloatStateOf(0f) }
    var animClockMs by remember { mutableLongStateOf(0L) }
    val currentOnPetting by rememberUpdatedState(onPetting)
    val currentOnTapInterrupt by rememberUpdatedState(onTapInterrupt)
    val currentOnOpenConfig by rememberUpdatedState(onOpenConfig)
    val haptic = LocalHapticFeedback.current
    val gestureScope = rememberCoroutineScope()

    // Reloj sincronizado a VSync (60 FPS fluidos en Moto G8)
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) {
            withFrameMillis { frameTimeMs ->
                animClockMs = frameTimeMs - start
            }
        }
    }

    // Parpadeo natural aleatorio (2.5 a 5.5 s)
    LaunchedEffect(state.emotion) {
        while (true) {
            delay(Random.nextLong(2500L, 5500L))
            if (state.emotion == Emotion.NEUTRAL || state.emotion == Emotion.HAPPY || state.emotion == Emotion.LISTENING || state.emotion == Emotion.THINKING) {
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
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTime = System.currentTimeMillis()
                    val startPos = down.position
                    var totalHorizDrag = 0f
                    var pettingTriggered = false
                    var movedTooMuch = false
                    var lastX = startPos.x

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            // Se soltó el dedo: si fue toque corto (no caricia, arrastre ni hold de menú oculto)
                            val heldMs = System.currentTimeMillis() - downTime
                            if (!pettingTriggered && !movedTooMuch && heldMs < 1200L) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnTapInterrupt()
                            }
                            break
                        }
                        val dx = change.position.x - lastX
                        lastX = change.position.x
                        if (startPos.y < size.height * 0.35f) {
                            totalHorizDrag += abs(dx)
                            if (totalHorizDrag > 140f && !pettingTriggered) {
                                pettingTriggered = true
                                currentOnPetting()
                            }
                        }
                        if ((change.position - startPos).getDistance() > 48f) {
                            movedTooMuch = true
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawHudBackground(state.batteryLevel)

            val cx = size.width / 2f
            val eyeY = size.height * 0.42f + smoothGazeY * (size.height * 0.032f)
            val eyeSpacing = size.width * 0.22f
            // Rango de seguimiento amplio (~11.5% del ancho en pantalla HD+ vertical)
            val gazeShiftX = smoothGazeX * (size.width * 0.115f)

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
                drawBlush(Offset(cx - eyeSpacing * 1.15f + gazeShiftX * 0.65f, eyeY + 84f))
                drawBlush(Offset(cx + eyeSpacing * 1.15f + gazeShiftX * 0.65f, eyeY + 84f))
            }

            // Boca dinámica sincronizada a RMS
            drawZBitMouth(
                center = Offset(cx + gazeShiftX * 0.35f, size.height * 0.59f + smoothGazeY * 14f),
                openness = smoothMouth,
                emotion = state.emotion,
                clockMs = animClockMs
            )
        }

        // Zona oculta sobre el ícono de batería (mantener 3 segundos para abrir menú BYOK)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(width = 112.dp, height = 84.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val holdJob = gestureScope.launch {
                            delay(HIDDEN_MENU_HOLD_MS)
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnOpenConfig()
                        }
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            holdJob.cancel()
                        }
                    }
                }
        )

        // Ventanita HUD opcional controlada por la IA (se muestra solo cuando aporta valor visual)
        AnimatedVisibility(
            visible = state.infoWindowContent.isNotBlank() || state.infoWindowImage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp)
                .padding(bottom = 112.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HudSurface.copy(alpha = 0.93f), RoundedCornerShape(10.dp))
                    .border(1.2.dp, CyanCore.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
                    .clickable { onDismissInfoWindow() }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.infoWindowTitle.ifBlank { "INFO" }.uppercase(),
                        color = CyanCore,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "×",
                        color = Color(0xCC7CEEFF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                state.infoWindowImage?.let { bmp ->
                    val imgBitmap = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        bitmap = imgBitmap,
                        contentDescription = state.infoWindowTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, HudAccent, RoundedCornerShape(6.dp))
                    )
                }
                if (state.infoWindowContent.isNotBlank()) {
                    Text(
                        text = state.infoWindowContent,
                        color = Color(0xFFE0FDFF),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        }

        // Burbuja temporal con lo que entendió Whisper y a dónde se envió
        AnimatedVisibility(
            visible = state.lastTranscript.isNotBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 22.dp)
                .padding(bottom = 52.dp)
        ) {
            Column(
                modifier = Modifier
                    .background(HudSurface.copy(alpha = 0.88f), RoundedCornerShape(12.dp))
                    .border(1.dp, HudAccent, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (state.lastTranscriptRoute.isNotBlank()) {
                    Text(
                        text = state.lastTranscriptRoute,
                        color = CyanCore.copy(alpha = 0.85f),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    text = "“${state.lastTranscript}”",
                    color = Color(0xFFD6FCFF),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Telemetría en vivo arriba a la izquierda: cámara frontal, mirada, labios, toque, golpe y mic
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 18.dp, top = 42.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "ACT: ${state.lastTriggerLabel} | ${if (state.isAttentionActive) "ESCUCHANDO" else "ESPERA"}",
                color = if (state.isAttentionActive) CyanCore else Color(0x997CEEFF),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            val mirTag = if (state.lookingAtScreen) "SI" else "NO"
            val labTag = if (state.lipsMoving) "SI" else "NO"
            Text(
                text = "CAM:${state.cameraStatus} MIR:$mirTag LAB:$labTag",
                color = if (state.lookingAtScreen) CyanCore.copy(alpha = 0.9f) else Color(0x997CEEFF),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "TOQ:${state.tapCount} GOL:${state.shakeCount} CAR:${state.faceEventCount} MIC:${"%.2f".format(state.micLevel)}",
                color = Color(0x997CEEFF),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        // Pie de HUD minimalista monoespaciado
        val faceTag = if (state.faceLocked) "LOCK" else "SCAN"
        val listenTag = if (state.isAttentionActive) "ACTIVO" else "ESPERA"
        Text(
            text = "Z-BIT // ${state.motorLabel} · ${state.modeLabel} · $listenTag · FACE: $faceTag",
            color = if (state.isAttentionActive) CyanCore else Color(0xAA7CEEFF),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
        )

        if (state.showApiKeyDialog) {
            ZBitApiKeyDialog(
                initialApiKey = state.storedApiKey,
                initialModel = state.geminiModel,
                currentMode = state.modeLabel,
                onSave = onSaveConfig,
                onClearKey = onClearApiKey,
                onDismiss = onDismissConfig
            )
        }
    }
}

@Composable
private fun ZBitApiKeyDialog(
    initialApiKey: String,
    initialModel: String,
    currentMode: String,
    onSave: (apiKey: String, model: String) -> Unit,
    onClearKey: () -> Unit,
    onDismiss: () -> Unit
) {
    var apiKeyInput by remember(initialApiKey) { mutableStateOf(initialApiKey) }
    var modelInput by remember(initialModel) { mutableStateOf(initialModel) }
    var showKey by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = CyanCore,
        unfocusedBorderColor = HudAccent,
        focusedTextColor = CyanCore,
        unfocusedTextColor = Color(0xFFD6FCFF),
        cursorColor = CyanCore,
        focusedLabelColor = CyanCore,
        unfocusedLabelColor = Color(0x997CEEFF),
        focusedContainerColor = HudSurface,
        unfocusedContainerColor = HudSurface
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .border(1.5.dp, CyanCore.copy(alpha = 0.85f), RoundedCornerShape(10.dp)),
            shape = RoundedCornerShape(10.dp),
            color = BgDeep
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "CONFIG // GEMINI API",
                        color = CyanCore,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = currentMode,
                        color = if (currentMode == "ONLINE") CyanCore else Color(0x997CEEFF),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Text(
                    text = "Pegá tu clave gratuita de Google AI Studio. Se guarda cifrada en este dispositivo.",
                    color = Color(0xB37CEEFF),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = {
                        Text(
                            text = "GEMINI_API_KEY",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    visualTransformation = if (showKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(
                                text = if (showKey) "OCULTAR" else "VER",
                                color = CyanCore,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = modelInput,
                    onValueChange = { modelInput = it },
                    label = {
                        Text(
                            text = "MODELO GEMINI",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = { onSave(apiKeyInput, modelInput) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanCore,
                        contentColor = BgDeep
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Guardar",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                OutlinedButton(
                    onClick = onClearKey,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF8A8A)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xAAFF6B6B)),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Borrar clave (Modo Offline)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = "Cancelar",
                        color = Color(0xCC7CEEFF),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }
        }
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
    val clampedBattery = batteryLevel.coerceIn(0, 100)
    val batW = 46f
    val batH = 20f
    val batX = size.width - pad - batW - 22f
    val batY = pad + 14f
    drawRoundRect(
        color = HudAccent,
        topLeft = Offset(batX, batY),
        size = Size(batW, batH),
        cornerRadius = CornerRadius(4f, 4f),
        style = Stroke(width = 2.5f)
    )
    // Terminal positivo de la batería
    drawRect(
        color = HudAccent,
        topLeft = Offset(batX + batW + 2f, batY + 6f),
        size = Size(4f, 8f)
    )
    drawRect(
        color = if (clampedBattery <= 15) Color(0xFFFF6B6B) else CyanCore.copy(alpha = 0.78f),
        topLeft = Offset(batX + 4f, batY + 4f),
        size = Size((batW - 8f) * (clampedBattery / 100f), batH - 8f)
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
    val browY = when (emotion) {
        Emotion.SURPRISED -> center.y - 98f
        Emotion.THINKING -> center.y - (if (isLeft) 78f else 96f)
        Emotion.ANGRY -> center.y - 72f
        Emotion.SLEEPY -> center.y - 68f
        else -> center.y - 84f
    }
    val browTilt = when (emotion) {
        Emotion.ANGRY -> if (isLeft) 28f else -28f
        Emotion.SURPRISED -> -12f
        Emotion.WINK -> if (!isLeft) 16f else -10f
        Emotion.THINKING -> if (isLeft) 10f else -14f
        else -> 0f
    }
    val browPath = Path().apply {
        moveTo(center.x - 54f, browY + (if (isLeft) -browTilt * 0.4f else browTilt * 0.4f))
        quadraticBezierTo(center.x, browY - 22f, center.x + 54f, browY + (if (isLeft) browTilt * 0.4f else -browTilt * 0.4f))
    }
    drawPath(browPath, CyanGlow, style = Stroke(width = 18f, cap = StrokeCap.Round))
    drawPath(browPath, CyanCore, style = Stroke(width = 9f, cap = StrokeCap.Round))

    // Solo ojo derecho guiñado en WINK (HAPPY ahora mantiene ojos abiertos y expresivos)
    if (!isLeft && emotion == Emotion.WINK) {
        val winkPath = Path().apply {
            moveTo(center.x - 46f, center.y + 8f)
            quadraticBezierTo(center.x, center.y - 34f, center.x + 46f, center.y + 8f)
        }
        drawPath(winkPath, CyanGlow, style = Stroke(width = 24f, cap = StrokeCap.Round))
        drawPath(winkPath, CyanCore, style = Stroke(width = 12f, cap = StrokeCap.Round))
        return
    }

    if (emotion == Emotion.SLEEPY) {
        val breathe = sin(clockMs * 0.0025f) * 3f
        val sleepPath = Path().apply {
            moveTo(center.x - 48f, center.y + breathe)
            quadraticBezierTo(center.x, center.y + 12f + breathe, center.x + 48f, center.y + breathe)
        }
        drawPath(sleepPath, CyanGlow, style = Stroke(width = 20f, cap = StrokeCap.Round))
        drawPath(sleepPath, CyanCore, style = Stroke(width = 10f, cap = StrokeCap.Round))
        return
    }

    if (emotion == Emotion.DIZZY) {
        val angle = (clockMs * 0.01f) * (if (isLeft) 1f else -1f)
        drawArc(
            color = CyanGlow,
            startAngle = (angle * 180f / PI).toFloat(),
            sweepAngle = 250f,
            useCenter = false,
            topLeft = Offset(center.x - 42f, center.y - 42f),
            size = Size(84f, 84f),
            style = Stroke(width = 20f, cap = StrokeCap.Round)
        )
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
    val eyeW = when (emotion) {
        Emotion.SURPRISED -> 118f
        Emotion.HAPPY -> 114f
        Emotion.LISTENING -> 114f
        else -> 108f
    }
    val baseH = when (emotion) {
        Emotion.SURPRISED -> 134f
        Emotion.ANGRY -> 88f
        Emotion.HAPPY -> 104f
        Emotion.LISTENING -> 118f
        else -> 112f
    }
    val eyeH = (baseH * (1f - blink)).coerceAtLeast(12f)
    val haloPulse = if (emotion == Emotion.LISTENING) 1f + sin(clockMs * 0.008f) * 0.14f else 1f

    // Halo optimizado (círculos translúcidos sin alojar Brush en cada frame)
    drawCircle(
        color = CyanGlow.copy(alpha = 0.14f),
        radius = eyeW * 0.96f * haloPulse,
        center = center
    )
    drawCircle(
        color = CyanGlow.copy(alpha = 0.24f),
        radius = eyeW * 0.74f * haloPulse,
        center = center
    )

    // Contorno luminoso del ojo
    drawRoundRect(
        color = CyanCore,
        topLeft = Offset(center.x - eyeW / 2f, center.y - eyeH / 2f),
        size = Size(eyeW, eyeH),
        cornerRadius = CornerRadius(42f, 42f)
    )

    // Pupila oscura desplazada según mirada (~26 px horizontal mínimo requerido)
    if (eyeH > 38f) {
        val thinkShiftX = if (emotion == Emotion.THINKING) 10f else 0f
        val thinkShiftY = if (emotion == Emotion.THINKING) -12f else 0f
        val rawPx = (gazeX * 26f + thinkShiftX).coerceIn(-eyeW * 0.24f, eyeW * 0.24f)
        val rawPy = (gazeY * 20f + thinkShiftY).coerceIn(-eyeH * 0.22f, eyeH * 0.22f)
        val pupilCenter = Offset(center.x + rawPx, center.y + rawPy)
        drawCircle(
            color = BgDeep,
            radius = if (emotion == Emotion.SURPRISED) 22f else 28f,
            center = pupilCenter
        )
        // Brillo especular
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = 9f,
            center = Offset(pupilCenter.x + 11f, pupilCenter.y - 11f)
        )
        // Destello alegre extra cuando está feliz (ojos bien abiertos y vivos)
        if (emotion == Emotion.HAPPY) {
            drawCircle(
                color = Color.White.copy(alpha = 0.7f),
                radius = 4.5f,
                center = Offset(pupilCenter.x - 10f, pupilCenter.y + 9f)
            )
        }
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
