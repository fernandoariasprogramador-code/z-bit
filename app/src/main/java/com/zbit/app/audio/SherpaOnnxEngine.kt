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

/**
 * Encapsula Silero VAD, Whisper Tiny (STT) y Piper Español (TTS) usando Sherpa-ONNX.
 * Si los modelos .onnx no fueron empaquetados en assets/models/, informa disponibilidad=false
 * para permitir respaldo automático sin crashear la app.
 */
class SherpaOnnxEngine(private val context: Context) {

    var vad: Vad? = null
        private set
    private var recognizer: OfflineRecognizer? = null
    private var tts: OfflineTts? = null

    val isVadReady: Boolean get() = vad != null
    val isSttReady: Boolean get() = recognizer != null
    val isTtsReady: Boolean get() = tts != null

    fun initialize(): Boolean {
        return runCatching {
            val modelsRoot = copyAssetsIfNeeded("models")
            initVad(modelsRoot)
            initWhisper(modelsRoot)
            initPiperTts(modelsRoot)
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
                threshold = 0.55f,
                minSilenceDuration = 0.75f,
                minSpeechDuration = 0.25f,
                windowSize = 512
            ),
            sampleRate = 16000,
            numThreads = 1,
            provider = "cpu"
        )
        vad = Vad(assetManager = null, config = config)
    }

    private fun initWhisper(modelsRoot: File) {
        val dir = File(modelsRoot, "whisper-tiny")
        val encoder = File(dir, "tiny-encoder.int8.onnx").takeIf { it.exists() }
            ?: File(dir, "tiny-encoder.onnx")
        val decoder = File(dir, "tiny-decoder.int8.onnx").takeIf { it.exists() }
            ?: File(dir, "tiny-decoder.onnx")
        val tokens = File(dir, "tiny-tokens.txt")
        if (!encoder.exists() || !decoder.exists() || !tokens.exists()) return

        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath,
                    language = "es",
                    task = "transcribe"
                ),
                tokens = tokens.absolutePath,
                numThreads = 2,
                provider = "cpu"
            )
        )
        recognizer = OfflineRecognizer(assetManager = null, config = config)
    }

    private fun initPiperTts(modelsRoot: File) {
        val dir = File(modelsRoot, "piper-es")
        val modelFile = dir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") } ?: return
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
                numThreads = 2,
                provider = "cpu"
            )
        )
        tts = OfflineTts(assetManager = null, config = config)
    }

    fun transcribe(samples: FloatArray, sampleRate: Int = 16000): String {
        val rec = recognizer ?: return ""
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            rec.decode(stream)
            rec.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    data class SynthesizedAudio(val samples: FloatArray, val sampleRate: Int)

    fun synthesize(text: String): SynthesizedAudio? {
        val engine = tts ?: return null
        val audio = engine.generate(text = text, sid = 0, speed = 1.08f)
        return SynthesizedAudio(audio.samples, audio.sampleRate)
    }

    private fun copyAssetsIfNeeded(assetSubdir: String): File {
        val outDir = File(context.filesDir, assetSubdir)
        copyAssetFolder(assetSubdir, outDir)
        return outDir
    }

    private fun copyAssetFolder(assetPath: String, outDir: File) {
        val entries = context.assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            if (!outDir.exists()) {
                outDir.parentFile?.mkdirs()
                context.assets.open(assetPath).use { input ->
                    outDir.outputStream().use { output -> input.copyTo(output) }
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
        vad?.release()
        recognizer?.release()
        tts?.release()
    }
}
