package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.firebase.refreshFirebaseTokensQuietly
import com.example.voice.Mp4VideoEncoder
import com.example.voice.PhoneFileSearchHelper
import com.example.voice.VideoSceneFrame
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

enum class StudioAspectRatio(val label: String, val width: Int, val height: Int) {
    SQUARE("1:1", 720, 720),
    LANDSCAPE("16:9", 960, 544),
    PORTRAIT("9:16", 544, 960)
}

data class GeneratedStudioMedia(
    val file: File,
    val contentUri: Uri,
    val mimeType: String,
    val isVideo: Boolean,
    val prompt: String,
    val previewBitmap: Bitmap? = null
)

class MediaStudioService {
    companion object {
        private const val TAG = "MediaStudioService"
        const val IMAGE_HYDROGEN_MODEL = LeviAiService.PRIMARY_MODEL
        const val IMAGE_MODEL = "gemini-nano-banana-2.1"
        const val SECONDARY_IMAGE_MODEL = LeviAiService.SECONDARY_MODEL
        const val FALLBACK_IMAGE_MODEL = "gemini-3.1-flash-lite-image"
        const val STORYBOARD_MODEL = LeviAiService.PRIMARY_MODEL
        const val SECONDARY_STORYBOARD_MODEL = LeviAiService.SECONDARY_MODEL
        const val FALLBACK_STORYBOARD_MODEL = LeviAiService.FALLBACK_CHAT_MODEL
    }

    private val storyboardSchema = Schema.obj(
        properties = mapOf(
            "scenes" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "visualPrompt" to Schema.string("Rich cinematic visual prompt for scene image generation"),
                        "caption" to Schema.string("Short 2-5 word scene subtitle")
                    )
                ),
                description = "3 sequential visual scenes forming a short cohesive video story"
            )
        )
    )

    private val promptArtDirectorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = STORYBOARD_MODEL,
            generationConfig = generationConfig {
                temperature = 0.65f
            }
        )
    }

    private val storyboardModel by lazy {
        Firebase.ai.generativeModel(
            modelName = STORYBOARD_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = storyboardSchema
                temperature = 0.7f
            }
        )
    }

    private val argonStoryboardModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_STORYBOARD_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = storyboardSchema
                temperature = 0.7f
            }
        )
    }

    private val fallbackStoryboardModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_STORYBOARD_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = storyboardSchema
                temperature = 0.7f
            }
        )
    }

    private fun buildImageModel(
        modelName: String,
        aspectRatio: StudioAspectRatio,
        includeImageConfig: Boolean
    ) = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
            if (includeImageConfig) {
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(
                        when (aspectRatio) {
                            StudioAspectRatio.SQUARE -> AspectRatio.SQUARE_1x1
                            StudioAspectRatio.LANDSCAPE -> AspectRatio.LANDSCAPE_16x9
                            StudioAspectRatio.PORTRAIT -> AspectRatio.PORTRAIT_9x16
                        }
                    )
                    .setImageSize(ImageSize.SIZE_1K)
                    .build()
            }
        }
    )

    private suspend fun enhanceVisualPromptWithHydrogen(
        rawPrompt: String,
        hasReferenceImage: Boolean,
        userApiKey: String?
    ): String {
        if (hasReferenceImage || rawPrompt.length >= 140) return rawPrompt
        val directorInstruction = "Rewrite this into one concise, vivid visual image prompt (under 50 words, plain text only, preserve exact subject): \"$rawPrompt\""
        return runCatching {
            withTimeout(8_000L) {
                val refined = if (!userApiKey.isNullOrBlank()) {
                    val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$STORYBOARD_MODEL:generateContent?key=$userApiKey"
                    val payload = JSONObject().put(
                        "contents",
                        JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", directorInstruction))))
                    )
                    val json = executePersonalKeyRest(endpoint, payload)
                    json.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                        ?.optJSONObject(0)?.optString("text").orEmpty().trim()
                } else {
                    promptArtDirectorModel.generateContent(directorInstruction).text?.trim().orEmpty()
                }
                refined.takeIf { it.length in 10..320 } ?: rawPrompt
            }
        }.getOrDefault(rawPrompt)
    }

    private suspend fun generateBitmapWithOptionalFallback(
        prompt: String,
        aspectRatio: StudioAspectRatio,
        referenceBitmap: Bitmap?,
        userApiKey: String?
    ): Bitmap {
        val directedPrompt = enhanceVisualPromptWithHydrogen(prompt, referenceBitmap != null, userApiKey)

        // Linear zero-error model candidates:
        // 1. Gemini 4 Hydrogen (succeeds automatically wherever image modality is enabled)
        // 2. Gemini Nano Banana 2.1 with requested AspectRatio + 1K
        // 3. Gemini Nano Banana 2.1 baseline zero-config
        // 4. Gemini 4 Argon fallback
        // 5. Gemini Nano Banana 2 Lite fallback
        val candidates: List<Pair<String, Boolean>> = listOf(
            IMAGE_HYDROGEN_MODEL to false,
            IMAGE_MODEL to true,
            IMAGE_MODEL to false,
            SECONDARY_IMAGE_MODEL to false,
            FALLBACK_IMAGE_MODEL to false
        )

        if (!userApiKey.isNullOrBlank()) {
            var lastErr: Exception? = null
            for ((idx, spec) in candidates.withIndex()) {
                val (modelName, useCfg) = spec
                try {
                    return generateBitmapViaPersonalKey(
                        apiKey = userApiKey,
                        modelName = modelName,
                        prompt = directedPrompt,
                        aspectRatio = aspectRatio,
                        includeImageConfig = useCfg,
                        referenceBitmap = referenceBitmap
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastErr = e
                    Log.w(TAG, "Personal-key image candidate $modelName (cfg=$useCfg) fallback: ${e.message}")
                    if (idx == candidates.lastIndex) throw e
                }
            }
            throw lastErr ?: IllegalStateException("Image generation failed.")
        }

        var lastError: Exception? = null
        var tokenRefreshed = false
        for ((idx, spec) in candidates.withIndex()) {
            val (modelName, useCfg) = spec
            val model = buildImageModel(modelName, aspectRatio, useCfg)
            suspend fun runOnce(): Bitmap = withTimeout(60_000L) {
                val response = if (referenceBitmap != null) {
                    model.generateContent(
                        content {
                            image(referenceBitmap)
                            text(directedPrompt)
                        }
                    )
                } else {
                    model.generateContent(directedPrompt)
                }
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
                    ?: throw IllegalStateException("No image was returned by $modelName.")
            }

            try {
                return runOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (LeviAiService.isTokenOrAppCheckError(e) && !tokenRefreshed) {
                    tokenRefreshed = true
                    refreshFirebaseTokensQuietly()
                    try {
                        return runOnce()
                    } catch (e2: CancellationException) {
                        throw e2
                    } catch (e2: Exception) {
                        lastError = e2
                    }
                } else {
                    lastError = e
                }
                Log.w(TAG, "Firebase image candidate $modelName (cfg=$useCfg) falling back: ${lastError?.message}")
                if (idx == candidates.lastIndex) {
                    throw lastError ?: e
                }
            }
        }
        throw lastError ?: IllegalStateException("Image generation failed.")
    }

    suspend fun generateImage(
        context: Context,
        prompt: String,
        aspectRatio: StudioAspectRatio = StudioAspectRatio.SQUARE,
        referenceBitmap: Bitmap? = null,
        userApiKey: String? = null
    ): GeneratedStudioMedia {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotBlank()) { "Please describe the image you want to create." }

        val bitmap = generateBitmapWithOptionalFallback(
            prompt = cleanPrompt,
            aspectRatio = aspectRatio,
            referenceBitmap = referenceBitmap,
            userApiKey = userApiKey
        )

        val outFile = withContext(Dispatchers.IO) {
            val dir = PhoneFileSearchHelper.getStudioMediaDir(context)
            val file = File(dir, "levi_image_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            file
        }

        val uri = PhoneFileSearchHelper.getProviderUri(context, outFile)
        return GeneratedStudioMedia(
            file = outFile,
            contentUri = uri,
            mimeType = "image/png",
            isVideo = false,
            prompt = cleanPrompt,
            previewBitmap = bitmap
        )
    }

    suspend fun generateVideo(
        context: Context,
        prompt: String,
        aspectRatio: StudioAspectRatio = StudioAspectRatio.PORTRAIT,
        userApiKey: String? = null,
        onProgress: (String) -> Unit
    ): GeneratedStudioMedia {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotBlank()) { "Please describe the video you want to create." }

        onProgress("Writing 3-scene storyboard (Gemini 4 Hydrogen)…")
        val sbPrompt = "Create a 3-scene cinematic visual storyboard for a short video about: \"$cleanPrompt\". " +
            "Return JSON with key \"scenes\": an array of 3 objects each containing \"visualPrompt\" and \"caption\". " +
            "Maintain consistent subject, lighting, and atmosphere across all 3 scenes."

        val sbJsonText = if (!userApiKey.isNullOrBlank()) {
            val models = listOf(STORYBOARD_MODEL, SECONDARY_STORYBOARD_MODEL, FALLBACK_STORYBOARD_MODEL)
            var result: String? = null
            var lastErr: Exception? = null
            for ((idx, m) in models.withIndex()) {
                try {
                    result = generateJsonViaPersonalKey(userApiKey, m, sbPrompt)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastErr = e
                    if (!LeviAiService.isRecoverableModelFallbackError(e) || idx == models.lastIndex) throw e
                }
            }
            result ?: throw lastErr ?: IllegalStateException("Empty storyboard response.")
        } else {
            try {
                withTimeout(60_000L) {
                    storyboardModel.generateContent(sbPrompt).text
                        ?: throw IllegalStateException("Empty storyboard response.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when {
                    LeviAiService.isTokenOrAppCheckError(e) -> {
                        refreshFirebaseTokensQuietly()
                        withTimeout(60_000L) {
                            storyboardModel.generateContent(sbPrompt).text
                                ?: throw IllegalStateException("Empty storyboard response.")
                        }
                    }
                    LeviAiService.isRecoverableModelFallbackError(e) -> {
                        try {
                            withTimeout(60_000L) {
                                argonStoryboardModel.generateContent(sbPrompt).text
                                    ?: throw IllegalStateException("Empty storyboard response.")
                            }
                        } catch (e2: CancellationException) {
                            throw e2
                        } catch (e2: Exception) {
                            if (LeviAiService.isRecoverableModelFallbackError(e2)) {
                                withTimeout(60_000L) {
                                    fallbackStoryboardModel.generateContent(sbPrompt).text
                                        ?: throw IllegalStateException("Empty storyboard response.")
                                }
                            } else throw e2
                        }
                    }
                    else -> throw e
                }
            }
        }

        val sceneSpecs = runCatching {
            val root = JSONObject(sbJsonText)
            val arr = root.getJSONArray("scenes")
            buildList {
                val count = arr.length().coerceIn(1, 3)
                for (i in 0 until count) {
                    val obj = arr.getJSONObject(i)
                    val vPrompt = obj.optString("visualPrompt", cleanPrompt).ifBlank { cleanPrompt }
                    val caption = obj.optString("caption", "").trim()
                    add(vPrompt to caption)
                }
            }
        }.getOrElse {
            listOf(
                "$cleanPrompt, opening wide establishing shot" to "Opening Scene",
                "$cleanPrompt, dynamic mid-action detail" to "Main Moment",
                "$cleanPrompt, atmospheric closing shot" to "Finale"
            )
        }

        val frames = mutableListOf<VideoSceneFrame>()
        for ((index, spec) in sceneSpecs.withIndex()) {
            onProgress("Synthesizing AI scene ${index + 1} of ${sceneSpecs.size}…")
            val sceneBitmap = try {
                generateBitmapWithOptionalFallback(
                    prompt = spec.first,
                    aspectRatio = aspectRatio,
                    referenceBitmap = null,
                    userApiKey = userApiKey
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video scene generation failed at scene ${index + 1}", e)
                throw e
            }
            frames.add(VideoSceneFrame(bitmap = sceneBitmap, caption = spec.second))
        }

        onProgress("Encoding MP4 video…")
        val outFile = withContext(Dispatchers.IO) {
            val dir = PhoneFileSearchHelper.getStudioMediaDir(context)
            val file = File(dir, "levi_video_${System.currentTimeMillis()}.mp4")
            Mp4VideoEncoder.encodeSlideshowMp4(
                scenes = frames,
                outputFile = file,
                width = aspectRatio.width,
                height = aspectRatio.height
            )
        }

        val uri = PhoneFileSearchHelper.getProviderUri(context, outFile)
        return GeneratedStudioMedia(
            file = outFile,
            contentUri = uri,
            mimeType = "video/mp4",
            isVideo = true,
            prompt = cleanPrompt,
            previewBitmap = frames.firstOrNull()?.bitmap
        )
    }

    private suspend fun generateJsonViaPersonalKey(
        apiKey: String,
        model: String,
        prompt: String
    ): String = withTimeout(60_000L) {
        withContext(Dispatchers.IO) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.7)
                        .put("responseMimeType", "application/json")
                )
            }
            val json = executePersonalKeyRest(endpoint, payload)
            val parts = json.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
            sb.toString().trim().ifEmpty { throw IllegalStateException("Empty storyboard JSON response.") }
        }
    }

    private suspend fun generateBitmapViaPersonalKey(
        apiKey: String,
        modelName: String,
        prompt: String,
        aspectRatio: StudioAspectRatio,
        includeImageConfig: Boolean,
        referenceBitmap: Bitmap?
    ): Bitmap = withTimeout(60_000L) {
        withContext(Dispatchers.IO) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
            val parts = JSONArray()
            if (referenceBitmap != null) {
                val baos = ByteArrayOutputStream()
                referenceBitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                parts.put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP))
                    )
                )
            }
            parts.put(JSONObject().put("text", prompt))

            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                put(
                    "generationConfig",
                    JSONObject().apply {
                        put("responseModalities", JSONArray().put("IMAGE"))
                        if (includeImageConfig) {
                            put(
                                "imageConfig",
                                JSONObject()
                                    .put("aspectRatio", aspectRatio.label)
                                    .put("imageSize", "1K")
                            )
                        }
                    }
                )
            }
            val json = executePersonalKeyRest(endpoint, payload)
            val respParts = json.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            if (respParts != null) {
                for (i in 0 until respParts.length()) {
                    val part = respParts.optJSONObject(i) ?: continue
                    val inlineObj = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                    val b64 = inlineObj?.optString("data").orEmpty()
                    if (b64.isNotBlank()) {
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) return@withContext bmp
                    }
                }
            }
            throw IllegalStateException("No image was returned by $modelName.")
        }
    }

    private fun executePersonalKeyRest(endpoint: String, payload: JSONObject): JSONObject {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 50_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.let { BufferedReader(InputStreamReader(it)).use { br -> br.readText() } }.orEmpty()
            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Gemini API error HTTP $code"
                throw IllegalStateException(errMsg)
            }
            return JSONObject(raw)
        } finally {
            conn.disconnect()
        }
    }
}
