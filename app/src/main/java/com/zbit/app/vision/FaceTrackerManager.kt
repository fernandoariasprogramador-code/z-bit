package com.zbit.app.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

data class FaceTrackingUpdate(
    val gazeX: Float,
    val gazeY: Float,
    val faceLocked: Boolean,
    val lookingAtScreen: Boolean,
    val lipsMoving: Boolean
)

class FaceTrackerManager(
    private val context: Context,
    private val onFaceUpdated: (FaceTrackingUpdate) -> Unit,
    private val onCameraStatus: (String) -> Unit = {}
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val latestJpegRef = AtomicReference<ByteArray?>(null)
    private var lastFrameCaptureMs = 0L
    private var lastAnalysisMs = 0L
    private var lastFaceSeenMs = 0L
    private var lastLipsActiveMs = 0L
    private var wasLocked = false
    private val lipGapHistory = ArrayDeque<Float>()

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .build()
    )

    fun start(lifecycleOwner: LifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            runCatching {
                val cameraProvider = providerFuture.get()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(executor) { imageProxy ->
                    processFrame(imageProxy)
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
                onCameraStatus("FRONT OK")
            }.onFailure {
                onCameraStatus("ERR")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun getLatestFrameJpeg(): ByteArray? = latestJpegRef.get()

    @OptIn(ExperimentalGetImage::class)
    private fun processFrame(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val nowStart = System.currentTimeMillis()
        // ~8 FPS para seguir mirada y movimiento de labios sin saturar el Moto G8
        if (nowStart - lastAnalysisMs < 120L) {
            imageProxy.close()
            return
        }
        lastAnalysisMs = nowStart

        val rotation = imageProxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        // REGLA CRÍTICA: Ejecutar SIEMPRE ML Kit primero sobre el InputImage intacto.
        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                val now = System.currentTimeMillis()
                val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                if (face != null) {
                    lastFaceSeenMs = now
                    wasLocked = true
                    val imgW = (if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width)
                        .coerceAtLeast(1)
                    val imgH = (if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height)
                        .coerceAtLeast(1)

                    // Invertir eje X (espejo cámara frontal) y amplificar rango (~1.4x)
                    val rawX = -(((face.boundingBox.centerX().toFloat() / imgW) * 2f) - 1f) * 1.4f
                    val rawY = (((face.boundingBox.centerY().toFloat() / imgH) * 2f) - 1f) * 1.4f
                    val looking = isLookingFrontally(face, imgW)
                    val lips = detectLipMovement(face, now)

                    onFaceUpdated(
                        FaceTrackingUpdate(
                            gazeX = rawX.coerceIn(-1f, 1f),
                            gazeY = rawY.coerceIn(-1f, 1f),
                            faceLocked = true,
                            lookingAtScreen = looking,
                            lipsMoving = lips
                        )
                    )
                } else if (wasLocked && now - lastFaceSeenMs > 2200L) {
                    wasLocked = false
                    lipGapHistory.clear()
                    onFaceUpdated(
                        FaceTrackingUpdate(
                            gazeX = 0f,
                            gazeY = 0f,
                            faceLocked = false,
                            lookingAtScreen = false,
                            lipsMoving = false
                        )
                    )
                }
            }
            .addOnCompleteListener {
                val now = System.currentTimeMillis()
                if (now - lastFrameCaptureMs > 2500L) {
                    lastFrameCaptureMs = now
                    latestJpegRef.set(imageProxyToSmallJpeg(imageProxy))
                }
                imageProxy.close()
            }
    }

    /**
     * Estima si el usuario mira de frente a la pantalla usando simetría ojos-nariz (contornos)
     * y posición centrada, sin depender únicamente de ángulos Euler.
     */
    private fun isLookingFrontally(face: Face, imgW: Int): Boolean {
        val box = face.boundingBox
        val centerRatioX = box.centerX().toFloat() / imgW.coerceAtLeast(1)
        if (centerRatioX < 0.12f || centerRatioX > 0.88f) return false

        val eulerY = abs(face.headEulerAngleY)
        if (eulerY > 24f) return false

        val leftEye = face.getContour(FaceContour.LEFT_EYE)?.points
        val rightEye = face.getContour(FaceContour.RIGHT_EYE)?.points
        val nose = face.getContour(FaceContour.NOSE_BRIDGE)?.points
        if (!leftEye.isNullOrEmpty() && !rightEye.isNullOrEmpty() && !nose.isNullOrEmpty()) {
            val lx = leftEye.map { it.x }.average().toFloat()
            val rx = rightEye.map { it.x }.average().toFloat()
            val nx = nose.map { it.x }.average().toFloat()
            val dLeft = abs(nx - lx)
            val dRight = abs(rx - nx)
            val total = (dLeft + dRight).coerceAtLeast(1f)
            val asymmetry = abs(dLeft - dRight) / total
            return asymmetry < 0.34f
        }
        return true
    }

    /**
     * Mide la apertura entre labio superior e inferior normalizada a la altura del rostro
     * y detecta variación frame-a-frame (habla/movimiento de labios).
     */
    private fun detectLipMovement(face: Face, nowMs: Long): Boolean {
        val upper = face.getContour(FaceContour.UPPER_LIP_BOTTOM)?.points
        val lower = face.getContour(FaceContour.LOWER_LIP_TOP)?.points
        val faceH = face.boundingBox.height().coerceAtLeast(1).toFloat()

        if (!upper.isNullOrEmpty() && !lower.isNullOrEmpty()) {
            val upperY = upper.map { it.y }.average().toFloat()
            val lowerY = lower.map { it.y }.average().toFloat()
            val gap = abs(lowerY - upperY) / faceH

            lipGapHistory.addLast(gap)
            while (lipGapHistory.size > 6) {
                lipGapHistory.removeFirst()
            }

            val delta = if (lipGapHistory.size >= 2) {
                (lipGapHistory.maxOrNull() ?: 0f) - (lipGapHistory.minOrNull() ?: 0f)
            } else 0f

            if (delta > 0.015f || gap > 0.032f) {
                lastLipsActiveMs = nowMs
            }
        }
        return (nowMs - lastLipsActiveMs) < 900L
    }

    private fun imageProxyToSmallJpeg(imageProxy: ImageProxy): ByteArray? {
        return runCatching {
            val yBuffer = imageProxy.planes[0].buffer.duplicate().apply { rewind() }
            val uBuffer = imageProxy.planes[1].buffer.duplicate().apply { rewind() }
            val vBuffer = imageProxy.planes[2].buffer.duplicate().apply { rewind() }

            val ySize = yBuffer.remaining()
            val uSize = uBuffer.remaining()
            val vSize = vBuffer.remaining()
            val nv21 = ByteArray(ySize + uSize + vSize)

            yBuffer.get(nv21, 0, ySize)
            vBuffer.get(nv21, ySize, vSize)
            uBuffer.get(nv21, ySize + vSize, uSize)

            val yuv = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
            val rawOut = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 75, rawOut)
            val bitmap = BitmapFactory.decodeByteArray(rawOut.toByteArray(), 0, rawOut.size())
                ?: return@runCatching null

            val matrix = Matrix().apply {
                postRotate(imageProxy.imageInfo.rotationDegrees.toFloat())
            }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            val scale = 512f / maxOf(rotated.width, rotated.height).coerceAtLeast(1)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    rotated,
                    (rotated.width * scale).toInt(),
                    (rotated.height * scale).toInt(),
                    true
                )
            } else rotated

            val finalOut = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, finalOut)
            bitmap.recycle()
            if (rotated !== bitmap) rotated.recycle()
            if (scaled !== rotated) scaled.recycle()
            finalOut.toByteArray()
        }.getOrNull()
    }

    fun release() {
        detector.close()
        executor.shutdown()
    }
}
