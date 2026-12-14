package com.zbit.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

class AudioPipeline(
    private val context: Context,
    private val sherpa: SherpaOnnxEngine,
    private val scope: CoroutineScope,
    private val onSpeechStart: () -> Unit,
    private val onUtteranceCaptured: (FloatArray) -> Unit,
    private val onMouthAmplitude: (Float) -> Unit,
    private val onSpeakingStateChanged: (Boolean) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var captureJob: Job? = null
    private var playbackJob: Job? = null
    private val isSpeaking = AtomicBoolean(false)
    private val lastSpeakEndMs = AtomicLong(0L)

    // Atributos multimedia limpios para evitar audio metálico/enlatado en Motorola Moto G8
    private val speechMediaAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Respaldo nativo natural si Piper TTS no está presente en assets
    private var fallbackTts: TextToSpeech? = null
    private var fallbackTtsReady = false

    init {
        fallbackTts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                fallbackTts?.setAudioAttributes(speechMediaAttributes)
                fallbackTts?.language = Locale("es", "AR")
                fallbackTts?.setPitch(1.05f)
                fallbackTts?.setSpeechRate(1.02f)
                fallbackTtsReady = true
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startListening() {
        if (captureJob?.isActive == true) return

        // REGLA CRÍTICA MOTOROLA: NO usar MODE_IN_COMMUNICATION ni USAGE_VOICE_COMMUNICATION
        // porque en Moto G8 fuerza el perfil telefónico metálico/enlatado.
        audioManager.mode = AudioManager.MODE_NORMAL

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        audioRecord = record
        record.startRecording()

        captureJob = scope.launch(Dispatchers.IO) {
            val shortBuf = ShortArray(512)
            val floatBuf = FloatArray(512)
            var wasSpeakingDetected = false

            while (isActive) {
                val read = record.read(shortBuf, 0, shortBuf.size)
                if (read <= 0) continue

                // Compuerta anti-eco: ignora el micrófono mientras habla + 350 ms de cola
                val now = System.currentTimeMillis()
                if (isSpeaking.get() || (now - lastSpeakEndMs.get()) < 350L) {
                    continue
                }

                var sumSq = 0f
                for (i in 0 until read) {
                    val v = shortBuf[i] / 32768f
                    floatBuf[i] = v
                    sumSq += v * v
                }

                val vad = sherpa.vad
                if (vad != null) {
                    vad.acceptWaveform(floatBuf)
                    val speechNow = vad.isSpeechDetected()
                    if (speechNow && !wasSpeakingDetected) {
                        wasSpeakingDetected = true
                        onSpeechStart()
                    }
                    while (!vad.empty()) {
                        val segment = vad.front()
                        vad.pop()
                        wasSpeakingDetected = false
                        if (segment.samples.size > 4000) {
                            onUtteranceCaptured(segment.samples)
                        }
                    }
                } else {
                    // Fallback energético básico si aún no se cargó silero_vad.onnx
                    val rms = sqrt(sumSq / read)
                    if (rms > 0.08f && !wasSpeakingDetected) {
                        wasSpeakingDetected = true
                        onSpeechStart()
                    } else if (rms < 0.03f) {
                        wasSpeakingDetected = false
                    }
                }
            }
        }
    }

    fun speak(text: String) {
        abortSpeaking()
        if (text.isBlank()) return

        playbackJob = scope.launch(Dispatchers.IO) {
            isSpeaking.set(true)
            onSpeakingStateChanged(true)

            val synth = sherpa.synthesize(text)
            if (synth != null && synth.samples.isNotEmpty()) {
                playFloatPcmWithRms(synth.samples, synth.sampleRate)
            } else if (fallbackTtsReady) {
                fallbackTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "zbit_utt")
                // Animación estimada para el TTS nativo
                val estDurationMs = (text.length * 65L).coerceIn(900L, 8000L)
                val start = System.currentTimeMillis()
                while (isActive && isSpeaking.get() && System.currentTimeMillis() - start < estDurationMs) {
                    val t = (System.currentTimeMillis() - start) * 0.025
                    val amp = ((kotlin.math.sin(t) * 0.5 + 0.5) * 0.85).toFloat()
                    onMouthAmplitude(amp)
                    delay(45)
                }
            }

            onMouthAmplitude(0f)
            isSpeaking.set(false)
            lastSpeakEndMs.set(System.currentTimeMillis())
            onSpeakingStateChanged(false)
        }
    }

    private fun playFloatPcmWithRms(samples: FloatArray, sampleRate: Int) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val track = AudioTrack.Builder()
            .setAudioAttributes(speechMediaAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        track.play()

        val chunkSize = 512
        val pcmChunk = ShortArray(chunkSize)
        var offset = 0

        while (offset < samples.size && isSpeaking.get()) {
            val count = minOf(chunkSize, samples.size - offset)
            var sumSq = 0f
            for (i in 0 until count) {
                val s = samples[offset + i].coerceIn(-1f, 1f)
                pcmChunk[i] = (s * 32767f).toInt().toShort()
                sumSq += s * s
            }
            val rms = sqrt(sumSq / count)
            onMouthAmplitude((rms * 4.8f).coerceIn(0f, 1f))
            track.write(pcmChunk, 0, count)
            offset += count
        }

        runCatching {
            track.stop()
            track.release()
        }
        audioTrack = null
    }

    fun abortSpeaking() {
        val wasSpeaking = isSpeaking.getAndSet(false)
        if (wasSpeaking) {
            lastSpeakEndMs.set(System.currentTimeMillis())
        }
        playbackJob?.cancel()
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
        fallbackTts?.stop()
        onMouthAmplitude(0f)
        onSpeakingStateChanged(false)
    }

    fun release() {
        abortSpeaking()
        captureJob?.cancel()
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        fallbackTts?.shutdown()
        audioManager.mode = AudioManager.MODE_NORMAL
    }
}
