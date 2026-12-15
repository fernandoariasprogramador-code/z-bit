package com.zbit.app.model

import android.graphics.Bitmap
import kotlinx.serialization.Serializable

enum class Emotion {
    NEUTRAL,
    HAPPY,
    WINK,
    ANGRY,
    SURPRISED,
    THINKING,
    LISTENING,
    SLEEPY,
    DIZZY;

    companion object {
        fun fromApiString(raw: String?): Emotion {
            return when (raw?.trim()?.lowercase()) {
                "feliz", "happy", "alegre" -> HAPPY
                "guino", "guiño", "wink" -> WINK
                "enojado", "angry" -> ANGRY
                "sorprendido", "surprised" -> SURPRISED
                "pensando", "thinking" -> THINKING
                "escuchando", "listening" -> LISTENING
                "dormido", "sleepy" -> SLEEPY
                "mareado", "dizzy" -> DIZZY
                else -> NEUTRAL
            }
        }
    }
}

data class ZBitUiState(
    val emotion: Emotion = Emotion.NEUTRAL,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val mouthOpenness: Float = 0f,
    val isSpeaking: Boolean = false,
    val isListening: Boolean = false,
    val batteryLevel: Int = 100,
    val faceLocked: Boolean = false,
    val lookingAtScreen: Boolean = false,
    val lipsMoving: Boolean = false,
    val cameraStatus: String = "INIT",
    val isAttentionActive: Boolean = false,
    val motorLabel: String = "INIT",
    val modeLabel: String = "OFFLINE",
    val statusLabel: String = "CORE-OS v1.4 // ONLINE",
    val modelsReady: Boolean = false,
    val showApiKeyDialog: Boolean = false,
    val storedApiKey: String = "",
    val geminiModel: String = "gemini-3.5-flash-lite",
    val lastTranscript: String = "",
    val lastTranscriptRoute: String = "",
    val infoWindowTitle: String = "",
    val infoWindowContent: String = "",
    val infoWindowImage: Bitmap? = null,
    val lastTriggerLabel: String = "NINGUNO",
    val tapCount: Int = 0,
    val shakeCount: Int = 0,
    val faceEventCount: Int = 0,
    val micLevel: Float = 0f
)

@Serializable
data class GeminiReply(
    val emocion: String = "neutral",
    val texto: String = "",
    val ventana_titulo: String? = null,
    val ventana_contenido: String? = null,
    val accion: String? = null,
    val parametro: String? = null
)
