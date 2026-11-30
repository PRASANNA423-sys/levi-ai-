package com.example.voice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Captures an on-demand still frame directly from the phone's live camera footage
 * (or decodes a TakePicture / Photo Picker URI) for background product & tablet analysis.
 */
object ProductCameraCaptureHelper {
    private const val TAG = "ProductCamHelper"

    fun createTempProductPhotoUri(context: Context): Uri {
        val dir = File(context.cacheDir, "product_scans").apply { mkdirs() }
        val file = File(dir, "scan_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun decodeSampledBitmapFromUri(context: Context, uri: Uri, maxDim: Int = 1280): Bitmap? =
        runCatching {
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.isMutableRequired = true
                    val w = info.size.width
                    val h = info.size.height
                    val largest = max(w, h)
                    if (largest > maxDim) {
                        val factor = largest / maxDim
                        decoder.setTargetSampleSize(factor.coerceAtLeast(1))
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
            }
            scaleBitmap(raw, maxDim)
        }.onFailure {
            Log.w(TAG, "Failed decoding image URI: ${it.message}")
        }.getOrNull()

    suspend fun captureLiveCameraFrame(
        context: Context,
        useFrontCamera: Boolean = false
    ): Result<Bitmap> = withContext(Dispatchers.Main) {
        if (!SystemAssistantHelper.hasCameraPermission(context)) {
            return@withContext Result.failure(IllegalStateException("Camera permission required."))
        }

        val owner = OneShotLifecycleOwner()
        val executor = Executors.newSingleThreadExecutor()
        val deferred = CompletableDeferred<Bitmap>()
        val captured = AtomicBoolean(false)
        val frameCount = AtomicInteger(0)
        var provider: ProcessCameraProvider? = null

        try {
            owner.markStarted()
            val future = ProcessCameraProvider.getInstance(context)
            val resolvedProvider = suspendAwaitProvider(context, future)
            provider = resolvedProvider

            val selector = CameraSelector.Builder()
                .requireLensFacing(
                    if (useFrontCamera) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(executor) { proxy ->
                try {
                    // Skip the first couple frames so auto-exposure/focus settles cleanly
                    val idx = frameCount.incrementAndGet()
                    if (idx >= 3 && captured.compareAndSet(false, true)) {
                        val bmp = imageProxyToBitmap(proxy, maxDim = 1024)
                        if (bmp != null) {
                            deferred.complete(bmp)
                        } else {
                            captured.set(false)
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Frame capture warning: ${e.message}")
                } finally {
                    proxy.close()
                }
            }

            resolvedProvider.unbindAll()
            resolvedProvider.bindToLifecycle(owner, selector, analysis)

            val bitmap = withTimeoutOrNull(3500L) { deferred.await() }
            if (bitmap != null) {
                Result.success(bitmap)
            } else {
                Result.failure(IllegalStateException("Could not capture a live camera frame. Hold the product steady and try again, or take a camera photo in Studio."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Live camera capture failed", e)
            Result.failure(e)
        } finally {
            runCatching { provider?.unbindAll() }
            runCatching { owner.markDestroyed() }
            runCatching { executor.shutdown() }
        }
    }

    private suspend fun suspendAwaitProvider(
        context: Context,
        future: com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider>
    ): ProcessCameraProvider {
        val result = CompletableDeferred<ProcessCameraProvider>()
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { result.complete(it) }
                    .onFailure { result.completeExceptionally(it) }
            },
            ContextCompat.getMainExecutor(context)
        )
        return result.await()
    }

    private fun imageProxyToBitmap(imageProxy: ImageProxy, maxDim: Int): Bitmap? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        buffer.rewind()
        val width = imageProxy.width
        val height = imageProxy.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val rowPadding = rowStride - pixelStride * width

        val rawBitmap = Bitmap.createBitmap(
            width + rowPadding / pixelStride,
            height,
            Bitmap.Config.ARGB_8888
        )
        rawBitmap.copyPixelsFromBuffer(buffer)

        val cropped = if (rowPadding > 0) {
            Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
        } else {
            rawBitmap
        }

        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
        val largest = max(cropped.width, cropped.height).toFloat().coerceAtLeast(1f)
        val scale = (maxDim.toFloat() / largest).coerceAtMost(1f)
        val matrix = Matrix().apply {
            if (rotation != 0f) postRotate(rotation)
            if (scale < 1f) postScale(scale, scale)
        }
        return Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
    }

    private fun scaleBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val largest = max(src.width, src.height)
        if (largest <= maxDim) return src
        val ratio = maxDim.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).toInt().coerceAtLeast(1),
            (src.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private class OneShotLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        fun markStarted() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun markDestroyed() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}
