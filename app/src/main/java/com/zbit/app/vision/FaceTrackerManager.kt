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
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class FaceTrackerManager(
    private val context: Context,
    private val onGazeChanged: (x: Float, y: Float) -> Unit
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val latestJpegRef = AtomicReference<ByteArray?>(null)
    private var lastFrameCaptureMs = 0L

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .build()
    )

    fun start(lifecycleOwner: LifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val cameraProvider = providerFuture.get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(executor) { imageProxy ->
                processFrame(imageProxy)
            }

            runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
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

        val now = System.currentTimeMillis()
        if (now - lastFrameCaptureMs > 1200L) {
            lastFrameCaptureMs = now
            latestJpegRef.set(imageProxyToSmallJpeg(imageProxy))
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                if (face != null) {
                    val imgW = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
                    val imgH = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height
                    // Invertimos X porque la cámara frontal es espejo
                    val normX = -(((face.boundingBox.centerX().toFloat() / imgW) * 2f) - 1f)
                    val normY = ((face.boundingBox.centerY().toFloat() / imgH) * 2f) - 1f
                    onGazeChanged(normX.coerceIn(-1f, 1f), normY.coerceIn(-1f, 1f))
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun imageProxyToSmallJpeg(imageProxy: ImageProxy): ByteArray? {
        return runCatching {
            val yBuffer = imageProxy.planes[0].buffer
            val uBuffer = imageProxy.planes[1].buffer
            val vBuffer = imageProxy.planes[2].buffer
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
