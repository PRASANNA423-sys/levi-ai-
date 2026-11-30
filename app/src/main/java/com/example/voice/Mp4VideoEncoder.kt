package com.example.voice

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max

data class VideoSceneFrame(
    val bitmap: Bitmap,
    val caption: String
)

/**
 * Encodes AI-generated scene Bitmaps into a real playable, shareable H.264 MP4 video
 * with smooth Ken Burns pan/zoom motion and subtle caption overlays using Android MediaCodec + MediaMuxer.
 */
object Mp4VideoEncoder {
    private const val TAG = "Mp4VideoEncoder"
    private const val FPS = 24
    private const val FRAMES_PER_SCENE = 48 // 2 seconds per scene
    private const val BIT_RATE = 2_200_000

    fun encodeSlideshowMp4(
        scenes: List<VideoSceneFrame>,
        outputFile: File,
        width: Int = 720,
        height: Int = 720
    ): File {
        require(scenes.isNotEmpty()) { "At least one scene frame is required to encode video." }
        val alignedW = (width / 16) * 16
        val alignedH = (height / 16) * 16

        if (outputFile.exists()) outputFile.delete()
        outputFile.parentFile?.mkdirs()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, alignedW, alignedH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var inputSurface: android.view.Surface? = null

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) {
                    codec.signalEndOfInputStream()
                }
                val timeoutUs = 10_000L
                while (true) {
                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) break
                    } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (muxerStarted) {
                            throw IllegalStateException("Output format changed twice")
                        }
                        val newFormat = codec.outputFormat
                        trackIndex = muxer!!.addTrack(newFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (outIndex >= 0) {
                        val encodedData: ByteBuffer = codec.getOutputBuffer(outIndex)
                            ?: throw IllegalStateException("Encoder outputBuffer $outIndex was null")

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size != 0 && muxerStarted) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer!!.writeSampleData(trackIndex, encodedData, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }

            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 10, 10, 14)
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (alignedW * 0.036f).coerceIn(20f, 34f)
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }

            var frameIndex = 0
            for ((sceneIdx, scene) in scenes.withIndex()) {
                val zoomIn = sceneIdx % 2 == 0
                for (f in 0 until FRAMES_PER_SCENE) {
                    drainEncoder(false)
                    val t = f.toFloat() / (FRAMES_PER_SCENE - 1).coerceAtLeast(1)
                    val canvas: Canvas = inputSurface.lockCanvas(null)
                    try {
                        drawAnimatedFrame(
                            canvas = canvas,
                            bitmap = scene.bitmap,
                            caption = scene.caption,
                            width = alignedW.toFloat(),
                            height = alignedH.toFloat(),
                            progress = t,
                            zoomIn = zoomIn,
                            bitmapPaint = bitmapPaint,
                            pillPaint = pillPaint,
                            textPaint = textPaint
                        )
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    frameIndex++
                }
            }

            drainEncoder(true)
            return outputFile
        } catch (e: Exception) {
            Log.e(TAG, "MP4 encoding failed", e)
            throw e
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun drawAnimatedFrame(
        canvas: Canvas,
        bitmap: Bitmap,
        caption: String,
        width: Float,
        height: Float,
        progress: Float,
        zoomIn: Boolean,
        bitmapPaint: Paint,
        pillPaint: Paint,
        textPaint: Paint
    ) {
        canvas.drawColor(Color.BLACK)
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val baseScale = max(width / bw, height / bh)
        val zoom = if (zoomIn) 1.0f + (0.09f * progress) else 1.09f - (0.09f * progress)
        val scale = baseScale * zoom

        val scaledW = bw * scale
        val scaledH = bh * scale
        val panX = (width - scaledW) * (0.42f + 0.16f * progress)
        val panY = (height - scaledH) * 0.5f

        val matrix = Matrix().apply {
            postScale(scale, scale)
            postTranslate(panX, panY)
        }
        canvas.drawBitmap(bitmap, matrix, bitmapPaint)

        val cleanCaption = caption.trim().take(54)
        if (cleanCaption.isNotEmpty()) {
            val padX = 28f
            val padY = 14f
            val textW = textPaint.measureText(cleanCaption)
            val boxW = (textW + padX * 2f).coerceAtMost(width - 48f)
            val boxH = textPaint.textSize + padY * 2f
            val left = (width - boxW) / 2f
            val bottom = height - 42f
            val rect = RectF(left, bottom - boxH, left + boxW, bottom)
            canvas.drawRoundRect(rect, 28f, 28f, pillPaint)
            val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(cleanCaption, rect.centerX(), baseline, textPaint)
        }
    }
}
