package com.zbit.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zbit.app.audio.AudioPipeline
import com.zbit.app.audio.SherpaOnnxEngine
import com.zbit.app.brain.ApiKeyStore
import com.zbit.app.brain.GeminiClient
import com.zbit.app.brain.LocalRouter
import com.zbit.app.model.Emotion
import com.zbit.app.model.ZBitUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ZBitViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ZBitUiState())
    val uiState: StateFlow<ZBitUiState> = _uiState.asStateFlow()

    private val apiKeyStore = ApiKeyStore(application)
    private val localRouter = LocalRouter(application)
    private val geminiClient = GeminiClient(apiKeyStore)
    private val sherpaEngine = SherpaOnnxEngine(application)
    private var audioPipeline: AudioPipeline? = null
    private var latestFrameProvider: (() -> ByteArray?)? = null
    private var resetEmotionJob: Job? = null
    private var clearTranscriptJob: Job? = null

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
            }
        )
        audioPipeline = pipeline
        pipeline.startListening()
    }

    private fun handleCapturedAudio(samples: FloatArray) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(emotion = Emotion.THINKING, isListening = false) }
            val rawTranscript = sherpaEngine.transcribe(samples)
            val transcript = rawTranscript
                .replace(Regex("\\[.*?\\]|\\(.*?\\)"), "")
                .trim()
            if (transcript.length < 2) {
                _uiState.update { it.copy(emotion = Emotion.NEUTRAL) }
                return@launch
            }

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
            val targetEmotion = Emotion.fromApiString(reply.emocion)
            _uiState.update { it.copy(emotion = targetEmotion) }
            audioPipeline?.speak(reply.texto)
            scheduleReturnToNeutral(4000L)
        }
    }

    fun updateGaze(x: Float, y: Float, faceLocked: Boolean = true) {
        _uiState.update { it.copy(gazeX = x, gazeY = y, faceLocked = faceLocked) }
    }

    fun onPettingDetected() {
        _uiState.update { it.copy(emotion = Emotion.WINK) }
        scheduleReturnToNeutral(2400L)
    }

    fun onShakeDetected() {
        audioPipeline?.abortSpeaking()
        _uiState.update { it.copy(emotion = Emotion.DIZZY) }
        scheduleReturnToNeutral(3000L)
    }

    fun onTapInterrupt() {
        val speakingNow = _uiState.value.isSpeaking || (audioPipeline?.isCurrentlySpeaking() == true)
        if (speakingNow) {
            audioPipeline?.abortSpeaking()
            _uiState.update { it.copy(emotion = Emotion.LISTENING, isSpeaking = false) }
            scheduleReturnToNeutral(2200L)
        } else {
            // Por seguridad detiene cualquier cola residual de TTS antes del guiño
            audioPipeline?.abortSpeaking()
            _uiState.update { it.copy(emotion = Emotion.WINK) }
            scheduleReturnToNeutral(1600L)
        }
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
}
