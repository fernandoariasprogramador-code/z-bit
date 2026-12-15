package com.zbit.app.audio

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import kotlin.math.abs

/**
 * Encapsula Silero VAD, Whisper Base (STT, con respaldo a Tiny) y Piper Español (TTS) usando Sherpa-ONNX.
 * Si los modelos .onnx no fueron empaquetados en assets/models/, informa disponibilidad=false
 * para permitir respaldo automático sin crashear la app.
 */
class SherpaOnnxEngine(private val context: Context) {

    var vad: Vad? = null
        private set
    private var recognizer: OfflineRecognizer? = null
    private var tts: OfflineTts? = null

    private val sttLock = Any()
    private val ttsLock = Any()

    val isVadReady: Boolean get() = vad != null
    val isSttReady: Boolean get() = recognizer != null
    val isTtsReady: Boolean get() = tts != null

    fun initialize(): Boolean {
        return runCatching {
            val modelsRoot = copyAssetsIfNeeded("models")
            runCatching { initVad(modelsRoot) }
                .onFailure { Log.e("ZBitSherpa", "Error cargando Silero VAD: ${it.message}", it) }
            runCatching { initWhisper(modelsRoot) }
                .onFailure { Log.e("ZBitSherpa", "Error cargando Whisper: ${it.message}", it) }
            runCatching { initPiperTts(modelsRoot) }
                .onFailure { Log.e("ZBitSherpa", "Error cargando Piper TTS: ${it.message}", it) }
            isVadReady || isSttReady || isTtsReady
        }.onFailure {
            Log.e("ZBitSherpa", "Error inicializando Sherpa-ONNX: ${it.message}", it)
        }.getOrDefault(false)
    }

    private fun initVad(modelsRoot: File) {
        val vadFile = File(modelsRoot, "silero_vad.onnx")
        if (!vadFile.exists()) return
        val config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = vadFile.absolutePath,
                // Umbral equilibrado para voz en escritorio (40-80 cm) sin capturar eco del parlante
                threshold = 0.35f,
                minSilenceDuration = 0.85f,
                minSpeechDuration = 0.15f,
                windowSize = 512,
                maxSpeechDuration = 12.0f
            ),
            sampleRate = 16000,
            numThreads = 1,
            provider = "cpu"
        )
        vad = Vad(assetManager = null, config = config)
    }

    private fun initWhisper(modelsRoot: File) {
        val candidates = listOf(
            Triple("whisper-base", "base", "base-tokens.txt"),
            Triple("whisper-tiny", "tiny", "tiny-tokens.txt")
        )
        for ((folder, prefix, tokensName) in candidates) {
            val dir = File(modelsRoot, folder)
            val encoder = File(dir, "$prefix-encoder.int8.onnx").takeIf { it.exists() }
                ?: File(dir, "$prefix-encoder.onnx")
            val decoder = File(dir, "$prefix-decoder.int8.onnx").takeIf { it.exists() }
                ?: File(dir, "$prefix-decoder.onnx")
            val tokens = File(dir, tokensName)
            if (encoder.exists() && decoder.exists() && tokens.exists()) {
                val config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            language = "es",
                            task = "transcribe"
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = 4,
                        provider = "cpu"
                    )
                )
                recognizer = OfflineRecognizer(assetManager = null, config = config)
                Log.i("ZBitSherpa", "Whisper cargado desde $folder (${encoder.name})")
                return
            }
        }
    }

    private fun initPiperTts(modelsRoot: File) {
        val dir = File(modelsRoot, "piper-es")
        val onnxFiles = dir.listFiles()?.filter { it.name.endsWith(".onnx") }.orEmpty()
        val modelFile = onnxFiles.firstOrNull { it.name.contains("glados", ignoreCase = true) }
            ?: onnxFiles.firstOrNull()
            ?: return
        val tokensFile = File(dir, "tokens.txt")
        val dataDir = File(dir, "espeak-ng-data")
        if (!tokensFile.exists() || !dataDir.exists()) return

        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = modelFile.absolutePath,
                    tokens = tokensFile.absolutePath,
                    dataDir = dataDir.absolutePath
                ),
                numThreads = 4,
                provider = "cpu"
            )
        )
        tts = OfflineTts(assetManager = null, config = config)
    }

    /**
     * Normaliza suavemente el pico de volumen para mejorar la precisión de Whisper Tiny
     * cuando el usuario habla a distancia moderada del Moto G8.
     */
    private fun normalizeSamples(samples: FloatArray): FloatArray {
        var peak = 0f
        for (s in samples) {
            val a = abs(s)
            if (a > peak) peak = a
        }
        if (peak < 0.015f || peak >= 0.8f) return samples
        val gain = (0.85f / peak).coerceAtMost(8.0f)
        return FloatArray(samples.size) { i -> (samples[i] * gain).coerceIn(-1f, 1f) }
    }

    /**
     * Agrega silencio al inicio y al final (250 ms) porque Whisper Tiny fue entrenado
     * con contexto silencioso y suele recortar o deformar la primera/última sílaba
     * si recibe el segmento VAD cortado al ras.
     */
    private fun padSilence(samples: FloatArray, padSamples: Int): FloatArray {
        val out = FloatArray(samples.size + padSamples * 2)
        samples.copyInto(out, destinationOffset = padSamples)
        return out
    }

    fun transcribe(samples: FloatArray, sampleRate: Int = 16000): String {
        val rec = recognizer ?: return ""
        val normalized = normalizeSamples(samples)
        val padSamples = (sampleRate * 0.25f).toInt()
        val prepared = padSilence(normalized, padSamples)
        synchronized(sttLock) {
            val stream = rec.createStream()
            return try {
                stream.acceptWaveform(prepared, sampleRate)
                rec.decode(stream)
                rec.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    data class SynthesizedAudio(val samples: FloatArray, val sampleRate: Int)

    fun synthesize(text: String): SynthesizedAudio? {
        val engine = tts ?: return null
        synchronized(ttsLock) {
            val audio = engine.generate(text = text, sid = 0, speed = 1.0f)
            return SynthesizedAudio(audio.samples, audio.sampleRate)
        }
    }

    private fun copyAssetsIfNeeded(assetSubdir: String): File {
        val outDir = File(context.filesDir, assetSubdir)
        copyAssetFolder(assetSubdir, outDir)
        return outDir
    }

    private fun copyAssetFolder(assetPath: String, outDir: File) {
        val entries = context.assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            if (!outDir.exists() || outDir.length() == 0L) {
                outDir.parentFile?.mkdirs()
                context.assets.open(assetPath).buffered(64 * 1024).use { input ->
                    outDir.outputStream().buffered(64 * 1024).use { output -> input.copyTo(output) }
                }
            }
        } else {
            outDir.mkdirs()
            for (entry in entries) {
                copyAssetFolder("$assetPath/$entry", File(outDir, entry))
            }
        }
    }

    fun release() {
        synchronized(sttLock) {
            recognizer?.release()
            recognizer = null
        }
        synchronized(ttsLock) {
            tts?.release()
            tts = null
        }
        vad?.release()
        vad = null
    }
}
