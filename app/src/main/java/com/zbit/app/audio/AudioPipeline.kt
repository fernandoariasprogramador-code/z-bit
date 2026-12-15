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
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    private val audioLock = Any()

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    private var captureJob: Job? = null
    private var playbackJob: Job? = null
    private val isSpeaking = AtomicBoolean(false)
    private val lastSpeakEndMs = AtomicLong(0L)
    private val playbackGeneration = AtomicLong(0L)

    // Atributos multimedia limpios para evitar audio metálico/enlatado en Motorola Moto G8
    private val speechMediaAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Respaldo nativo natural si Piper TTS no está presente en assets
    private var fallbackTts: TextToSpeech? = null
    private var fallbackTtsReady = false

    @Volatile
    private var activeTtsDeferred: CompletableDeferred<Unit>? = null

    init {
        fallbackTts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                fallbackTts?.setAudioAttributes(speechMediaAttributes)
                fallbackTts?.language = Locale("es", "AR")
                fallbackTts?.setPitch(1.05f)
                fallbackTts?.setSpeechRate(1.02f)
                fallbackTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        activeTtsDeferred?.complete(Unit)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        activeTtsDeferred?.complete(Unit)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        activeTtsDeferred?.complete(Unit)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        activeTtsDeferred?.complete(Unit)
                    }
                })
                fallbackTtsReady = true
            }
        }
    }

    fun isCurrentlySpeaking(): Boolean = isSpeaking.get()

    fun resetVad() {
        if (!isSpeaking.get()) {
            runCatching { sherpa.vad?.reset() }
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
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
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
            val vadWindow = FloatArray(512)
            var vadWindowPos = 0
            var wasSpeakingDetected = false
            var echoGateWasActive = false
            var bargeInStreak = 0

            // Limpia cualquier estado previo del VAD al iniciar la escucha
            runCatching { sherpa.vad?.reset() }

            // Fallback energético en caso de no tener silero_vad.onnx (con pre-roll para no recortar el inicio)
            val fallbackBuffer = ArrayList<Float>(16000 * 6)
            val preRollFrames = ArrayDeque<FloatArray>()
            val maxPreRollFrames = 12 // ~384 ms de contexto previo a 16 kHz / 512 muestras
            var fallbackSilenceFrames = 0

            while (isActive) {
                val read = record.read(shortBuf, 0, shortBuf.size)
                if (read <= 0) continue

                var sumSq = 0f
                for (i in 0 until read) {
                    val v = shortBuf[i] / 32768f
                    floatBuf[i] = v
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / read)

                // Mientras habla: permite interrupción por voz (barge-in) solo si la voz
                // del usuario supera claramente el eco del parlante durante ~4 frames seguidos.
                val now = System.currentTimeMillis()
                if (isSpeaking.get()) {
                    if (rms > 0.21f) {
                        bargeInStreak++
                        if (bargeInStreak >= 4) {
                            bargeInStreak = 0
                            abortSpeaking()
                            wasSpeakingDetected = true
                            echoGateWasActive = false
                            runCatching { sherpa.vad?.reset() }
                            onSpeechStart()
                            val vad = sherpa.vad
                            if (vad != null) {
                                val chunk = if (read == floatBuf.size) floatBuf else floatBuf.copyOf(read)
                                vad.acceptWaveform(chunk)
                            } else {
                                fallbackBuffer.clear()
                                preRollFrames.clear()
                                fallbackSilenceFrames = 0
                                for (i in 0 until read) fallbackBuffer.add(floatBuf[i])
                            }
                            continue
                        }
                    } else {
                        bargeInStreak = 0
                    }
                    echoGateWasActive = true
                    wasSpeakingDetected = false
                    vadWindowPos = 0
                    fallbackBuffer.clear()
                    preRollFrames.clear()
                    fallbackSilenceFrames = 0
                    continue
                }

                bargeInStreak = 0

                // Cola anti-eco (550 ms) tras dejar de hablar para evitar que el Moto G8 se escuche a sí mismo
                if ((now - lastSpeakEndMs.get()) < 550L) {
                    echoGateWasActive = true
                    vadWindowPos = 0
                    fallbackBuffer.clear()
                    preRollFrames.clear()
                    continue
                }

                // Al reabrir la compuerta tras hablar, limpiar estado interno de Silero VAD
                if (echoGateWasActive) {
                    echoGateWasActive = false
                    vadWindowPos = 0
                    runCatching { sherpa.vad?.reset() }
                }

                val floatChunk = if (read == floatBuf.size) floatBuf else floatBuf.copyOf(read)

                val vad = sherpa.vad
                if (vad != null) {
                    // Alimentar a Silero VAD siempre en ventanas exactas de 512 muestras
                    for (i in 0 until read) {
                        vadWindow[vadWindowPos++] = floatBuf[i]
                        if (vadWindowPos == vadWindow.size) {
                            vadWindowPos = 0
                            vad.acceptWaveform(vadWindow)
                            val speechNow = vad.isSpeechDetected()
                            if (speechNow && !wasSpeakingDetected) {
                                wasSpeakingDetected = true
                                onSpeechStart()
                            }
                            while (!vad.empty()) {
                                val segment = vad.front()
                                vad.pop()
                                wasSpeakingDetected = false
                                // Mínimo ~0.25 s (4000 muestras a 16 kHz)
                                if (segment.samples.size >= 4000) {
                                    onUtteranceCaptured(segment.samples)
                                }
                            }
                        }
                    }
                } else {
                    // Captura de respaldo por energía con pre-roll si no está cargado silero_vad.onnx
                    if (!wasSpeakingDetected) {
                        if (rms > 0.032f) {
                            wasSpeakingDetected = true
                            fallbackSilenceFrames = 0
                            fallbackBuffer.clear()
                            preRollFrames.forEach { frame ->
                                for (s in frame) fallbackBuffer.add(s)
                            }
                            preRollFrames.clear()
                            onSpeechStart()
                            for (i in 0 until read) fallbackBuffer.add(floatBuf[i])
                        } else {
                            preRollFrames.addLast(floatChunk.copyOf())
                            if (preRollFrames.size > maxPreRollFrames) {
                                preRollFrames.removeFirst()
                            }
                        }
                    } else {
                        for (i in 0 until read) {
                            if (fallbackBuffer.size < 16000 * 8) fallbackBuffer.add(floatBuf[i])
                        }
                        if (rms < 0.016f) {
                            fallbackSilenceFrames++
                        } else {
                            fallbackSilenceFrames = 0
                        }
                        // ~0.7 s de silencio (22 frames de 512 muestras a 16 kHz) cierra la frase
                        if (fallbackSilenceFrames >= 22 || fallbackBuffer.size >= 16000 * 8) {
                            wasSpeakingDetected = false
                            fallbackSilenceFrames = 0
                            if (fallbackBuffer.size >= 4800) {
                                onUtteranceCaptured(fallbackBuffer.toFloatArray())
                            }
                            fallbackBuffer.clear()
                        }
                    }
                }
            }
        }
    }

    fun speak(text: String) {
        abortSpeaking()
        if (text.isBlank()) return

        val myGen = playbackGeneration.incrementAndGet()
        isSpeaking.set(true)
        onSpeakingStateChanged(true)

        playbackJob = scope.launch(Dispatchers.IO) {
            try {
                val synth = sherpa.synthesize(text)
                if (!isActive || playbackGeneration.get() != myGen) return@launch

                if (synth != null && synth.samples.isNotEmpty()) {
                    playFloatPcmWithRms(synth.samples, synth.sampleRate, myGen)
                } else if (fallbackTtsReady) {
                    val done = CompletableDeferred<Unit>()
                    activeTtsDeferred = done
                    val uttId = "zbit_utt_$myGen"
                    fallbackTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)

                    // Animación sincronizada hasta que UtteranceProgressListener avise fin real
                    val maxWaitMs = (text.length * 140L).coerceIn(2500L, 18000L)
                    withTimeoutOrNull(maxWaitMs) {
                        var tick = 0L
                        while (isActive && playbackGeneration.get() == myGen && !done.isCompleted) {
                            val amp = ((kotlin.math.sin(tick * 0.45) * 0.5 + 0.5) * 0.85).toFloat()
                            onMouthAmplitude(amp)
                            tick++
                            kotlinx.coroutines.delay(45L)
                        }
                    }
                    if (activeTtsDeferred === done) {
                        activeTtsDeferred = null
                    }
                }
            } finally {
                if (playbackGeneration.get() == myGen) {
                    onMouthAmplitude(0f)
                    isSpeaking.set(false)
                    lastSpeakEndMs.set(System.currentTimeMillis())
                    onSpeakingStateChanged(false)
                }
            }
        }
    }

    private fun playFloatPcmWithRms(samples: FloatArray, sampleRate: Int, gen: Long) {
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
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        synchronized(audioLock) {
            if (playbackGeneration.get() != gen) {
                runCatching { track.release() }
                return
            }
            audioTrack = track
        }

        track.play()

        val chunkSize = 512
        val pcmChunk = ShortArray(chunkSize)
        var offset = 0

        try {
            while (offset < samples.size && isSpeaking.get() && playbackGeneration.get() == gen) {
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
        } finally {
            synchronized(audioLock) {
                if (audioTrack === track) {
                    audioTrack = null
                }
            }
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
        }
    }

    fun abortSpeaking() {
        playbackGeneration.incrementAndGet()
        val wasSpeaking = isSpeaking.getAndSet(false)
        if (wasSpeaking) {
            lastSpeakEndMs.set(System.currentTimeMillis())
        }
        playbackJob?.cancel()
        playbackJob = null

        val trackToStop: AudioTrack?
        synchronized(audioLock) {
            trackToStop = audioTrack
            audioTrack = null
        }
        runCatching {
            trackToStop?.setVolume(0f)
            trackToStop?.pause()
            trackToStop?.flush()
            trackToStop?.stop()
            trackToStop?.release()
        }

        activeTtsDeferred?.complete(Unit)
        activeTtsDeferred = null
        runCatching { fallbackTts?.stop() }

        onMouthAmplitude(0f)
        onSpeakingStateChanged(false)
    }

    fun release() {
        abortSpeaking()
        captureJob?.cancel()
        captureJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        runCatching { fallbackTts?.shutdown() }
        fallbackTts = null
        audioManager.mode = AudioManager.MODE_NORMAL
    }
}
