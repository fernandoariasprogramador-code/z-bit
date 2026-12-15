package com.zbit.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zbit.app.audio.AudioPipeline
import com.zbit.app.audio.SherpaOnnxEngine
import com.zbit.app.brain.ApiKeyStore
import com.zbit.app.brain.CastCommand
import com.zbit.app.brain.GeminiClient
import com.zbit.app.brain.LocalRouter
import com.zbit.app.model.Emotion
import com.zbit.app.model.ZBitUiState
import com.zbit.app.net.ImageSearchClient
import com.zbit.app.net.LanCastManager
import com.zbit.app.net.YouTubeSearchClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.sqrt

class ZBitViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ZBitUiState())
    val uiState: StateFlow<ZBitUiState> = _uiState.asStateFlow()

    private val apiKeyStore = ApiKeyStore(application)
    private val localRouter = LocalRouter(application)
    private val geminiClient = GeminiClient(apiKeyStore)
    private val lanCastManager = LanCastManager(application)
    private val youTubeSearch = YouTubeSearchClient()
    private val imageSearch = ImageSearchClient()
    private val sherpaEngine = SherpaOnnxEngine(application)
    private var audioPipeline: AudioPipeline? = null
    private var latestFrameProvider: (() -> ByteArray?)? = null
    private var resetEmotionJob: Job? = null
    private var clearTranscriptJob: Job? = null
    private var clearInfoWindowJob: Job? = null
    private var attentionWindowJob: Job? = null
    private var wasFaceLocked = false

    init {
        val mode = currentModeLabel()
        val model = apiKeyStore.getModel()
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    batteryLevel = localRouter.getBatteryPercent(),
                    motorLabel = "INIT",
                    modeLabel = mode,
                    geminiModel = model,
                    statusLabel = "CARGANDO MOTOR DE VOZ..."
                )
            }
            val ready = sherpaEngine.initialize()
            _uiState.update {
                it.copy(
                    modelsReady = ready,
                    motorLabel = if (ready) "SHERPA" else "TTS",
                    modeLabel = currentModeLabel(),
                    statusLabel = if (ready) "CORE-OS v1.4 // SHERPA OK" else "CORE-OS v1.4 // MODO LIGERO"
                )
            }
        }
    }

    private fun currentModeLabel(): String =
        if (apiKeyStore.hasEffectiveApiKey()) "ONLINE" else "OFFLINE"

    fun openApiKeyDialog() {
        _uiState.update {
            it.copy(
                showApiKeyDialog = true,
                storedApiKey = apiKeyStore.getStoredApiKey(),
                geminiModel = apiKeyStore.getModel(),
                modeLabel = currentModeLabel()
            )
        }
    }

    fun dismissApiKeyDialog() {
        _uiState.update { it.copy(showApiKeyDialog = false) }
    }

    fun saveApiConfig(apiKey: String, model: String) {
        apiKeyStore.save(apiKey, model)
        geminiClient.clearHistory()
        _uiState.update {
            it.copy(
                showApiKeyDialog = false,
                storedApiKey = apiKeyStore.getStoredApiKey(),
                geminiModel = apiKeyStore.getModel(),
                modeLabel = currentModeLabel()
            )
        }
    }

    fun clearApiKey() {
        apiKeyStore.clearKey()
        geminiClient.clearHistory()
        _uiState.update {
            it.copy(
                showApiKeyDialog = false,
                storedApiKey = "",
                geminiModel = apiKeyStore.getModel(),
                modeLabel = currentModeLabel()
            )
        }
    }

    fun attachFrameProvider(provider: () -> ByteArray?) {
        latestFrameProvider = provider
    }

    fun startAudioEngine() {
        if (audioPipeline != null) return
        val pipeline = AudioPipeline(
            context = getApplication(),
            sherpa = sherpaEngine,
            scope = viewModelScope,
            onSpeechStart = {
                _uiState.update { it.copy(emotion = Emotion.LISTENING, isListening = true) }
            },
            onUtteranceCaptured = { samples ->
                handleCapturedAudio(samples)
            },
            onMouthAmplitude = { amp ->
                _uiState.update { it.copy(mouthOpenness = amp) }
            },
            onSpeakingStateChanged = { speaking ->
                _uiState.update { it.copy(isSpeaking = speaking) }
            },
            onSpeechCancel = {
                _uiState.update { it.copy(isListening = false, emotion = Emotion.NEUTRAL) }
            }
        )
        audioPipeline = pipeline
        pipeline.startListening()
    }

    private fun handleCapturedAudio(samples: FloatArray) {
        viewModelScope.launch(Dispatchers.IO) {
            val segmentRms = computeRms(samples)
            val stateNow = _uiState.value
            val tooQuiet = segmentRms < 0.004f ||
                (!stateNow.isAttentionActive && !stateNow.faceLocked && segmentRms < 0.014f)
            if (tooQuiet) {
                _uiState.update { it.copy(emotion = Emotion.NEUTRAL, isListening = false) }
                return@launch
            }

            val rawTranscript = sherpaEngine.transcribe(samples)
            if (localRouter.isMusicOrHallucination(rawTranscript)) {
                _uiState.update { it.copy(emotion = Emotion.NEUTRAL, isListening = false) }
                return@launch
            }

            val cleanedTranscript = rawTranscript
                .replace(Regex("\\[.*?\\]|\\(.*?\\)"), "")
                .trim()
            if (cleanedTranscript.length < 2) {
                _uiState.update { it.copy(emotion = Emotion.NEUTRAL, isListening = false) }
                return@launch
            }

            // Filtro Opción 3: en reposo exige "Z-BIT" o "Bit"; en ventana activa escucha directo
            val (hasWakeWord, afterWake) = localRouter.stripWakeWord(cleanedTranscript)
            val canProcess = hasWakeWord || _uiState.value.isAttentionActive
            if (!canProcess) {
                _uiState.update { it.copy(emotion = Emotion.NEUTRAL, isListening = false) }
                return@launch
            }

            if (hasWakeWord && afterWake.isBlank()) {
                activateAttentionWindow(ATTENTION_WINDOW_MS)
                audioPipeline?.resetVad()
                _uiState.update {
                    it.copy(
                        emotion = Emotion.LISTENING,
                        isListening = false,
                        lastTranscript = cleanedTranscript,
                        lastTranscriptRoute = "ACTIVO"
                    )
                }
                scheduleClearTranscript(3000L)
                scheduleReturnToNeutral(3500L)
                return@launch
            }

            val transcript = if (hasWakeWord && afterWake.isNotBlank()) afterWake else cleanedTranscript

            if (localRouter.shouldCloseAttention(transcript)) {
                deactivateAttentionWindow()
                val local = localRouter.tryHandle(transcript)
                _uiState.update {
                    it.copy(
                        emotion = local?.emotion ?: Emotion.NEUTRAL,
                        isListening = false,
                        lastTranscript = transcript,
                        lastTranscriptRoute = "REPOSO"
                    )
                }
                scheduleClearTranscript(4000L)
                audioPipeline?.speak(local?.replyText ?: "Ok, quedo en espera.")
                scheduleReturnToNeutral(2500L)
                return@launch
            }

            // Al recibir una orden válida, pasa a THINKING y luego dejará una ventana corta de seguimiento (8s)
            _uiState.update { it.copy(emotion = Emotion.THINKING, isListening = false) }
            activateAttentionWindow(FOLLOWUP_WINDOW_MS)

            // Nivel 1: Router local instantáneo
            val local = localRouter.tryHandle(transcript)
            if (local != null) {
                _uiState.update {
                    it.copy(
                        emotion = local.emotion,
                        batteryLevel = localRouter.getBatteryPercent(),
                        lastTranscript = transcript,
                        lastTranscriptRoute = "LOCAL"
                    )
                }
                scheduleClearTranscript(8000L)
                audioPipeline?.speak(local.replyText)
                scheduleReturnToNeutral(3200L)
                return@launch
            }

            // Nivel 1.5: Descubrimiento LAN / Cast de YouTube a LG o Chromecast vía DIAL/mDNS
            val castCmd = localRouter.parseCastCommand(transcript)
            if (castCmd != null) {
                _uiState.update {
                    it.copy(
                        emotion = Emotion.THINKING,
                        lastTranscript = transcript,
                        lastTranscriptRoute = "LAN CAST"
                    )
                }
                scheduleClearTranscript(8000L)
                executeLanCast(castCmd)
                return@launch
            }

            // Nivel 1.6: Búsqueda rápida de imagen para mostrar en la ventanita HUD
            val imageQuery = localRouter.parseImageCommand(transcript)
            if (imageQuery != null) {
                _uiState.update {
                    it.copy(
                        emotion = Emotion.THINKING,
                        lastTranscript = transcript,
                        lastTranscriptRoute = "IMAGEN HUD"
                    )
                }
                scheduleClearTranscript(8000L)
                executeShowImage(imageQuery, fallbackSpeech = null)
                return@launch
            }

            // Nivel 2: Gemini API (+ foto solo si pregunta algo visual)
            val jpeg = if (localRouter.needsVisualContext(transcript)) {
                latestFrameProvider?.invoke()
            } else null

            val routeTag = when {
                !apiKeyStore.hasEffectiveApiKey() -> "OFFLINE"
                jpeg != null -> "GEMINI + FOTO"
                else -> "GEMINI"
            }
            _uiState.update {
                it.copy(
                    lastTranscript = transcript,
                    lastTranscriptRoute = routeTag
                )
            }
            scheduleClearTranscript(8000L)

            val reply = geminiClient.ask(transcript, jpeg)
            val action = reply.accion?.trim()?.lowercase()
            val param = reply.parametro?.trim().orEmpty()

            when (action) {
                "scan_lan" -> {
                    executeLanCast(CastCommand(query = "", targetHint = null, listOnly = true))
                    return@launch
                }
                "youtube_tv" -> {
                    val parts = param.split("|", limit = 2)
                    val query = parts.getOrNull(0)?.trim().orEmpty()
                    val hint = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
                    executeLanCast(CastCommand(query = query, targetHint = hint, listOnly = query.isBlank()))
                    return@launch
                }
                "mostrar_imagen" -> {
                    val q = param.ifBlank { transcript }
                    executeShowImage(q, fallbackSpeech = reply.texto)
                    return@launch
                }
            }

            val targetEmotion = Emotion.fromApiString(reply.emocion)
            val winContent = reply.ventana_contenido?.trim().orEmpty()
            val winTitle = reply.ventana_titulo?.trim().orEmpty().ifBlank { "INFO" }
            _uiState.update {
                it.copy(
                    emotion = targetEmotion,
                    infoWindowTitle = if (winContent.isNotBlank()) winTitle else it.infoWindowTitle,
                    infoWindowContent = if (winContent.isNotBlank()) winContent else it.infoWindowContent,
                    infoWindowImage = if (winContent.isNotBlank()) null else it.infoWindowImage
                )
            }
            if (winContent.isNotBlank()) {
                scheduleClearInfoWindow(14000L)
            }
            audioPipeline?.speak(reply.texto)
            scheduleReturnToNeutral(4000L)
        }
    }

    private suspend fun executeLanCast(castCmd: CastCommand) {
        val devices = lanCastManager.discoverDialDevices()
        if (devices.isEmpty()) {
            _uiState.update { it.copy(emotion = Emotion.THINKING) }
            audioPipeline?.speak("No encontré ningún televisor ni Chromecast en la red Wi-Fi.")
            scheduleReturnToNeutral(3600L)
            return
        }

        if (castCmd.listOnly) {
            val names = devices.joinToString(", ") { it.name }
            _uiState.update {
                it.copy(
                    emotion = Emotion.HAPPY,
                    infoWindowTitle = "RED LOCAL (${devices.size})",
                    infoWindowContent = devices.joinToString("\n") { "• ${it.name}" },
                    infoWindowImage = null
                )
            }
            scheduleClearInfoWindow(12000L)
            audioPipeline?.speak("Encontré ${devices.size} en la red: $names.")
            scheduleReturnToNeutral(4000L)
            return
        }

        val target = lanCastManager.selectTarget(devices, castCmd.targetHint)!!
        val videoId = youTubeSearch.searchFirstVideoId(castCmd.query)
        if (videoId == null) {
            _uiState.update { it.copy(emotion = Emotion.THINKING) }
            audioPipeline?.speak("No encontré ese video en YouTube.")
            scheduleReturnToNeutral(3400L)
            return
        }

        val ok = lanCastManager.launchYouTube(target, videoId)
        if (ok) {
            _uiState.update { it.copy(emotion = Emotion.HAPPY) }
            audioPipeline?.speak("Listo, enviando ${castCmd.query} a ${target.name}.")
        } else {
            _uiState.update { it.copy(emotion = Emotion.SURPRISED) }
            audioPipeline?.speak("Encontré ${target.name}, pero no pude abrir YouTube.")
        }
        scheduleReturnToNeutral(4000L)
    }

    private suspend fun executeShowImage(query: String, fallbackSpeech: String?) {
        val result = imageSearch.searchImage(query)
        if (result == null) {
            _uiState.update { it.copy(emotion = Emotion.THINKING) }
            audioPipeline?.speak("No encontré una imagen para $query.")
            scheduleReturnToNeutral(3400L)
            return
        }

        _uiState.update {
            it.copy(
                emotion = Emotion.HAPPY,
                infoWindowTitle = result.title,
                infoWindowContent = result.summary,
                infoWindowImage = result.bitmap
            )
        }
        scheduleClearInfoWindow(15000L)
        val spoken = fallbackSpeech?.takeIf { it.isNotBlank() }
            ?: "Acá tenés una imagen de ${result.title}."
        audioPipeline?.speak(spoken)
        scheduleReturnToNeutral(4000L)
    }

    fun updateGaze(x: Float, y: Float, faceLocked: Boolean = true) {
        val newlyLocked = faceLocked && !wasFaceLocked
        wasFaceLocked = faceLocked
        _uiState.update { current ->
            val updatedEmotion = if (newlyLocked && !current.isSpeaking && !current.isListening && current.emotion == Emotion.NEUTRAL) {
                Emotion.LISTENING
            } else {
                current.emotion
            }
            current.copy(gazeX = x, gazeY = y, faceLocked = faceLocked, emotion = updatedEmotion)
        }
        if (newlyLocked) {
            audioPipeline?.resetVad()
            if (!_uiState.value.isSpeaking && !_uiState.value.isListening) {
                scheduleReturnToNeutral(1800L)
            }
        }
    }

    fun onPettingDetected() {
        _uiState.update { it.copy(emotion = Emotion.WINK) }
        scheduleReturnToNeutral(2400L)
    }

    fun onShakeDetected() {
        audioPipeline?.abortSpeaking()
        audioPipeline?.resetVad()
        activateAttentionWindow(ATTENTION_WINDOW_MS)
        _uiState.update {
            it.copy(
                emotion = Emotion.LISTENING,
                isSpeaking = false,
                lastTranscript = "Sacudida detectada · Te escucho",
                lastTranscriptRoute = "ACTIVO"
            )
        }
        scheduleClearTranscript(3000L)
        scheduleReturnToNeutral(3500L)
    }

    fun onTapInterrupt() {
        val speakingNow = _uiState.value.isSpeaking || (audioPipeline?.isCurrentlySpeaking() == true)
        audioPipeline?.abortSpeaking()
        audioPipeline?.resetVad()
        activateAttentionWindow(ATTENTION_WINDOW_MS)
        if (speakingNow) {
            _uiState.update {
                it.copy(
                    emotion = Emotion.LISTENING,
                    isSpeaking = false,
                    lastTranscript = "Interrumpido · Te escucho",
                    lastTranscriptRoute = "ACTIVO"
                )
            }
            scheduleClearTranscript(3000L)
            scheduleReturnToNeutral(3000L)
        } else {
            _uiState.update {
                it.copy(
                    emotion = Emotion.LISTENING,
                    lastTranscript = "Te escucho (12s)",
                    lastTranscriptRoute = "ACTIVO"
                )
            }
            scheduleClearTranscript(2500L)
            scheduleReturnToNeutral(3000L)
        }
    }

    private fun activateAttentionWindow(durationMs: Long) {
        attentionWindowJob?.cancel()
        _uiState.update { it.copy(isAttentionActive = true) }
        attentionWindowJob = viewModelScope.launch {
            delay(durationMs)
            // Esperar a que termine de hablar si justo está respondiendo, pero nunca quedarse pegado en true
            while (_uiState.value.isSpeaking) {
                delay(400L)
            }
            _uiState.update {
                it.copy(
                    isAttentionActive = false,
                    isListening = false,
                    emotion = Emotion.NEUTRAL
                )
            }
        }
    }

    private fun deactivateAttentionWindow() {
        attentionWindowJob?.cancel()
        _uiState.update { it.copy(isAttentionActive = false) }
    }

    private fun computeRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0f
        for (s in samples) {
            sumSq += s * s
        }
        return sqrt(sumSq / samples.size)
    }

    private fun scheduleReturnToNeutral(delayMs: Long) {
        resetEmotionJob?.cancel()
        resetEmotionJob = viewModelScope.launch {
            delay(delayMs)
            if (!_uiState.value.isSpeaking && !_uiState.value.isListening) {
                _uiState.update { it.copy(emotion = Emotion.NEUTRAL) }
            }
        }
    }

    fun dismissInfoWindow() {
        clearInfoWindowJob?.cancel()
        _uiState.update { it.copy(infoWindowTitle = "", infoWindowContent = "", infoWindowImage = null) }
    }

    private fun scheduleClearInfoWindow(delayMs: Long) {
        clearInfoWindowJob?.cancel()
        clearInfoWindowJob = viewModelScope.launch {
            delay(delayMs)
            _uiState.update { it.copy(infoWindowTitle = "", infoWindowContent = "", infoWindowImage = null) }
        }
    }

    private fun scheduleClearTranscript(delayMs: Long) {
        clearTranscriptJob?.cancel()
        clearTranscriptJob = viewModelScope.launch {
            delay(delayMs)
            _uiState.update { it.copy(lastTranscript = "", lastTranscriptRoute = "") }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPipeline?.release()
        sherpaEngine.release()
    }

    companion object {
        private const val ATTENTION_WINDOW_MS = 12_000L
        private const val FOLLOWUP_WINDOW_MS = 8_000L
    }
}
