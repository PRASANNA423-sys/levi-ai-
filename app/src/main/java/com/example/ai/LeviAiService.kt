package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.AutomationActionType
import com.example.data.AutomationCategory
import com.example.data.AutomationRoutine
import com.example.data.FamilyItem
import com.example.data.FamilyItemType
import com.example.firebase.ensureTokensReadyForGemini4
import com.example.firebase.refreshFirebaseTokensQuietly
import com.example.voice.DailyScheduleKind
import com.example.voice.IncomingAppMessage
import com.example.voice.MealAnchor
import com.example.voice.MusicPlaybackAction
import com.example.voice.MusicProvider
import com.example.voice.TouchActionType
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GroundingMetadata
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

enum class GroundingMode(val label: String) {
    NONE("Standard"),
    GOOGLE_SEARCH("Google Search"),
    GOOGLE_MAPS("Google Maps")
}

data class WebGroundingSource(
    val title: String,
    val uri: String,
    val domain: String
)

data class MapsGroundingSource(
    val title: String,
    val uri: String,
    val placeId: String? = null
)

data class GroundingBundle(
    val mode: GroundingMode = GroundingMode.NONE,
    val webSources: List<WebGroundingSource> = emptyList(),
    val mapsSources: List<MapsGroundingSource> = emptyList(),
    val searchWidgetHtml: String? = null
) {
    val hasSources: Boolean
        get() = webSources.isNotEmpty() || mapsSources.isNotEmpty() || !searchWidgetHtml.isNullOrBlank()

    fun toConciseSummary(): String? = when {
        mapsSources.isNotEmpty() -> "Grounded with Google Maps (${mapsSources.size} place${if (mapsSources.size == 1) "" else "s"})"
        webSources.isNotEmpty() -> "Grounded with Google Search (${webSources.size} source${if (webSources.size == 1) "" else "s"})"
        else -> null
    }
}

data class GroundedStreamChunk(
    val accumulatedText: String,
    val grounding: GroundingBundle
)

sealed interface LeviCommandIntent {
    data class LocalReply(
        val reply: String,
        val automationName: String? = null,
        val actionSummary: String? = null
    ) : LeviCommandIntent

    data class RunAutomation(
        val routineId: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class CreateAutomation(
        val name: String,
        val triggerPhrase: String,
        val category: AutomationCategory,
        val actionType: AutomationActionType,
        val actionPayload: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class SetAlarm(
        val hour: Int,
        val minute: Int,
        val label: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class SetTimer(
        val seconds: Int,
        val label: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class DialPhone(
        val phoneNumber: String,
        val contactLabel: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class OpenAppOrUrl(
        val target: String,
        val prefillMessage: String?,
        val label: String,
        val spokenConfirmation: String,
        val recipientQuery: String? = null
    ) : LeviCommandIntent

    data class ReadMessages(
        val appFilter: String?,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class AddFamilyItem(
        val title: String,
        val details: String,
        val itemType: FamilyItemType,
        val assignedTo: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class TouchControl(
        val action: TouchActionType,
        val targetText: String?,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class PhoneCallControl(
        val answerCall: Boolean,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class MuteMedia(
        val unmute: Boolean,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class ReadScreen(
        val userPrompt: String
    ) : LeviCommandIntent

    data class SearchFiles(
        val query: String,
        val sendRecipient: String? = null,
        val sendMessage: String? = null,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class GenerateMedia(
        val isVideo: Boolean,
        val prompt: String,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class BlindAssistCommand(
        val start: Boolean,
        val destination: String = "",
        val useFrontCamera: Boolean = false,
        val dualCamera: Boolean = false,
        val spokenConfirmation: String,
        val preferVideoCallUi: Boolean = true,
        val preferEnglish: Boolean = false,
        val initialQuestion: String? = null
    ) : LeviCommandIntent

    data class PlayMusic(
        val provider: MusicProvider,
        val rawQuery: String,
        val languageHint: String?,
        val moodHint: String?,
        val needsClarification: Boolean,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class ControlMediaPlayback(
        val action: MusicPlaybackAction,
        val spokenConfirmation: String
    ) : LeviCommandIntent

    data class AnalyzeProduct(
        val queryHint: String,
        val useLiveCamera: Boolean,
        val inTamil: Boolean
    ) : LeviCommandIntent

    data class ManageDailyRoutine(
        val action: DailyRoutineVoiceAction,
        val itemTitle: String? = null,
        val anchor: MealAnchor? = null,
        val offsetMinutes: Int? = null,
        val fixedHour: Int? = null,
        val fixedMinute: Int? = null,
        val kind: DailyScheduleKind? = null,
        val tamilToggle: Boolean? = null
    ) : LeviCommandIntent

    data class GeneralChat(
        val promptToStream: String
    ) : LeviCommandIntent
}

data class MusicPlayPlan(
    val songTitle: String,
    val artist: String,
    val searchQuery: String,
    val language: String,
    val mood: String,
    val spokenConfirmation: String
)

data class BlindVideoCallAnalysis(
    val spokenTamil: String,
    val spokenEnglish: String,
    val seenItems: List<String> = emptyList(),
    val navigationCue: String = "Looking",
    val isHazardWarning: Boolean = false
)

enum class DailyRoutineVoiceAction {
    ENABLE,
    DISABLE,
    ADD_OR_UPDATE,
    SET_MEAL_TIME,
    SET_TAMIL,
    LIST_TODAY
}

class LeviAiService {

    companion object {
        private const val TAG = "LeviAiService"
        const val PRIMARY_MODEL = "gemini-4-hydrogen"
        const val SECONDARY_MODEL = "gemini-4-argon"
        const val FALLBACK_CHAT_MODEL = "gemini-4-neon"

        const val CHAT_MODEL = PRIMARY_MODEL
        const val ROUTER_MODEL = PRIMARY_MODEL
        const val GROUNDED_MODEL = PRIMARY_MODEL
        const val TRANSCRIBE_MODEL = PRIMARY_MODEL
        const val VOICE_MODEL = PRIMARY_MODEL

        private val MAPS_KEYWORDS = listOf(
            "near me", "nearby", "closest", "nearest", "directions to", "route to",
            "distance to", "how far is", "where is", "restaurants in", "cafes in",
            "coffee shop", "coffee shops", "hospital", "pharmacy", "gas station",
            "airport", "hotels in", "places to eat", "places to visit", "park near",
            "google maps", "address of", "open now near"
        )

        private val SEARCH_KEYWORDS = listOf(
            "latest", "today", "current", "news", "weather", "forecast", "price of",
            "stock price", "score", "who won", "search", "look up", "release date",
            "what happened", "trending", "live update", "standings", "exchange rate",
            "2025", "2026"
        )

        private val ACTION_HINT_KEYWORDS = listOf(
            "open ", "launch ", "start ", "go to ", "call ", "dial ", "phone ",
            "alarm", "timer", "countdown", "read ", "message", "notification",
            "send ", "text ", "chat ", "whatsapp", "instagram", "facebook", "messenger", "youtube", "spotify", "amazon music",
            "play music", "play song", "play a song", "pause music", "next song", "previous song", "skip song",
            "camera", "settings", "create routine", "make routine", "add automation",
            "remind", "add task", "grocery", "broadcast", "announce", "family board",
            "scroll ", "swipe ", "tap ", "click ", "press ", "go back", "go home", "screenshot", "type ", "unlock ",
            "pick the call", "answer call", "attend the call", "end the call", "hang up", "mute ", "unmute ",
            "find file", "find doc", "search file", "search pdf", "generate image", "generate video",
            "blind assist", "surroundings", "guide me", "video call", "what do you see", "look at this",
            "analysis the product", "analyze the product", "analyze product", "search this tablet", "scan this tablet",
            "daily schedule", "daily routine", "after breakfast", "after lunch", "after dinner"
        )

        fun isQuotaError(error: Throwable): Boolean {
            val msg = generateSequence(error) { it.cause }
                .mapNotNull { it.message }
                .joinToString(" ")
                .lowercase()
            return msg.contains("quota") ||
                msg.contains("429") ||
                msg.contains("rate limit") ||
                msg.contains("rate-limit") ||
                msg.contains("resource_exhausted") ||
                msg.contains("exceeded")
        }

        fun isModelUnavailableOrBillingError(error: Throwable): Boolean {
            val msg = generateSequence(error) { it.cause }
                .mapNotNull { it.message }
                .joinToString(" ")
                .lowercase()
            return msg.contains("billing") ||
                msg.contains("blaze") ||
                msg.contains("not found") ||
                msg.contains("404") ||
                msg.contains("not supported") ||
                msg.contains("unsupported") ||
                msg.contains("invalid argument") ||
                msg.contains("http 400") ||
                msg.contains("code: 400") ||
                msg.contains("status: 400")
        }

        fun isRecoverableModelFallbackError(error: Throwable): Boolean =
            isQuotaError(error) || isModelUnavailableOrBillingError(error)

        fun isTokenOrAppCheckError(error: Throwable): Boolean {
            val msg = generateSequence(error) { it.cause }
                .flatMap { listOfNotNull(it::class.java.simpleName, it.message).asSequence() }
                .joinToString(" ")
                .lowercase()
            return msg.contains("appcheck") ||
                msg.contains("app check") ||
                msg.contains("app_check") ||
                msg.contains("attestation") ||
                msg.contains("http 403") ||
                msg.contains("403 forbidden") ||
                msg.contains("status: 403") ||
                msg.contains("code: 403") ||
                msg.contains("unauthenticated") ||
                msg.contains("invalid token") ||
                msg.contains("token expired") ||
                msg.contains("token is expired") ||
                msg.contains("no longer valid") ||
                msg.contains("firebaseauthinvalid")
        }

        fun formatFriendlyAiError(error: Throwable): String {
            if (isQuotaError(error)) {
                return "Daily free-tier AI limit reached for this project. Enable Pay-as-you-go (Blaze) billing on your Firebase project for 10,000+ users, or add your own Gemini API key in Settings → AI Quota & API Key."
            }
            if (isTokenOrAppCheckError(error)) {
                return "Firebase App Check or Auth token verification failed. Tap Verify & Refresh Firebase Tokens in Settings → System Modules, install a Release build, or add your own Gemini API key in Settings."
            }
            return error.localizedMessage?.take(220) ?: "Levi AI encountered a connection error."
        }

        fun shouldRunIntentRouter(
            cleanedCommand: String,
            automations: List<AutomationRoutine>,
            groundingOverride: GroundingMode? = null
        ): Boolean {
            if (groundingOverride == GroundingMode.GOOGLE_SEARCH || groundingOverride == GroundingMode.GOOGLE_MAPS) {
                return false
            }
            val lower = cleanedCommand.trim().lowercase()
            if (lower.isEmpty()) return false
            if (ACTION_HINT_KEYWORDS.any { lower.contains(it) }) return true
            return automations.any { routine ->
                routine.enabled && routine.triggerPhrase.isNotBlank() &&
                    (lower.contains(routine.triggerPhrase.lowercase()) ||
                        routine.triggerPhrase.lowercase().contains(lower))
            }
        }

        fun classifyGroundingMode(prompt: String, overrideMode: GroundingMode? = null): GroundingMode {
            if (overrideMode != null && overrideMode != GroundingMode.NONE) {
                return overrideMode
            }
            val lower = prompt.trim().lowercase()
            if (MAPS_KEYWORDS.any { lower.contains(it) }) {
                return GroundingMode.GOOGLE_MAPS
            }
            if (SEARCH_KEYWORDS.any { lower.contains(it) }) {
                return GroundingMode.GOOGLE_SEARCH
            }
            return GroundingMode.NONE
        }

        fun extractGroundingBundle(
            mode: GroundingMode,
            metadata: GroundingMetadata?
        ): GroundingBundle {
            if (metadata == null) return GroundingBundle(mode = mode)
            val webItems = metadata.groundingChunks
                .mapNotNull { it.web }
                .map { Triple(it.uri, it.title, it.domain) }
            val mapsItems = metadata.groundingChunks
                .mapNotNull { it.maps }
                .map { Triple(it.uri, it.title, it.placeId) }
            return buildGroundingBundle(
                mode = mode,
                webItems = webItems,
                mapsItems = mapsItems,
                searchWidgetHtml = metadata.searchEntryPoint?.renderedContent
            )
        }

        internal fun buildGroundingBundle(
            mode: GroundingMode,
            webItems: List<Triple<String?, String?, String?>>,
            mapsItems: List<Triple<String?, String?, String?>>,
            searchWidgetHtml: String?
        ): GroundingBundle {
            val webSources = webItems
                .mapNotNull { (rawUri, rawTitle, rawDomain) ->
                    val uri = rawUri?.trim().orEmpty()
                    if (uri.isBlank()) return@mapNotNull null
                    val domain = rawDomain?.trim().orEmpty().ifBlank {
                        uri.removePrefix("https://").removePrefix("http://").substringBefore("/")
                    }
                    val title = rawTitle?.trim().orEmpty().ifBlank { domain }
                    WebGroundingSource(title = title, uri = uri, domain = domain)
                }
                .distinctBy { it.uri }

            val mapsSources = mapsItems
                .mapNotNull { (rawUri, rawTitle, placeId) ->
                    val uri = rawUri?.trim().orEmpty()
                    val title = rawTitle?.trim().orEmpty()
                    if (uri.isBlank() && title.isBlank()) return@mapNotNull null
                    val safeUri = uri.ifBlank {
                        "https://www.google.com/maps/search/?api=1&query=${java.net.URLEncoder.encode(title, "UTF-8")}"
                    }
                    MapsGroundingSource(
                        title = title.ifBlank { "View on Google Maps" },
                        uri = safeUri,
                        placeId = placeId
                    )
                }
                .distinctBy { it.uri + "|" + it.title }

            return GroundingBundle(
                mode = mode,
                webSources = webSources,
                mapsSources = mapsSources,
                searchWidgetHtml = searchWidgetHtml?.takeIf { it.isNotBlank() }
            )
        }
    }

    private val intentSchema = Schema.obj(
        properties = mapOf(
            "intentType" to Schema.enumeration(
                values = listOf(
                    "RUN_AUTOMATION",
                    "CREATE_AUTOMATION",
                    "SET_ALARM",
                    "SET_TIMER",
                    "DIAL_PHONE",
                    "OPEN_APP_URL",
                    "READ_MESSAGES",
                    "ADD_FAMILY_ITEM",
                    "TOUCH_CONTROL",
                    "GENERAL_CHAT"
                ),
                description = "The classified user command intent."
            ),
            "matchedAutomationId" to Schema.string(
                description = "ID of existing AutomationRoutine if intentType is RUN_AUTOMATION.",
                nullable = true
            ),
            "automationName" to Schema.string(
                description = "Short name when creating a new automation.",
                nullable = true
            ),
            "triggerPhrase" to Schema.string(
                description = "Voice phrase that triggers the new automation.",
                nullable = true
            ),
            "category" to Schema.string(
                description = "One of MORNING, HOME, FAMILY, FOCUS, ALARM, CUSTOM.",
                nullable = true
            ),
            "actionType" to Schema.string(
                description = "One of AI_BRIEFING, SET_ALARM, FAMILY_BROADCAST, OPEN_APP_URL, TIMER_REMINDER, PHONE_CALL, READ_MESSAGES, MULTI_STEP.",
                nullable = true
            ),
            "actionPayload" to Schema.string(
                description = "Payload for automation (e.g. HH:mm|Label for alarm, seconds|Label for timer, phone number, app name/URL, or broadcast text).",
                nullable = true
            ),
            "alarmHour" to Schema.integer(description = "0-23 hour for SET_ALARM", nullable = true),
            "alarmMinute" to Schema.integer(description = "0-59 minute for SET_ALARM", nullable = true),
            "timerSeconds" to Schema.integer(description = "Duration in seconds for SET_TIMER", nullable = true),
            "phoneNumber" to Schema.string(description = "Phone digits if provided for DIAL_PHONE", nullable = true),
            "url" to Schema.string(description = "App name (whatsapp, instagram, facebook, messenger) or HTTPS URL for OPEN_APP_URL", nullable = true),
            "recipientName" to Schema.string(description = "Optional contact name or phone number for WhatsApp chat when intentType is OPEN_APP_URL", nullable = true),
            "prefillMessage" to Schema.string(description = "Optional message text to pre-fill in WhatsApp compose", nullable = true),
            "appFilter" to Schema.string(description = "Optional app name filter for READ_MESSAGES (WhatsApp, Instagram, Facebook, Messenger)", nullable = true),
            "itemTitle" to Schema.string(description = "Title or contact label", nullable = true),
            "itemDetails" to Schema.string(description = "Details for ADD_FAMILY_ITEM", nullable = true),
            "itemType" to Schema.string(description = "TASK, REMINDER, BROADCAST, or AUTOMATION", nullable = true),
            "assignedTo" to Schema.string(description = "Family member label such as Everyone, Mom, Dad, Kids", nullable = true),
            "spokenConfirmation" to Schema.string(
                description = "Concise, warm 1-2 sentence spoken response from Levi AI confirming the action."
            )
        ),
        optionalProperties = listOf(
            "matchedAutomationId",
            "automationName",
            "triggerPhrase",
            "category",
            "actionType",
            "actionPayload",
            "alarmHour",
            "alarmMinute",
            "timerSeconds",
            "phoneNumber",
            "url",
            "recipientName",
            "prefillMessage",
            "appFilter",
            "itemTitle",
            "itemDetails",
            "itemType",
            "assignedTo"
        )
    )

    private val routerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = ROUTER_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = intentSchema
                temperature = 0.2f
            }
        )
    }

    private val argonRouterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = intentSchema
                temperature = 0.2f
            }
        )
    }

    private val fallbackRouterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_CHAT_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = intentSchema
                temperature = 0.2f
            }
        )
    }

    private val musicPlanSchema = Schema.obj(
        properties = mapOf(
            "songTitle" to Schema.string(description = "Specific well-known song or playlist title matching the mood and language"),
            "artist" to Schema.string(description = "Primary singer or composer name"),
            "searchQuery" to Schema.string(description = "Clean search query string for Spotify or Amazon Music"),
            "language" to Schema.string(description = "Song language matching user request (e.g. Tamil or English)"),
            "mood" to Schema.string(description = "Detected mood label (e.g. Happy, Chill, Sad, Workout, Devotional, Melody)"),
            "spokenConfirmation" to Schema.string(description = "Natural 1-sentence confirmation announcing the song and mood without mentioning any external assistant brand")
        )
    )

    private val musicPlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = musicPlanSchema
                temperature = 0.4f
            }
        )
    }

    private val argonMusicPlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = musicPlanSchema
                temperature = 0.4f
            }
        )
    }

    private val videoCallSchema = Schema.obj(
        properties = mapOf(
            "spokenTamil" to Schema.string(description = "One clear sentence in simple everyday spoken Tamil describing what items are seen and directional guidance"),
            "spokenEnglish" to Schema.string(description = "One clear natural sentence in English describing seen items, obstacles, or answering the user's question"),
            "seenItems" to Schema.array(
                items = Schema.string(description = "Short 1-3 word object label visible in the frame"),
                description = "Up to 4 main items or obstacles visible right now"
            ),
            "navigationCue" to Schema.string(description = "Short cue badge such as Clear Path, Turn Left, Turn Right, Obstacle Ahead, or Item Identified"),
            "isHazardWarning" to Schema.boolean(description = "True if stairs, traffic, sharp obstacle, or immediate collision hazard is visible ahead")
        )
    )

    private val videoCallVisionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = videoCallSchema
                temperature = 0.25f
            }
        )
    }

    private val argonVideoCallVisionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = videoCallSchema
                temperature = 0.25f
            }
        )
    }

    private val conversationalModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = generationConfig {
                temperature = 0.65f
            }
        )
    }

    private val argonConversationalModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            generationConfig = generationConfig {
                temperature = 0.65f
            }
        )
    }

    private val fallbackChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_CHAT_MODEL,
            generationConfig = generationConfig {
                temperature = 0.65f
            }
        )
    }

    private val searchGroundedModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            tools = listOf(Tool.googleSearch()),
            generationConfig = generationConfig {
                temperature = 0.4f
            }
        )
    }

    private val argonSearchGroundedModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            tools = listOf(Tool.googleSearch()),
            generationConfig = generationConfig {
                temperature = 0.4f
            }
        )
    }

    private val mapsGroundedModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            tools = listOf(Tool.googleMaps()),
            generationConfig = generationConfig {
                temperature = 0.3f
            }
        )
    }

    private val argonMapsGroundedModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            tools = listOf(Tool.googleMaps()),
            generationConfig = generationConfig {
                temperature = 0.3f
            }
        )
    }

    private val transcriptionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = VOICE_MODEL,
            generationConfig = generationConfig {
                temperature = 0.0f
            }
        )
    }

    private val argonTranscriptionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = SECONDARY_MODEL,
            generationConfig = generationConfig {
                temperature = 0.0f
            }
        )
    }

    fun tryLocalCommandMatch(
        userCommand: String,
        wakePhrase: String
    ): LeviCommandIntent? {
        val stripped = userCommand
            .replace(wakePhrase, "", ignoreCase = true)
            .trim()
        val normalizedRaw = userCommand.trim().lowercase().trimEnd('.', '!', '?')
        val normalizedWake = wakePhrase.trim().lowercase()

        // 0. Zero-quota instant responses for wake calls, greetings, thanks, and help
        if (stripped.isEmpty() ||
            normalizedRaw == normalizedWake ||
            normalizedRaw in setOf("hey levi", "hi levi", "ok levi", "levi")
        ) {
            return LeviCommandIntent.LocalReply(
                reply = "I'm listening. Ask me anything, search the web, find places on Maps, or tell me to open WhatsApp, Instagram, set a timer, or read your messages.",
                automationName = "Ready",
                actionSummary = "Instant wake response"
            )
        }

        val cleaned = stripped.ifBlank { userCommand.trim() }
        val lower = cleaned.lowercase().trimEnd('.', '!', '?')

        if (lower in setOf("hi", "hello", "hey", "yo", "good afternoon", "good evening")) {
            return LeviCommandIntent.LocalReply(
                reply = "Hello! How can I help you today?"
            )
        }
        if (lower in setOf("thanks", "thank you", "thx", "cool thanks")) {
            return LeviCommandIntent.LocalReply(
                reply = "You're welcome! Let me know anytime you need anything."
            )
        }
        if (lower == "help" || lower == "what can you do") {
            return LeviCommandIntent.LocalReply(
                reply = "I can open WhatsApp, Instagram, Facebook, Messenger, Maps, Camera, or Settings, dial phone numbers, set alarms and timers, read permitted notifications aloud, manage your Family Hub, search the web, and find places on Google Maps."
            )
        }

        // 0b. Incoming / Active Phone Call Control ("pick the call", "attend the call", "end the call")
        parsePhoneCallControlCommand(cleaned)?.let { return it }

        // 0c. Blind / Low-Vision Tamil Live Guidance ("blind assist", "i want go kitchen", "stop blind assist")
        parseBlindAssistCommand(cleaned)?.let { return it }

        // 0d. Mute / Unmute Facebook Reels & Media Audio
        parseMuteMediaCommand(cleaned)?.let { return it }

        // 0e. Phone File / Doc / PDF Search & WhatsApp File+Text Send
        parseFileSearchOrSendCommand(cleaned)?.let { return it }

        // 0f. AI Image & Video Generation
        parseGenerateMediaCommand(cleaned)?.let { return it }

        // 0g. On-screen Page / Message Reader (Accessibility)
        parseReadScreenCommand(cleaned)?.let { return it }

        // 0h. Product & Tablet Background Research (Camera / Live Footage + Search Grounding)
        parseProductAnalysisCommand(cleaned)?.let { return it }

        // 0i. Opt-In Real-Time Daily Meal & Tablet Routine Scheduler (English + Tamil)
        parseDailyRoutineCommand(cleaned)?.let { return it }

        // 0j. Music Playback Controls ("pause music", "next song", "previous song")
        parseMediaControlCommand(cleaned)?.let { return it }

        // 0k. Amazon Music & Spotify Smart Music Agent (asks song/mood if unspecified, or resolves Tamil/English mood)
        parseMusicCommand(cleaned)?.let { return it }

        // 1. Specific WhatsApp Contact Chat & Message Match (checked before generic "open whatsapp")
        parseWhatsAppCommand(cleaned)?.let { return it }

        // 1b. Read Messages / Notifications (checked before generic app opens)
        if ((lower.contains("read") || lower.contains("check")) &&
            (lower.contains("message") || lower.contains("notification") || lower.contains("whatsapp") ||
                lower.contains("instagram") || lower.contains("facebook") || lower.contains("messenger") || lower.contains("sms"))
        ) {
            val filter = when {
                lower.contains("whatsapp") -> "WhatsApp"
                lower.contains("instagram") || lower.contains("insta") -> "Instagram"
                lower.contains("messenger") -> "Messenger"
                lower.contains("facebook") -> "Facebook"
                lower.contains("sms") || lower.contains("text") -> "Messages"
                else -> null
            }
            return LeviCommandIntent.ReadMessages(
                appFilter = filter,
                spokenConfirmation = "Checking your recent messages."
            )
        }

        // 1c. Direct App Launches (WhatsApp, Instagram, Facebook, Messenger, YouTube, Maps, Camera, Settings, Messages)
        val appAliases = listOf(
            "whatsapp" to "WhatsApp",
            "instagram" to "Instagram",
            "insta" to "Instagram",
            "messenger" to "Messenger",
            "facebook" to "Facebook",
            "youtube" to "YouTube",
            "google maps" to "Google Maps",
            "maps" to "Google Maps",
            "camera" to "Camera",
            "settings" to "Settings",
            "chrome" to "Chrome",
            "sms" to "Messages"
        )
        val isOpenCommand = lower.startsWith("open ") ||
            lower.startsWith("launch ") ||
            lower.startsWith("start ") ||
            lower.startsWith("go to ")
        if (isOpenCommand) {
            val targetApp = appAliases.firstOrNull { (key, _) -> lower.contains(key) }
            if (targetApp != null) {
                return LeviCommandIntent.OpenAppOrUrl(
                    target = targetApp.first,
                    prefillMessage = null,
                    label = targetApp.second,
                    spokenConfirmation = "Opening ${targetApp.second}."
                )
            }
        }

        // 3. Phone Call / Dialer
        val callPrefixMatch = Regex(
            """^(?:make\s+a\s+call\s+to|place\s+a\s+call\s+to|call|dial|phone)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(cleaned.trim().trimEnd('.', '!', '?'))
        if (callPrefixMatch != null) {
            val rawTarget = callPrefixMatch.groupValues[1]
                .replace(Regex("""\s+please$""", RegexOption.IGNORE_CASE), "")
                .trim()
            val digits = rawTarget.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
            val hasLetters = rawTarget.any { it.isLetter() }
            val phoneParam = if (!hasLetters && digits.isNotBlank()) digits else ""
            val label = rawTarget.ifBlank { "Phone" }
            return LeviCommandIntent.DialPhone(
                phoneNumber = phoneParam,
                contactLabel = label,
                spokenConfirmation = "Calling $label."
            )
        }

        // 4. Quick Timer ("set a timer for 5 minutes" / "timer 30 seconds")
        val timerMatch = Regex("""(?:timer|countdown).*?(\d+)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)\b""").find(lower)
        if (timerMatch != null) {
            val amount = timerMatch.groupValues[1].toIntOrNull() ?: 5
            val unit = timerMatch.groupValues[2]
            val seconds = when {
                unit.startsWith("h") -> amount * 3600
                unit.startsWith("m") -> amount * 60
                else -> amount
            }.coerceIn(5, 86400)
            return LeviCommandIntent.SetTimer(
                seconds = seconds,
                label = "Levi Timer",
                spokenConfirmation = "Starting a $amount $unit timer."
            )
        }

        // 5. Quick Alarm ("set alarm for 7:30" / "alarm 6 am")
        if (lower.contains("alarm")) {
            val timeMatch = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""").find(lower)
            if (timeMatch != null) {
                var hour = timeMatch.groupValues[1].toIntOrNull() ?: 7
                val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
                val ampm = timeMatch.groupValues[3]
                if (ampm == "pm" && hour in 1..11) hour += 12
                if (ampm == "am" && hour == 12) hour = 0
                return LeviCommandIntent.SetAlarm(
                    hour = hour.coerceIn(0, 23),
                    minute = minute.coerceIn(0, 59),
                    label = "Levi Alarm",
                    spokenConfirmation = String.format("Setting your alarm for %02d:%02d.", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
                )
            }
        }

        // 6. Voice Touch & Screen Navigation Control
        parseTouchControlCommand(cleaned)?.let { return it }

        return null
    }

    fun parsePhoneCallControlCommand(cleanedCommand: String): LeviCommandIntent.PhoneCallControl? {
        val lower = cleanedCommand.trim().lowercase().trimEnd('.', '!', '?')
        if (lower.isEmpty()) return null
        val answerMatches = listOf(
            "pick the call", "pick up the call", "pick call", "pic the call",
            "answer the call", "answer call", "attend the call", "accept the call", "accept call"
        )
        if (answerMatches.any { lower == it || lower.contains(it) }) {
            return LeviCommandIntent.PhoneCallControl(answerCall = true, spokenConfirmation = "Picking up the call.")
        }
        val endMatches = listOf(
            "end the call", "end call", "cut the call", "hang up", "disconnect the call", "reject the call", "decline the call"
        )
        if (endMatches.any { lower == it || lower.contains(it) }) {
            return LeviCommandIntent.PhoneCallControl(answerCall = false, spokenConfirmation = "Ending the call.")
        }
        return null
    }

    fun parseMediaControlCommand(cleanedCommand: String): LeviCommandIntent.ControlMediaPlayback? {
        val lower = cleanedCommand.trim().lowercase().trimEnd('.', '!', '?')
        if (lower.isEmpty()) return null
        return when {
            lower in setOf("next song", "next track", "skip song", "skip track", "play next song", "play next track") ||
                lower.contains("next song") || lower.contains("next track") ->
                LeviCommandIntent.ControlMediaPlayback(
                    action = MusicPlaybackAction.NEXT,
                    spokenConfirmation = "Skipping to the next track."
                )
            lower in setOf("previous song", "previous track", "last song", "play previous song") ||
                lower.contains("previous song") || lower.contains("previous track") ->
                LeviCommandIntent.ControlMediaPlayback(
                    action = MusicPlaybackAction.PREVIOUS,
                    spokenConfirmation = "Going back to the previous track."
                )
            lower in setOf("pause music", "pause song", "pause the song", "pause spotify", "pause amazon music") ||
                lower.startsWith("pause song") || lower.startsWith("pause music") ->
                LeviCommandIntent.ControlMediaPlayback(
                    action = MusicPlaybackAction.PAUSE,
                    spokenConfirmation = "Pausing music playback."
                )
            lower in setOf("resume music", "resume song", "continue music", "continue song", "resume spotify", "resume amazon music") ->
                LeviCommandIntent.ControlMediaPlayback(
                    action = MusicPlaybackAction.RESUME,
                    spokenConfirmation = "Resuming music playback."
                )
            lower in setOf("stop music", "stop song", "stop the song", "stop playing music") ->
                LeviCommandIntent.ControlMediaPlayback(
                    action = MusicPlaybackAction.STOP,
                    spokenConfirmation = "Stopping music playback."
                )
            else -> null
        }
    }

    fun parseMusicCommand(cleanedCommand: String): LeviCommandIntent.PlayMusic? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (lower.isEmpty()) return null

        val mentionsAmazonMusic = lower.contains("amazon music") || lower.contains("amazon mp3")
        val mentionsSpotify = lower.contains("spotify")
        val mentionsPlayMusicVerb = Regex(
            """^(?:play|put\s+on|listen\s+to|start)\s+(?:a\s+|some\s+|the\s+)?(?:song|songs|music|track|tracks|playlist|melody|beats?)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(trimmed) ||
            Regex(
                """^(?:play)\s+.+?\b(?:song|songs|music|mood)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(trimmed)

        if (!mentionsAmazonMusic && !mentionsSpotify && !mentionsPlayMusicVerb) {
            return null
        }
        // Let "read spotify" or notification queries pass elsewhere if any
        if (lower.startsWith("read ") || lower.startsWith("check ")) return null

        val provider = when {
            mentionsAmazonMusic -> MusicProvider.AMAZON_MUSIC
            mentionsSpotify -> MusicProvider.SPOTIFY
            else -> MusicProvider.ANY
        }

        val languageHint = when {
            lower.contains("tamil") || trimmed.contains("தமிழ்") || lower.contains("kollywood") -> "Tamil"
            lower.contains("english") || lower.contains("hollywood") || lower.contains("western") -> "English"
            lower.contains("hindi") || lower.contains("bollywood") -> "Hindi"
            lower.contains("malayalam") -> "Malayalam"
            lower.contains("telugu") -> "Telugu"
            else -> null
        }

        val knownMoods = listOf(
            "happy", "sad", "chill", "calm", "relax", "relaxing", "peaceful", "party",
            "dance", "workout", "gym", "running", "romantic", "love", "melody", "devotional",
            "bhakti", "focus", "study", "lofi", "lo-fi", "sleep", "night", "morning",
            "energetic", "upbeat", "vibe", "feel good", "90s", "retro", "travel", "drive"
        )
        val moodHint = knownMoods.firstOrNull { lower.contains(it) }

        val stripped = trimmed
            .replace(Regex("""^(?:hey\s+levi|ok\s+levi|levi)\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:open|launch|start|use|play|put\s+on|listen\s+to|find|suggest|take|choose)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:amazon\s+music|amazon\s+mp3|spotify|music\s+app|app)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:and|on|in|via|with|for|me|my|a|an|the|some|please|to)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:songs?|music|tracks?|playlists?|moode?)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',', ':', '-')

        val hasConcreteRequest = stripped.isNotBlank() || languageHint != null || moodHint != null
        return if (!hasConcreteRequest) {
            val appName = if (provider == MusicProvider.ANY) "Spotify or Amazon Music" else provider.label
            LeviCommandIntent.PlayMusic(
                provider = provider,
                rawQuery = "",
                languageHint = null,
                moodHint = null,
                needsClarification = true,
                spokenConfirmation = "Which song would you like me to play on $appName, or what mood are you in? Tell me a mood and language like Tamil chill or English hits."
            )
        } else {
            val finalQuery = listOfNotNull(
                stripped.takeIf { it.isNotBlank() },
                languageHint?.takeIf { !stripped.contains(it, ignoreCase = true) },
                moodHint?.takeIf { !stripped.contains(it, ignoreCase = true) }
            ).joinToString(" ").ifBlank { trimmed }
            LeviCommandIntent.PlayMusic(
                provider = provider,
                rawQuery = finalQuery,
                languageHint = languageHint,
                moodHint = moodHint,
                needsClarification = false,
                spokenConfirmation = "Finding the right ${languageHint ?: ""} ${moodHint ?: "song"} for you on ${provider.label}.".replace(Regex("\\s+"), " ").trim()
            )
        }
    }

    fun parseBlindAssistCommand(cleanedCommand: String): LeviCommandIntent.BlindAssistCommand? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (lower.isEmpty()) return null

        if (lower in setOf(
                "stop blind assist",
                "stop tamil guide",
                "stop camera guide",
                "stop video call",
                "end video call",
                "stop camera assistant",
                "stop guiding",
                "stop guidance",
                "stop surroundings",
                "stop navigation",
                "blind assist stop",
                "நிறுத்து",
                "ஸ்டாப்"
            )
        ) {
            return LeviCommandIntent.BlindAssistCommand(
                start = false,
                spokenConfirmation = "Stopping live camera assistant."
            )
        }

        val useFront = lower.contains("front camera") || lower.contains("selfie camera")
        val dualCam = lower.contains("both camera") || lower.contains("front and rear") || lower.contains("dual camera")
        val silentOnly = lower.contains("without camera") || lower.contains("silent mode") || lower.contains("audio only")
        val preferEnglish = lower.contains("in english") || lower.contains("english guide")

        val destRegex = Regex(
            """^(?:i\s+want\s+(?:to\s+)?go\s+(?:to\s+)?(?:the\s+)?|guide\s+me\s+to\s+(?:the\s+)?|help\s+me\s+(?:walk|go)\s+to\s+(?:the\s+)?|take\s+me\s+to\s+(?:the\s+)?)(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (destRegex != null) {
            val dest = destRegex.groupValues[1].trim()
            if (dest.isNotEmpty() && !dest.contains("whatsapp") && !dest.contains("instagram") && !dest.contains("settings")) {
                return LeviCommandIntent.BlindAssistCommand(
                    start = true,
                    destination = dest,
                    useFrontCamera = useFront,
                    dualCamera = dualCam,
                    spokenConfirmation = "Starting live camera guidance toward $dest.",
                    preferVideoCallUi = !silentOnly,
                    preferEnglish = preferEnglish
                )
            }
        }

        val videoVisionTriggers = listOf(
            "blind assist", "blindness guidance", "what is around me", "what's around me",
            "surrounding", "help me walk", "tamil guide", "describe around",
            "video call", "camera assistant", "camera guide", "open camera ai",
            "what do you see", "what are you seeing", "what is in front of me", "what's in front of me",
            "look at this", "look through my camera", "identify what you see", "tell me what you see"
        )
        if (videoVisionTriggers.any { lower.contains(it) }) {
            val isDirectQuestion = lower.contains("what is") || lower.contains("what's") ||
                lower.contains("what do you see") || lower.contains("look at this") ||
                lower.contains("tell me what") || lower.contains("identify")
            return LeviCommandIntent.BlindAssistCommand(
                start = true,
                destination = "",
                useFrontCamera = useFront,
                dualCamera = dualCam,
                spokenConfirmation = "Starting live camera vision assistant. Say stop anytime.",
                preferVideoCallUi = !silentOnly,
                preferEnglish = preferEnglish,
                initialQuestion = if (isDirectQuestion) trimmed else null
            )
        }
        return null
    }

    fun parseMuteMediaCommand(cleanedCommand: String): LeviCommandIntent.MuteMedia? {
        val lower = cleanedCommand.trim().lowercase().trimEnd('.', '!', '?')
        if (lower.isEmpty()) return null
        if (lower.contains("unmute") && (lower.contains("reel") || lower.contains("facebook") || lower.contains("audio") || lower.contains("video") || lower.contains("sound") || lower == "unmute")) {
            return LeviCommandIntent.MuteMedia(unmute = true, spokenConfirmation = "Unmuting audio.")
        }
        if ((lower.contains("mute") || lower.contains("silence audio")) &&
            (lower.contains("reel") || lower.contains("facebook") || lower.contains("instagram") ||
                lower.contains("audio") || lower.contains("video") || lower.contains("sound") || lower == "mute")
        ) {
            return LeviCommandIntent.MuteMedia(unmute = false, spokenConfirmation = "Muting reel audio.")
        }
        return null
    }

    fun parseFileSearchOrSendCommand(cleanedCommand: String): LeviCommandIntent.SearchFiles? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (lower.isEmpty()) return null

        // "send <file/doc/pdf/image> to <person> on whatsapp [saying <msg>]"
        val sendFileMatch = Regex(
            """^(?:send|share)\s+(?:the\s+|my\s+)?(.+?\.(?:pdf|docx?|xlsx?|pptx?|txt|png|jpe?g|mp4)|(?:pdf|doc|document|file|resume|invoice|certificate|image|photo|video)[^to]*?)\s+to\s+(.+?)\s+(?:on|in|via)\s+whatsapp(?:\s+(?:saying|with|and\s+say|message|:)\s+(.+))?$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sendFileMatch != null) {
            val fileQuery = sendFileMatch.groupValues[1].trim()
            val recipient = sendFileMatch.groupValues[2].trim()
            val msg = sendFileMatch.groupValues[3].trim().takeIf { it.isNotEmpty() }
            if (fileQuery.isNotBlank() && recipient.isNotBlank()) {
                return LeviCommandIntent.SearchFiles(
                    query = fileQuery,
                    sendRecipient = recipient,
                    sendMessage = msg,
                    spokenConfirmation = "Searching your files for $fileQuery to send to $recipient on WhatsApp."
                )
            }
        }

        // "find file <name>" / "search doc <name>" / "find <name> pdf"
        val searchMatch = Regex(
            """^(?:find|search(?:\s+for)?|look\s+for|show)\s+(?:my\s+|the\s+)?(?:files?|docs?|documents?|pdfs?)\s*(?:named|called|about|for)?\s*(.*)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (searchMatch != null) {
            val q = searchMatch.groupValues[1].trim()
            return LeviCommandIntent.SearchFiles(
                query = q.ifBlank { "all" },
                spokenConfirmation = if (q.isNotBlank()) "Searching your phone folders for $q." else "Showing your recent phone files."
            )
        }

        val namedPdfMatch = Regex(
            """^(?:find|search(?:\s+for)?|show)\s+(?:my\s+|the\s+)?(.+?\s+(?:pdf|doc|document|file|resume|invoice|sheet))\b.*$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (namedPdfMatch != null) {
            val q = namedPdfMatch.groupValues[1].trim()
            return LeviCommandIntent.SearchFiles(
                query = q,
                spokenConfirmation = "Searching your phone folders for $q."
            )
        }
        return null
    }

    fun parseGenerateMediaCommand(cleanedCommand: String): LeviCommandIntent.GenerateMedia? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val videoMatch = Regex(
            """^(?:generate|create|make)\s+(?:a\s+|an\s+)?(?:short\s+)?video\s+(?:of|about|for|showing)?\s*(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (videoMatch != null) {
            val p = videoMatch.groupValues[1].trim()
            if (p.isNotEmpty()) {
                return LeviCommandIntent.GenerateMedia(
                    isVideo = true,
                    prompt = p,
                    spokenConfirmation = "Generating your AI video in Studio."
                )
            }
        }

        val imgMatch = Regex(
            """^(?:generate|create|make|draw)\s+(?:a\s+|an\s+)?(?:ai\s+)?(?:image|picture|photo|art|wallpaper)\s+(?:of|about|for|showing)?\s*(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (imgMatch != null) {
            val p = imgMatch.groupValues[1].trim()
            if (p.isNotEmpty()) {
                return LeviCommandIntent.GenerateMedia(
                    isVideo = false,
                    prompt = p,
                    spokenConfirmation = "Generating your AI image in Studio."
                )
            }
        }
        return null
    }

    fun parseReadScreenCommand(cleanedCommand: String): LeviCommandIntent.ReadScreen? {
        val lower = cleanedCommand.trim().lowercase().trimEnd('.', '!', '?')
        if (lower.isEmpty()) return null
        val triggers = listOf(
            "read this page", "read the page", "read screen", "read this screen", "read the screen",
            "what is on my screen", "what's on my screen", "what is on the screen",
            "summarize this page", "summarize screen", "understand screen",
            "read unread message", "read screen message"
        )
        if (triggers.any { lower == it || lower.contains(it) }) {
            return LeviCommandIntent.ReadScreen(cleanedCommand.trim())
        }
        return null
    }

    fun parseProductAnalysisCommand(cleanedCommand: String): LeviCommandIntent.AnalyzeProduct? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (lower.isEmpty()) return null

        val inTamil = lower.contains("in tamil") ||
            lower.contains("tamil") ||
            trimmed.contains("மாத்திரை") ||
            trimmed.contains("தமிழ்")

        val exactOrPrefixTriggers = listOf(
            "analysis the product", "analyze the product", "analyse the product",
            "analysis product", "analyze product", "analyse product",
            "analyze this product", "analyse this product", "analysis this product",
            "scan this product", "scan the product", "check this product", "what is this product",
            "search this tablet", "search the tablet", "analyze this tablet", "analyse this tablet",
            "analysis this tablet", "scan this tablet", "what is this tablet", "what tablet is this",
            "check this tablet", "search tablet", "search this medicine", "what medicine is this",
            "மாத்திரை என்ன", "இந்த மாத்திரை எதுக்கு"
        )
        val matched = exactOrPrefixTriggers.firstOrNull { lower.contains(it) }
        if (matched != null) {
            val hint = trimmed
                .replace(Regex(Regex.escape(matched), RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\b(?:in\s+tamil|with\s+camera|from\s+camera|live\s+camera|live)\b""", RegexOption.IGNORE_CASE), "")
                .trim(' ', ',', ':', '-')
            return LeviCommandIntent.AnalyzeProduct(
                queryHint = hint,
                useLiveCamera = !lower.contains("gallery") && !lower.contains("upload"),
                inTamil = inTamil
            )
        }
        return null
    }

    fun parseDailyRoutineCommand(cleanedCommand: String): LeviCommandIntent.ManageDailyRoutine? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (lower.isEmpty()) return null

        val mentionsDaily = lower.contains("daily schedule") ||
            lower.contains("daily routine") ||
            lower.contains("meal routine") ||
            lower.contains("meal reminder") ||
            lower.contains("tablet routine") ||
            lower.contains("tablet reminder") ||
            lower.contains("routine reminder")

        // 1. Toggle Tamil for daily routine
        if ((lower.contains("tamil") && (mentionsDaily || lower.contains("routine") || lower.contains("reminder") || lower.contains("meal") || lower.contains("tablet")))) {
            val turnOff = lower.contains("turn off") || lower.contains("disable") || lower.contains("english")
            return LeviCommandIntent.ManageDailyRoutine(
                action = DailyRoutineVoiceAction.SET_TAMIL,
                tamilToggle = !turnOff
            )
        }

        // 2. Enable / Disable opt-in daily routine
        if (mentionsDaily && (lower.contains("enable") || lower.contains("turn on") || lower.startsWith("start ") || lower.contains("activate"))) {
            return LeviCommandIntent.ManageDailyRoutine(action = DailyRoutineVoiceAction.ENABLE)
        }
        if (mentionsDaily && (lower.contains("disable") || lower.contains("turn off") || lower.contains("stop ") || lower.contains("deactivate"))) {
            return LeviCommandIntent.ManageDailyRoutine(action = DailyRoutineVoiceAction.DISABLE)
        }
        if (mentionsDaily && (lower.contains("show") || lower.contains("check") || lower.contains("what is") || lower.contains("read") || lower.contains("list"))) {
            return LeviCommandIntent.ManageDailyRoutine(action = DailyRoutineVoiceAction.LIST_TODAY)
        }

        // 3. Parse meal anchor & offset: "(after|before) (breakfast|lunch|dinner)"
        val mealRegex = Regex("""\b(before|after)\s+(breakfast|lunch|dinner)\b""", RegexOption.IGNORE_CASE)
        val mealMatch = mealRegex.find(lower)
        val parsedAnchor: MealAnchor? = if (mealMatch != null) {
            val rel = mealMatch.groupValues[1].lowercase()
            val meal = mealMatch.groupValues[2].lowercase()
            when (rel to meal) {
                "before" to "breakfast" -> MealAnchor.BEFORE_BREAKFAST
                "after" to "breakfast" -> MealAnchor.AFTER_BREAKFAST
                "before" to "lunch" -> MealAnchor.BEFORE_LUNCH
                "after" to "lunch" -> MealAnchor.AFTER_LUNCH
                "before" to "dinner" -> MealAnchor.BEFORE_DINNER
                "after" to "dinner" -> MealAnchor.AFTER_DINNER
                else -> null
            }
        } else null

        val offsetRegex = Regex("""\b(\d{1,3})\s*(?:min|mins|minute|minutes)\s*(?:before|after)\b""", RegexOption.IGNORE_CASE)
        val parsedOffset = offsetRegex.find(lower)?.groupValues?.get(1)?.toIntOrNull()

        // 4. Parse clock time e.g. "8:30 am", "1 pm", "20:00"
        val clockRegex = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""", RegexOption.IGNORE_CASE)
        fun extractHourMinute(textPart: String): Pair<Int, Int>? {
            val m = clockRegex.find(textPart) ?: return null
            var h = m.groupValues[1].toIntOrNull() ?: return null
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3].lowercase()
            if (ampm.isEmpty() && min == 0 && !textPart.contains(":")) return null
            if (ampm == "pm" && h in 1..11) h += 12
            if (ampm == "am" && h == 12) h = 0
            if (h !in 0..23 || min !in 0..59) return null
            return h to min
        }

        // 5. "set breakfast/lunch/dinner time to 8:30 am" or "breakfast at 8:30 am"
        val setMealRegex = Regex(
            """^(?:set|update|change|move)\s+(?:my\s+)?(breakfast|lunch|dinner)(?:\s+time)?\s+(?:to|at|for)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (setMealRegex != null) {
            val mealName = setMealRegex.groupValues[1].trim()
            val hm = extractHourMinute(setMealRegex.groupValues[2])
            if (hm != null) {
                return LeviCommandIntent.ManageDailyRoutine(
                    action = DailyRoutineVoiceAction.SET_MEAL_TIME,
                    itemTitle = mealName.replaceFirstChar { it.uppercaseChar() },
                    fixedHour = hm.first,
                    fixedMinute = hm.second,
                    kind = DailyScheduleKind.MEAL
                )
            }
        }

        // 6. Tablet / Routine anchored to meal: "take Dolo 650 tablet 20 mins after breakfast" / "add tablet vitamin d after dinner"
        if (parsedAnchor != null && (lower.contains("tablet") || lower.contains("medicine") || lower.contains("pill") || lower.contains("take ") || lower.contains("remind") || lower.contains("add ") || lower.contains("set "))) {
            val cleanTitle = trimmed
                .replace(Regex("""^(?:remind\s+me\s+to\s+|schedule\s+|set\s+(?:a\s+)?(?:daily\s+)?(?:tablet|medicine|routine|reminder)\s+(?:to\s+|for\s+)?|add\s+(?:a\s+)?(?:daily\s+)?(?:tablet|medicine|routine|reminder)\s+(?:to\s+|for\s+)?)""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""^(?:to\s+)?take\s+(?:my\s+)?""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\b\d{1,3}\s*(?:min|mins|minute|minutes)\s*(?:before|after)\s+(?:breakfast|lunch|dinner)\b.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\b(?:before|after)\s+(?:breakfast|lunch|dinner)\b.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\b(?:tablet|medicine|pill)\b""", RegexOption.IGNORE_CASE), "")
                .trim(' ', '-', ':')
                .ifBlank { "Daily Tablet" }

            val isTablet = lower.contains("tablet") || lower.contains("medicine") || lower.contains("pill") || lower.startsWith("take ")
            return LeviCommandIntent.ManageDailyRoutine(
                action = DailyRoutineVoiceAction.ADD_OR_UPDATE,
                itemTitle = cleanTitle,
                anchor = parsedAnchor,
                offsetMinutes = parsedOffset ?: if (parsedAnchor.name.startsWith("BEFORE")) 15 else 20,
                kind = if (isTablet) DailyScheduleKind.TABLET else DailyScheduleKind.CUSTOM
            )
        }

        return null
    }

    fun parseTouchControlCommand(cleanedCommand: String): LeviCommandIntent.TouchControl? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (lower.isEmpty()) return null

        return when {
            lower == "go back" || lower == "back" || lower == "navigate back" ->
                LeviCommandIntent.TouchControl(TouchActionType.BACK, null, "Going back.")
            lower == "go home" || lower == "home screen" || lower == "open home screen" ->
                LeviCommandIntent.TouchControl(TouchActionType.HOME, null, "Going to the Home screen.")
            lower == "recent apps" || lower == "open recents" || lower == "show recent apps" ->
                LeviCommandIntent.TouchControl(TouchActionType.RECENTS, null, "Opening recent apps.")
            lower == "open notifications" || lower == "show notifications" || lower == "pull down notifications" ->
                LeviCommandIntent.TouchControl(TouchActionType.NOTIFICATIONS, null, "Opening notifications.")
            lower == "quick settings" || lower == "open quick settings" ->
                LeviCommandIntent.TouchControl(TouchActionType.QUICK_SETTINGS, null, "Opening Quick Settings.")
            lower == "take screenshot" || lower == "take a screenshot" || lower == "screenshot" ->
                LeviCommandIntent.TouchControl(TouchActionType.SCREENSHOT, null, "Taking a screenshot.")
            lower.startsWith("scroll down") || lower == "swipe up" || lower == "page down" ->
                LeviCommandIntent.TouchControl(TouchActionType.SCROLL_DOWN, null, "Scrolling down.")
            lower.startsWith("scroll up") || lower == "swipe down" || lower == "page up" ->
                LeviCommandIntent.TouchControl(TouchActionType.SCROLL_UP, null, "Scrolling up.")
            lower.startsWith("swipe left") ->
                LeviCommandIntent.TouchControl(TouchActionType.SWIPE_LEFT, null, "Swiping left.")
            lower.startsWith("swipe right") ->
                LeviCommandIntent.TouchControl(TouchActionType.SWIPE_RIGHT, null, "Swiping right.")
            lower.contains("unlock phone") || lower.contains("unlock screen") || lower.contains("unlock my phone") || lower.contains("enter pin") ->
                LeviCommandIntent.TouchControl(
                    TouchActionType.UNLOCK_PROMPT,
                    null,
                    "Android blocks any app from typing your lockscreen PIN automatically. When locked, Levi wakes the screen and opens your Fingerprint/PIN prompt so your command runs the instant you unlock."
                )
            else -> {
                val tapMatch = Regex("""^(?:tap|click|press)\s+(?:on\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(trimmed)
                if (tapMatch != null) {
                    val target = tapMatch.groupValues[1].trim()
                    if (target.isNotEmpty()) {
                        return LeviCommandIntent.TouchControl(TouchActionType.TAP_ELEMENT, target, "Tapping $target.")
                    }
                }
                val typeMatch = Regex("""^(?:type|dictate|enter\s+text)\s+(.+)$""", RegexOption.IGNORE_CASE).find(trimmed)
                if (typeMatch != null) {
                    val text = typeMatch.groupValues[1].trim()
                    if (text.isNotEmpty()) {
                        return LeviCommandIntent.TouchControl(TouchActionType.TYPE_TEXT, text, "Typing $text.")
                    }
                }
                null
            }
        }
    }

    fun parseWhatsAppCommand(cleanedCommand: String): LeviCommandIntent.OpenAppOrUrl? {
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        val lower = trimmed.lowercase()
        if (!lower.contains("whatsapp")) return null
        if (lower.startsWith("read ") || lower.startsWith("check ")) return null

        fun cleanName(raw: String): String = raw
            .replace(Regex("""^(?:my\s+|the\s+|to\s+|with\s+|for\s+|chat\s+)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""(?:'s)?\s+chat$""", RegexOption.IGNORE_CASE), "")
            .trim()

        fun buildIntent(recipient: String?, message: String?): LeviCommandIntent.OpenAppOrUrl {
            val cleanRecipient = recipient?.let(::cleanName)?.takeIf {
                it.isNotBlank() && it.lowercase() !in setOf("app", "whatsapp", "message", "messages", "chat", "please")
            }
            val cleanMsg = message?.trim()?.takeIf { it.isNotBlank() }
            val summaryLabel = if (cleanRecipient != null) "WhatsApp • $cleanRecipient" else "WhatsApp"
            val spoken = when {
                cleanRecipient != null && cleanMsg != null ->
                    "Opening WhatsApp chat with $cleanRecipient with your message ready."
                cleanRecipient != null ->
                    "Opening WhatsApp chat with $cleanRecipient."
                cleanMsg != null ->
                    "Opening WhatsApp with your message ready."
                else -> "Opening WhatsApp."
            }
            return LeviCommandIntent.OpenAppOrUrl(
                target = "whatsapp",
                prefillMessage = cleanMsg,
                label = summaryLabel,
                spokenConfirmation = spoken,
                recipientQuery = cleanRecipient
            )
        }

        // Pattern A: "send [a] whatsapp [message] to <name> saying/that/with/: <msg>"
        val sendToWithMsg = Regex(
            """^(?:send|write|compose)\s+(?:a\s+)?whatsapp(?:\s+message)?\s+(?:to\s+)?(.+?)\s+(?:saying|that|with|:|text)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sendToWithMsg != null) {
            return buildIntent(sendToWithMsg.groupValues[1], sendToWithMsg.groupValues[2])
        }

        // Pattern B: "send <msg> to <name> on whatsapp"
        val sendMsgToOnWa = Regex(
            """^(?:send|text|message)\s+(.+?)\s+to\s+(.+?)\s+(?:on|in|via)\s+whatsapp$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sendMsgToOnWa != null) {
            return buildIntent(sendMsgToOnWa.groupValues[2], sendMsgToOnWa.groupValues[1])
        }

        // Pattern C: "message/text/chat <name> on whatsapp [saying/that/:] <msg>"
        val msgOnWa = Regex(
            """^(?:message|text|chat(?:\s+with)?|dm)\s+(.+?)\s+(?:on|in|via)\s+whatsapp(?:\s+(?:saying|that|:|to\s+say))?\s*(.*)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (msgOnWa != null) {
            return buildIntent(msgOnWa.groupValues[1], msgOnWa.groupValues[2])
        }

        // Pattern D: "open [my] whatsapp [and] message/send to <name> [saying <msg>]"
        val openAndMsg = Regex(
            """^(?:open|launch)\s+(?:my\s+)?whatsapp\s+(?:and\s+)?(?:send(?:\s+a\s+message)?\s+to|message|text|chat(?:\s+with)?|select)\s+(.+?)(?:\s+(?:saying|that|:|message)\s+(.+))?$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (openAndMsg != null) {
            return buildIntent(openAndMsg.groupValues[1], openAndMsg.groupValues[2])
        }

        // Pattern E: "open whatsapp chat [with/for/to] <name> [saying/and send <msg>]"
        val openChatWith = Regex(
            """^(?:open|select)\s+(?:my\s+)?whatsapp\s+(?:chat|conversation)\s+(?:with|for|to)\s+(.+?)(?:\s+(?:and\s+)?(?:saying|say|send|text|:)\s+(.+))?$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (openChatWith != null) {
            return buildIntent(openChatWith.groupValues[1], openChatWith.groupValues[2])
        }

        // Pattern F: "open <name>['s] chat on whatsapp [and send <msg>]"
        val openNamedOnWa = Regex(
            """^(?:open|select)\s+(.+?)(?:'s)?\s+(?:chat|message)\s+(?:on|in)\s+whatsapp(?:\s+(?:and\s+)?(?:send|say|saying|:)\s+(.+))?$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (openNamedOnWa != null) {
            return buildIntent(openNamedOnWa.groupValues[1], openNamedOnWa.groupValues[2])
        }

        // Pattern G: "whatsapp <name> saying/: <msg>"
        val waNameMsg = Regex(
            """^whatsapp\s+(?:to\s+)?(.+?)\s+(?:saying|that|:)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (waNameMsg != null) {
            return buildIntent(waNameMsg.groupValues[1], waNameMsg.groupValues[2])
        }

        // Pattern H: "send whatsapp to <name>" (no message yet)
        val sendWaToOnly = Regex(
            """^(?:send|write)\s+(?:a\s+)?whatsapp(?:\s+message)?\s+to\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sendWaToOnly != null) {
            return buildIntent(sendWaToOnly.groupValues[1], null)
        }

        // Pattern I: "send whatsapp [message] <msg>" (no recipient)
        val sendWaBodyOnly = Regex(
            """^(?:send|write)\s+(?:a\s+)?whatsapp(?:\s+message)?[:\s]+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sendWaBodyOnly != null) {
            return buildIntent(null, sendWaBodyOnly.groupValues[1])
        }

        return null
    }

    /**
     * Used when user already opened WhatsApp in the previous turn and follows up with
     * e.g. "send hello to Mom", "message Rahul I'm on my way", or "select Mom chat".
     */
    fun parseFollowUpWhatsAppCommand(cleanedCommand: String): LeviCommandIntent.OpenAppOrUrl? {
        parseWhatsAppCommand(cleanedCommand)?.let { return it }
        val trimmed = cleanedCommand.trim().trimEnd('.', '!', '?')
        if (trimmed.isEmpty()) return null

        val msgWithSaying = Regex(
            """^(?:send\s+(?:a\s+)?(?:message|text)\s+to|message|text|chat\s+with)\s+(.+?)\s+(?:saying|that|:)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (msgWithSaying != null) {
            val name = msgWithSaying.groupValues[1].trim()
            val body = msgWithSaying.groupValues[2].trim()
            return LeviCommandIntent.OpenAppOrUrl(
                target = "whatsapp",
                prefillMessage = body,
                label = "WhatsApp • $name",
                spokenConfirmation = "Opening WhatsApp chat with $name with your message ready.",
                recipientQuery = name
            )
        }

        val sendBodyToName = Regex(
            """^(?:send|text)\s+(.+?)\s+to\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sendBodyToName != null) {
            val body = sendBodyToName.groupValues[1].trim()
            val name = sendBodyToName.groupValues[2].trim()
            return LeviCommandIntent.OpenAppOrUrl(
                target = "whatsapp",
                prefillMessage = body,
                label = "WhatsApp • $name",
                spokenConfirmation = "Opening WhatsApp chat with $name with your message ready.",
                recipientQuery = name
            )
        }

        val selectChat = Regex(
            """^(?:select|open)\s+(.+?)(?:'s)?\s+(?:chat|contact)$""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (selectChat != null) {
            val name = selectChat.groupValues[1].trim()
            return LeviCommandIntent.OpenAppOrUrl(
                target = "whatsapp",
                prefillMessage = null,
                label = "WhatsApp • $name",
                spokenConfirmation = "Opening WhatsApp chat with $name.",
                recipientQuery = name
            )
        }
        return null
    }

    suspend fun interpretCommand(
        userCommand: String,
        wakePhrase: String,
        automations: List<AutomationRoutine>,
        familyName: String?,
        familyItems: List<FamilyItem>,
        groundingOverride: GroundingMode? = null,
        userApiKey: String? = null
    ): LeviCommandIntent {
        tryLocalCommandMatch(userCommand, wakePhrase)?.let { return it }

        val cleaned = userCommand
            .replace(wakePhrase, "", ignoreCase = true)
            .trim()
            .ifBlank { userCommand.trim() }

        // Save 1 API call per conversational/search/maps query when no action verbs or automation triggers appear
        if (!shouldRunIntentRouter(cleaned, automations, groundingOverride)) {
            return LeviCommandIntent.GeneralChat(cleaned)
        }

        val automationsContext = if (automations.isEmpty()) {
            "None configured yet."
        } else {
            automations.filter { it.enabled }.joinToString("\n") { routine ->
                "- id=\"${routine.id}\", name=\"${routine.name}\", trigger=\"${routine.triggerPhrase}\", actionType=${routine.actionType}, payload=\"${routine.actionPayload}\""
            }
        }

        val familyContext = if (familyName.isNullOrBlank()) {
            "No active family workspace."
        } else {
            "Active Family: $familyName (${familyItems.count { !it.completed }} open tasks/reminders)"
        }

        val prompt = """
            You are Levi AI, a personal and family voice assistant.
            Classify the user's command into one structured intent.
            Return ONLY raw valid JSON matching keys: intentType, matchedAutomationId, automationName, triggerPhrase, category, actionType, actionPayload, alarmHour, alarmMinute, timerSeconds, phoneNumber, url, prefillMessage, appFilter, itemTitle, itemDetails, itemType, assignedTo, spokenConfirmation.
            
            Rules:
            1. If the command matches or intends to trigger one of the user's enabled automations below, choose RUN_AUTOMATION and provide matchedAutomationId.
            2. If the user asks to create/add/make a new automation or voice routine, choose CREATE_AUTOMATION.
            3. If the user asks to set an alarm for a time, choose SET_ALARM.
            4. If the user asks to set a timer or countdown, choose SET_TIMER.
            5. If the user asks to call or dial someone or a phone number, choose DIAL_PHONE. Put digits in phoneNumber (or empty if name only) and person/label in itemTitle.
            6. If the user asks to open Instagram, Facebook, Messenger, WhatsApp, YouTube, Maps, Spotify, or a website (or open/send a WhatsApp chat to someone), choose OPEN_APP_URL. Put the app name ("whatsapp", "instagram", "facebook", "messenger", "youtube", "maps", "spotify") or https:// URL in url, contact name in recipientName if given, and optional message text in prefillMessage.
            7. If the user asks to read their messages / notifications from WhatsApp, Instagram, Facebook, or SMS, choose READ_MESSAGES.
            8. If the user asks to add a family task, reminder, grocery item, or send a family broadcast/announcement, choose ADD_FAMILY_ITEM.
            9. For questions, live web searches, nearby places/directions, explanations, planning, recipes, homework help, or general conversation, choose GENERAL_CHAT.
            
            User's Enabled Automations:
            $automationsContext
            
            $familyContext
            
            User Command: "$cleaned"
        """.trimIndent()

        return try {
            val jsonText = if (!userApiKey.isNullOrBlank()) {
                try {
                    callDirectGeminiWithKey(
                        apiKey = userApiKey,
                        model = PRIMARY_MODEL,
                        prompt = prompt,
                        expectJson = true
                    ).first
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isRecoverableModelFallbackError(e)) {
                        try {
                            callDirectGeminiWithKey(userApiKey, SECONDARY_MODEL, prompt, expectJson = true).first
                        } catch (e2: Exception) {
                            if (isRecoverableModelFallbackError(e2)) {
                                callDirectGeminiWithKey(userApiKey, FALLBACK_CHAT_MODEL, prompt, expectJson = true).first
                            } else throw e2
                        }
                    } else throw e
                }
            } else {
                ensureTokensReadyForGemini4()
                try {
                    withTimeout(60_000L) {
                        routerModel.generateContent(prompt).text.orEmpty()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    when {
                        isTokenOrAppCheckError(e) -> {
                            refreshFirebaseTokensQuietly()
                            withTimeout(60_000L) { routerModel.generateContent(prompt).text.orEmpty() }
                        }
                        isRecoverableModelFallbackError(e) -> {
                            try {
                                withTimeout(60_000L) { argonRouterModel.generateContent(prompt).text.orEmpty() }
                            } catch (e2: CancellationException) {
                                throw e2
                            } catch (e2: Exception) {
                                if (isRecoverableModelFallbackError(e2)) {
                                    withTimeout(60_000L) { fallbackRouterModel.generateContent(prompt).text.orEmpty() }
                                } else {
                                    throw e2
                                }
                            }
                        }
                        else -> throw e
                    }
                }
            }

            if (jsonText.isBlank()) return LeviCommandIntent.GeneralChat(cleaned)
            val json = try {
                JSONObject(jsonText.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
            } catch (je: Exception) {
                Log.w(TAG, "Router returned non-JSON, falling back to GeneralChat: ${je.message}")
                return LeviCommandIntent.GeneralChat(cleaned)
            }
            val intentType = json.optString("intentType", "GENERAL_CHAT")
            val confirmation = json.optString("spokenConfirmation", "On it.")

            when (intentType) {
                "RUN_AUTOMATION" -> {
                    val id = json.optString("matchedAutomationId", "")
                    if (id.isNotBlank() && automations.any { it.id == id }) {
                        LeviCommandIntent.RunAutomation(id, confirmation)
                    } else {
                        LeviCommandIntent.GeneralChat(cleaned)
                    }
                }
                "CREATE_AUTOMATION" -> {
                    LeviCommandIntent.CreateAutomation(
                        name = json.optString("automationName", "Voice Routine").ifBlank { "Voice Routine" },
                        triggerPhrase = json.optString("triggerPhrase", cleaned).ifBlank { cleaned },
                        category = AutomationCategory.fromRaw(json.optString("category")),
                        actionType = AutomationActionType.fromRaw(json.optString("actionType")),
                        actionPayload = json.optString("actionPayload", cleaned),
                        spokenConfirmation = confirmation
                    )
                }
                "SET_ALARM" -> {
                    val hour = json.optInt("alarmHour", 7).coerceIn(0, 23)
                    val minute = json.optInt("alarmMinute", 0).coerceIn(0, 59)
                    val label = json.optString("itemTitle", "Levi Alarm").ifBlank { "Levi Alarm" }
                    LeviCommandIntent.SetAlarm(hour, minute, label, confirmation)
                }
                "SET_TIMER" -> {
                    val seconds = json.optInt("timerSeconds", 300).coerceIn(5, 86400)
                    val label = json.optString("itemTitle", "Levi Timer").ifBlank { "Levi Timer" }
                    LeviCommandIntent.SetTimer(seconds, label, confirmation)
                }
                "DIAL_PHONE" -> {
                    val phone = json.optString("phoneNumber", "")
                    val label = json.optString("itemTitle", "Phone Call").ifBlank { "Phone Call" }
                    LeviCommandIntent.DialPhone(phone, label, confirmation)
                }
                "OPEN_APP_URL" -> {
                    val target = json.optString("url", "https://www.google.com")
                    val recipient = json.optString("recipientName", "").ifBlank { null }
                    val prefill = json.optString("prefillMessage", "").ifBlank { null }
                    val label = json.optString("itemTitle", target).ifBlank { target }
                    LeviCommandIntent.OpenAppOrUrl(target, prefill, label, confirmation, recipientQuery = recipient)
                }
                "READ_MESSAGES" -> {
                    val filter = json.optString("appFilter", "").ifBlank { null }
                    LeviCommandIntent.ReadMessages(filter, confirmation)
                }
                "ADD_FAMILY_ITEM" -> {
                    LeviCommandIntent.AddFamilyItem(
                        title = json.optString("itemTitle", cleaned).ifBlank { cleaned },
                        details = json.optString("itemDetails", ""),
                        itemType = FamilyItemType.fromRaw(json.optString("itemType")),
                        assignedTo = json.optString("assignedTo", "Everyone").ifBlank { "Everyone" },
                        spokenConfirmation = confirmation
                    )
                }
                "TOUCH_CONTROL" -> {
                    val rawAction = json.optString("actionType", "SCROLL_DOWN").trim().uppercase()
                    val action = TouchActionType.entries.firstOrNull { it.name == rawAction } ?: TouchActionType.SCROLL_DOWN
                    val target = json.optString("itemTitle", "").ifBlank { json.optString("actionPayload", "") }.ifBlank { null }
                    LeviCommandIntent.TouchControl(action, target, confirmation)
                }
                else -> LeviCommandIntent.GeneralChat(cleaned)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Command interpretation timed out", e)
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // If router hits rate limit, gracefully proceed to GeneralChat fallback model rather than failing early
            if (isQuotaError(e)) {
                Log.w(TAG, "Router hit quota limit, continuing to GeneralChat fallback", e)
                return LeviCommandIntent.GeneralChat(cleaned)
            }
            Log.e(TAG, "Intent routing failed", e)
            throw e
        }
    }

    fun streamAssistantReply(
        prompt: String,
        userName: String,
        familyName: String?,
        familyItems: List<FamilyItem>,
        automations: List<AutomationRoutine>,
        recentMessages: List<IncomingAppMessage>,
        recentHistory: List<Pair<String, String>>,
        userApiKey: String? = null
    ): Flow<String> = flow {
        streamGroundedAssistantReply(
            prompt = prompt,
            userName = userName,
            familyName = familyName,
            familyItems = familyItems,
            automations = automations,
            recentMessages = recentMessages,
            recentHistory = recentHistory,
            groundingOverride = GroundingMode.NONE,
            userApiKey = userApiKey
        ).collect { chunk ->
            emit(chunk.accumulatedText)
        }
    }

    fun streamGroundedAssistantReply(
        prompt: String,
        userName: String,
        familyName: String?,
        familyItems: List<FamilyItem>,
        automations: List<AutomationRoutine>,
        recentMessages: List<IncomingAppMessage>,
        recentHistory: List<Pair<String, String>>,
        groundingOverride: GroundingMode? = null,
        userApiKey: String? = null
    ): Flow<GroundedStreamChunk> = flow {
        val selectedMode = classifyGroundingMode(prompt, groundingOverride)

        val openFamilySummary = familyItems.take(8).joinToString("\n") { item ->
            val status = if (item.completed) "Done" else "Open"
            "- [$status | ${item.itemType} | For: ${item.assignedTo}] ${item.title}: ${item.details}"
        }.ifBlank { "No items on the family board yet." }

        val routineNames = automations.filter { it.enabled }.joinToString(", ") {
            "${it.name} (say '${it.triggerPhrase}')"
        }.ifBlank { "None" }

        val inboxSnapshot = if (recentMessages.isEmpty()) {
            "No recent permitted app notifications."
        } else {
            recentMessages.take(6).joinToString("\n") { msg ->
                "- [${msg.appName}] ${msg.sender}: ${msg.body}"
            }
        }

        val historyBlock = recentHistory.takeLast(6).joinToString("\n") { (role, text) ->
            "$role: $text"
        }

        val groundingHint = when (selectedMode) {
            GroundingMode.GOOGLE_SEARCH -> "Use live Google Search results to give accurate, up-to-date facts."
            GroundingMode.GOOGLE_MAPS -> "Use Google Maps grounding to suggest real places, addresses, and local details."
            GroundingMode.NONE -> "Keep replies crisp and well-structured."
        }

        val fullPrompt = """
            You are Levi AI, a calm, concise, intelligent personal and family voice assistant speaking with $userName.
            $groundingHint Avoid cluttered symbols when replying for speech.
            
            Active Family Workspace: ${familyName ?: "Personal Mode"}
            Family Board Snapshot:
            $openFamilySummary
            
            Permitted Recent App Notifications:
            $inboxSnapshot
            
            Active Voice Automations: $routineNames
            
            Recent Conversation:
            $historyBlock
            
            User: $prompt
            Levi AI:
        """.trimIndent()

        if (!userApiKey.isNullOrBlank()) {
            val linearModels = if (selectedMode == GroundingMode.NONE) {
                listOf(PRIMARY_MODEL, SECONDARY_MODEL, FALLBACK_CHAT_MODEL)
            } else {
                listOf(PRIMARY_MODEL, SECONDARY_MODEL, FALLBACK_CHAT_MODEL)
            }
            var lastErr: Exception? = null
            for ((idx, modelName) in linearModels.withIndex()) {
                val useGrounding = if (idx < 2) selectedMode else GroundingMode.NONE
                try {
                    val (text, bundle) = callDirectGeminiWithKey(
                        apiKey = userApiKey,
                        model = modelName,
                        prompt = fullPrompt,
                        groundingMode = useGrounding
                    )
                    if (text.isNotBlank() || bundle.hasSources) {
                        emit(GroundedStreamChunk(text, bundle))
                    }
                    return@flow
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastErr = e
                    if (!isRecoverableModelFallbackError(e) || idx == linearModels.lastIndex) {
                        throw e
                    }
                }
            }
            if (lastErr != null) throw lastErr
            return@flow
        }

        val activeModel = when (selectedMode) {
            GroundingMode.GOOGLE_SEARCH -> searchGroundedModel
            GroundingMode.GOOGLE_MAPS -> mapsGroundedModel
            GroundingMode.NONE -> conversationalModel
        }
        val argonModel = when (selectedMode) {
            GroundingMode.GOOGLE_SEARCH -> argonSearchGroundedModel
            GroundingMode.GOOGLE_MAPS -> argonMapsGroundedModel
            GroundingMode.NONE -> argonConversationalModel
        }

        suspend fun streamFromModel(
            target: com.google.firebase.ai.GenerativeModel,
            mode: GroundingMode
        ): Pair<String, GroundingBundle> {
            val acc = StringBuilder()
            var bundle = GroundingBundle(mode = mode)
            withTimeout(60_000L) {
                target.generateContentStream(fullPrompt).collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) acc.append(chunkText)
                    val candidateMeta = chunk.candidates.firstOrNull()?.groundingMetadata
                    if (candidateMeta != null) {
                        val extracted = extractGroundingBundle(mode, candidateMeta)
                        bundle = GroundingBundle(
                            mode = mode,
                            webSources = (bundle.webSources + extracted.webSources).distinctBy { it.uri },
                            mapsSources = (bundle.mapsSources + extracted.mapsSources).distinctBy { it.uri + "|" + it.title },
                            searchWidgetHtml = extracted.searchWidgetHtml ?: bundle.searchWidgetHtml
                        )
                    }
                    if (chunkText.isNotEmpty() || bundle.hasSources) {
                        emit(GroundedStreamChunk(acc.toString(), bundle))
                    }
                }
            }
            return acc.toString() to bundle
        }

        ensureTokensReadyForGemini4()
        try {
            streamFromModel(activeModel, selectedMode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTokenOrAppCheckError(e)) {
                Log.w(TAG, "Stream hit token/App Check error; refreshing tokens and retrying once", e)
                refreshFirebaseTokensQuietly()
                streamFromModel(activeModel, selectedMode)
            } else if (isRecoverableModelFallbackError(e)) {
                Log.w(TAG, "Primary $PRIMARY_MODEL hit recoverable limit; trying $SECONDARY_MODEL", e)
                try {
                    streamFromModel(argonModel, selectedMode)
                } catch (e2: CancellationException) {
                    throw e2
                } catch (e2: Exception) {
                    if (isRecoverableModelFallbackError(e2)) {
                        Log.w(TAG, "Secondary $SECONDARY_MODEL unavailable; falling back to $FALLBACK_CHAT_MODEL", e2)
                        streamFromModel(fallbackChatModel, GroundingMode.NONE)
                    } else {
                        throw e2
                    }
                }
            } else {
                throw e
            }
        }
    }

    private suspend fun generateLinearText(
        userApiKey: String?,
        promptText: String,
        timeoutMs: Long,
        imageBitmap: Bitmap? = null,
        audioBytes: ByteArray? = null,
        mimeType: String = "audio/wav",
        useAudioTemp: Boolean = false
    ): String {
        if (!userApiKey.isNullOrBlank()) {
            val inlineBytes: ByteArray?
            val inlineMime: String
            when {
                imageBitmap != null -> {
                    val baos = ByteArrayOutputStream()
                    imageBitmap.compress(Bitmap.CompressFormat.JPEG, 80, baos)
                    inlineBytes = baos.toByteArray()
                    inlineMime = "image/jpeg"
                }
                audioBytes != null -> {
                    inlineBytes = audioBytes
                    inlineMime = mimeType
                }
                else -> {
                    inlineBytes = null
                    inlineMime = ""
                }
            }
            val models = listOf(PRIMARY_MODEL, SECONDARY_MODEL, FALLBACK_CHAT_MODEL)
            for ((idx, modelName) in models.withIndex()) {
                try {
                    return if (inlineBytes != null) {
                        callDirectGeminiAudioWithKey(userApiKey, modelName, inlineBytes, inlineMime, promptText)
                    } else {
                        callDirectGeminiWithKey(userApiKey, modelName, promptText).first
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isRecoverableModelFallbackError(e) || idx == models.lastIndex) throw e
                }
            }
        }

        val primary = if (useAudioTemp) transcriptionModel else conversationalModel
        val secondary = if (useAudioTemp) argonTranscriptionModel else argonConversationalModel

        suspend fun runModel(target: com.google.firebase.ai.GenerativeModel): String = withTimeout(timeoutMs) {
            val resp = when {
                imageBitmap != null -> target.generateContent(content { image(imageBitmap); text(promptText) })
                audioBytes != null -> target.generateContent(content { inlineData(audioBytes, mimeType); text(promptText) })
                else -> target.generateContent(promptText)
            }
            resp.text?.trim().orEmpty()
        }

        ensureTokensReadyForGemini4()
        return try {
            runModel(primary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                isTokenOrAppCheckError(e) -> {
                    refreshFirebaseTokensQuietly()
                    runModel(primary)
                }
                isRecoverableModelFallbackError(e) -> {
                    try {
                        runModel(secondary)
                    } catch (e2: CancellationException) {
                        throw e2
                    } catch (e2: Exception) {
                        if (isRecoverableModelFallbackError(e2)) runModel(fallbackChatModel) else throw e2
                    }
                }
                else -> throw e
            }
        }
    }

    suspend fun transcribeAndUnderstandAudio(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav",
        userApiKey: String? = null
    ): String {
        val instruction = "Transcribe the spoken audio accurately into plain text only. " +
            "Do not add commentary or quotes. If nothing intelligible was spoken, return EMPTY."

        return generateLinearText(
            userApiKey = userApiKey,
            promptText = instruction,
            timeoutMs = 60_000L,
            audioBytes = audioBytes,
            mimeType = mimeType,
            useAudioTemp = true
        )
    }

    suspend fun summarizeScreenContent(
        packageName: String,
        visibleText: String,
        userPrompt: String,
        userApiKey: String? = null
    ): String {
        val prompt = """
            The user asked: "$userPrompt"
            Active screen app package: ${packageName.ifBlank { "Unknown" }}
            Visible text currently displayed on screen:
            ---
            ${visibleText.take(2200)}
            ---
            Concisely read or summarize the main message, article, or content shown on this screen in 2-4 natural spoken sentences.
            Ignore UI navigation clutter (battery/clock/menu icons) and focus on the actual content the user wants read aloud.
        """.trimIndent()

        return generateLinearText(
            userApiKey = userApiKey,
            promptText = prompt,
            timeoutMs = 45_000L
        ).ifBlank { visibleText.lines().take(6).joinToString(". ") }
    }

    suspend fun analyzeLiveVideoCallFrame(
        bitmap: Bitmap,
        destination: String = "",
        cameraSide: String = "Rear",
        userQuestion: String? = null,
        userAudioBytes: ByteArray? = null,
        userApiKey: String? = null
    ): BlindVideoCallAnalysis {
        val destPart = if (destination.isNotBlank()) {
            "Destination goal: \"$destination\". Guide step by step toward it (doors, hallway, furniture) and warn immediately about any obstacle."
        } else {
            "Identify the specific objects/items visible in the camera view, explain what they are or how to interact safely, and note if the path ahead is clear or blocked."
        }
        val questionPart = when {
            userAudioBytes != null -> "The user asked a spoken audio question while pointing the camera at this view. Listen carefully to the audio question and answer it directly based on what you see in the image."
            !userQuestion.isNullOrBlank() -> "User's question right now: \"$userQuestion\". Answer it directly and helpfully based on what is visible in the frame."
            else -> "Give a concise, helpful real-time observation of what is seen and what the user should do next."
        }

        val prompt = """
            You are Levi AI's Live Video Call Visual Assistant assisting the user through their phone's $cameraSide camera.
            $destPart
            $questionPart

            Return JSON strictly matching the schema:
            - "spokenTamil": ONE clear natural sentence in SIMPLE EVERYDAY SPOKEN TAMIL (பேச்சுத் தமிழ் — modern conversational Tamil like "முன்னாடி மேசை மேல தண்ணி பாட்டில் இருக்கு, வழி காலியா இருக்கு", NEVER ancient literary செந்தமிழ்!).
            - "spokenEnglish": ONE clear natural conversational English sentence naming the main seen items/object and giving clear guidance or answering the question.
            - "seenItems": array of 1 to 4 concise English item labels visible in the camera frame right now (e.g. "Wooden Table", "Water Bottle", "Doorway").
            - "navigationCue": short status label ("Clear Path", "Obstacle Ahead", "Turn Left", "Turn Right", "Stop Caution", or "Item Identified").
            - "isHazardWarning": true if an immediate hazard (stairs, edge, moving traffic, sharp/hot object, collision blocker) is ahead, else false.
        """.trimIndent()

        suspend fun parseAnalysis(rawText: String): BlindVideoCallAnalysis {
            val cleanJson = rawText.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val obj = runCatching { JSONObject(cleanJson) }.getOrNull()
            if (obj != null) {
                val itemsArray = obj.optJSONArray("seenItems")
                val items = buildList {
                    if (itemsArray != null) {
                        for (i in 0 until itemsArray.length()) {
                            val label = itemsArray.optString(i).trim()
                            if (label.isNotBlank()) add(label)
                        }
                    }
                }.take(4)
                val tamil = obj.optString("spokenTamil").trim()
                val english = obj.optString("spokenEnglish").trim()
                val cue = obj.optString("navigationCue", "Item Identified").trim().ifBlank { "Item Identified" }
                val hazard = obj.optBoolean("isHazardWarning", false)
                if (tamil.isNotBlank() || english.isNotBlank()) {
                    return BlindVideoCallAnalysis(
                        spokenTamil = tamil.ifBlank { english },
                        spokenEnglish = english.ifBlank { tamil },
                        seenItems = items,
                        navigationCue = cue,
                        isHazardWarning = hazard
                    )
                }
            }
            val plain = rawText.trim()
            return BlindVideoCallAnalysis(
                spokenTamil = plain,
                spokenEnglish = plain,
                seenItems = emptyList(),
                navigationCue = "Live View",
                isHazardWarning = false
            )
        }

        if (!userApiKey.isNullOrBlank()) {
            val models = listOf(PRIMARY_MODEL, SECONDARY_MODEL, FALLBACK_CHAT_MODEL)
            val baos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            val jpgBytes = baos.toByteArray()
            for ((idx, modelName) in models.withIndex()) {
                try {
                    val raw = callDirectGeminiVisionAudioWithKey(
                        apiKey = userApiKey,
                        model = modelName,
                        imageBytes = jpgBytes,
                        audioBytes = userAudioBytes,
                        prompt = prompt
                    )
                    return parseAnalysis(raw)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isRecoverableModelFallbackError(e) || idx == models.lastIndex) throw e
                }
            }
        }

        suspend fun runFirebaseVision(model: com.google.firebase.ai.GenerativeModel): String = withTimeout(25_000L) {
            val resp = model.generateContent(
                content {
                    image(bitmap)
                    if (userAudioBytes != null) {
                        inlineData(userAudioBytes, "audio/wav")
                    }
                    text(prompt)
                }
            )
            resp.text?.trim().orEmpty()
        }

        ensureTokensReadyForGemini4()
        val raw = try {
            runFirebaseVision(videoCallVisionModel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                isTokenOrAppCheckError(e) -> {
                    refreshFirebaseTokensQuietly()
                    runFirebaseVision(videoCallVisionModel)
                }
                isRecoverableModelFallbackError(e) -> {
                    try {
                        runFirebaseVision(argonVideoCallVisionModel)
                    } catch (e2: CancellationException) {
                        throw e2
                    } catch (e2: Exception) {
                        if (isRecoverableModelFallbackError(e2)) {
                            runFirebaseVision(fallbackChatModel)
                        } else throw e2
                    }
                }
                else -> throw e
            }
        }
        return parseAnalysis(raw)
    }

    suspend fun describeSurroundingsInSimpleTamil(
        bitmap: Bitmap,
        destination: String,
        cameraSide: String,
        userApiKey: String? = null
    ): String = analyzeLiveVideoCallFrame(
        bitmap = bitmap,
        destination = destination,
        cameraSide = cameraSide,
        userApiKey = userApiKey
    ).spokenTamil

    suspend fun resolveMusicPlayPlan(
        userInstruction: String,
        provider: MusicProvider,
        languageHint: String? = null,
        moodHint: String? = null,
        userApiKey: String? = null
    ): MusicPlayPlan {
        val cleanInput = userInstruction.trim().ifBlank { "popular chill hits" }
        val lower = cleanInput.lowercase()
        val detectedLang = languageHint ?: when {
            lower.contains("tamil") || cleanInput.contains("தமிழ்") -> "Tamil"
            lower.contains("english") -> "English"
            lower.contains("hindi") -> "Hindi"
            else -> "English"
        }

        val prompt = """
            You are Levi AI selecting music to play on ${provider.label}.
            User request: "$cleanInput"
            Preferred language: $detectedLang
            Mood clue: ${moodHint ?: "infer from user request"}

            Rules:
            1. Match the requested language strictly: if Tamil is requested, pick a famous real Tamil song/playlist (e.g. by A. R. Rahman, Anirudh Ravichander, Ilaiyaraaja, Harris Jayaraj, Yuvan Shankar Raja, Sid Sriram). If English is requested, pick a well-known English track matching the mood.
            2. Match the requested mood (happy, chill, sad, melody, workout/gym, romantic, party, devotional, focus/study).
            3. If the user named a specific song or artist, keep that exact song & artist cleanly.
            4. Keep "searchQuery" short and clean for ${provider.label} search auto-play (e.g. "Munbe Vaa A R Rahman" or "Blinding Lights The Weeknd").
            5. In "spokenConfirmation", announce what you are playing warmly in 1 sentence. Do NOT mention any third-party voice assistant names.
        """.trimIndent()

        fun buildFallbackPlan(): MusicPlayPlan {
            val isTamil = detectedLang.equals("Tamil", ignoreCase = true)
            val (song, artist, mood) = when {
                isTamil && (lower.contains("sad") || lower.contains("alone") || lower.contains("heartbreak")) ->
                    Triple("Po Nee Po", "Anirudh Ravichander", "Sad")
                isTamil && (lower.contains("party") || lower.contains("dance") || lower.contains("kuthu") || lower.contains("workout") || lower.contains("gym")) ->
                    Triple("Vaathi Coming", "Anirudh Ravichander", "Energetic")
                isTamil && (lower.contains("happy") || lower.contains("love") || lower.contains("romantic")) ->
                    Triple("Vaseegara", "Harris Jayaraj", "Romantic")
                isTamil && (lower.contains("devotional") || lower.contains("god") || lower.contains("temple")) ->
                    Triple("Kandha Sashti Kavasam", "Soolamangalam Sisters", "Devotional")
                isTamil ->
                    Triple("Munbe Vaa", "A. R. Rahman", moodHint ?: "Melody")
                lower.contains("sad") || lower.contains("heartbreak") ->
                    Triple("Someone Like You", "Adele", "Sad")
                lower.contains("workout") || lower.contains("gym") || lower.contains("party") ->
                    Triple("Blinding Lights", "The Weeknd", "Energetic")
                lower.contains("chill") || lower.contains("calm") || lower.contains("relax") || lower.contains("focus") ->
                    Triple("Weightless", "Marconi Union", "Chill")
                lower.contains("happy") ->
                    Triple("Happy", "Pharrell Williams", "Happy")
                else ->
                    Triple(cleanInput, "", moodHint ?: "Custom")
            }
            val q = if (artist.isNotBlank()) "$song $artist" else song
            return MusicPlayPlan(
                songTitle = song,
                artist = artist,
                searchQuery = q,
                language = detectedLang,
                mood = mood,
                spokenConfirmation = "Playing $song${if (artist.isNotBlank()) " by $artist" else ""} on ${provider.label}."
            )
        }

        val rawJson = runCatching {
            if (!userApiKey.isNullOrBlank()) {
                val models = listOf(PRIMARY_MODEL, SECONDARY_MODEL, FALLBACK_CHAT_MODEL)
                var text = ""
                for ((idx, m) in models.withIndex()) {
                    try {
                        text = callDirectGeminiWithKey(userApiKey, m, prompt, expectJson = true).first
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (!isRecoverableModelFallbackError(e) || idx == models.lastIndex) throw e
                    }
                }
                text
            } else {
                ensureTokensReadyForGemini4()
                try {
                    withTimeout(20_000L) { musicPlannerModel.generateContent(prompt).text.orEmpty() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    when {
                        isTokenOrAppCheckError(e) -> {
                            refreshFirebaseTokensQuietly()
                            withTimeout(20_000L) { musicPlannerModel.generateContent(prompt).text.orEmpty() }
                        }
                        isRecoverableModelFallbackError(e) -> {
                            try {
                                withTimeout(20_000L) { argonMusicPlannerModel.generateContent(prompt).text.orEmpty() }
                            } catch (_: Exception) {
                                withTimeout(20_000L) { fallbackChatModel.generateContent(prompt).text.orEmpty() }
                            }
                        }
                        else -> throw e
                    }
                }
            }
        }.getOrNull().orEmpty()

        val cleanJson = rawJson.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = runCatching { JSONObject(cleanJson) }.getOrNull() ?: return buildFallbackPlan()
        val title = obj.optString("songTitle").trim()
        val artist = obj.optString("artist").trim()
        val query = obj.optString("searchQuery").trim().ifBlank { listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ") }
        if (title.isBlank() && query.isBlank()) return buildFallbackPlan()

        val lang = obj.optString("language", detectedLang).trim().ifBlank { detectedLang }
        val mood = obj.optString("mood", moodHint ?: "Curated").trim().ifBlank { "Curated" }
        val confirm = obj.optString("spokenConfirmation").trim()
            .replace("alexa", "Levi", ignoreCase = true)
            .ifBlank { "Playing $title${if (artist.isNotBlank()) " by $artist" else ""} for your $lang $mood vibe on ${provider.label}." }

        return MusicPlayPlan(
            songTitle = title.ifBlank { query },
            artist = artist,
            searchQuery = query,
            language = lang,
            mood = mood,
            spokenConfirmation = confirm
        )
    }

    /**
     * Background Tablet & Product Researcher:
     * 1. Reads any captured camera photo / live frame (if supplied) to identify the tablet strip,
     *    box, active chemical composition, strength, or product name.
     * 2. Uses Google Search Grounding (gemini-4-hydrogen -> gemini-4-argon -> flash-lite fallback) in background.
     * Answers cleanly in English or simple everyday spoken Tamil (பேச்சுத் தமிழ்).
     */
    suspend fun researchProductOrTablet(
        bitmap: Bitmap?,
        queryHint: String = "",
        inTamil: Boolean = false,
        userApiKey: String? = null
    ): Pair<String, GroundingBundle> {
        var identifiedProduct = queryHint.trim()

        if (bitmap != null) {
            val visionPrompt = """
                Inspect this camera photo of a medicine tablet strip, pill bottle, or consumer product.
                Extract ONLY:
                1. Exact brand name / product name visible on the label.
                2. Active ingredients / chemical composition & strength (e.g., Paracetamol 650mg, Metformin 500mg), if visible.
                3. Category (tablet, capsule, syrup, skincare, gadget, food item, etc.).
                User hint: "${queryHint.ifBlank { "None" }}".
                Keep this extraction to 1-2 short factual lines. If label text is unclear, describe visible imprints, color, and packaging details accurately without guessing wildly.
            """.trimIndent()

            val extracted = generateLinearText(
                userApiKey = userApiKey,
                promptText = visionPrompt,
                timeoutMs = 35_000L,
                imageBitmap = bitmap
            )

            if (extracted.isNotBlank()) {
                identifiedProduct = if (identifiedProduct.isNotBlank()) {
                    "$extracted (User note: $identifiedProduct)"
                } else {
                    extracted
                }
            }
        }

        val targetSubject = identifiedProduct.ifBlank {
            "Unidentified product or tablet (ask user to hold label closer to the camera)"
        }

        val languageRule = if (inTamil) {
            "Reply ONLY in SIMPLE EVERYDAY SPOKEN TAMIL (பேச்சுத் தமிழ் — conversational modern Tamil, NOT ancient formal செந்தமிழ்; common tablet/medical names may stay clear). Write 3-5 short natural spoken sentences explaining: what tablet/product it is, what purpose it is used for, typical timing/precautions, and advise checking with a doctor or pharmacist before taking medicine."
        } else {
            "Reply in 3-5 clear, helpful spoken sentences covering: (1) Identified tablet/product & active ingredients, (2) What purpose it is used for, (3) General usage timing & key precautions, and end with a brief note to confirm dosage with a doctor or pharmacist."
        }

        val researchPrompt = """
            You are Levi AI's background Product & Medicine Researcher.
            Identified item from user's phone camera / query:
            "$targetSubject"

            Search online for verified medical/product information and answer: what is this tablet or product used for?
            $languageRule
            Avoid clutter symbols or markdown headings so it reads smoothly aloud.
        """.trimIndent()

        if (!userApiKey.isNullOrBlank()) {
            val linearModels = listOf(PRIMARY_MODEL, SECONDARY_MODEL, FALLBACK_CHAT_MODEL)
            for ((idx, modelName) in linearModels.withIndex()) {
                val mode = if (idx < 2) GroundingMode.GOOGLE_SEARCH else GroundingMode.NONE
                try {
                    return callDirectGeminiWithKey(userApiKey, modelName, researchPrompt, groundingMode = mode)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isRecoverableModelFallbackError(e) || idx == linearModels.lastIndex) throw e
                }
            }
        }

        ensureTokensReadyForGemini4()
        return try {
            withTimeout(45_000L) {
                val resp = searchGroundedModel.generateContent(researchPrompt)
                val text = resp.text?.trim().orEmpty()
                val bundle = extractGroundingBundle(GroundingMode.GOOGLE_SEARCH, resp.candidates.firstOrNull()?.groundingMetadata)
                text to bundle
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                isTokenOrAppCheckError(e) -> {
                    refreshFirebaseTokensQuietly()
                    withTimeout(45_000L) {
                        val resp = searchGroundedModel.generateContent(researchPrompt)
                        val text = resp.text?.trim().orEmpty()
                        val bundle = extractGroundingBundle(GroundingMode.GOOGLE_SEARCH, resp.candidates.firstOrNull()?.groundingMetadata)
                        text to bundle
                    }
                }
                isRecoverableModelFallbackError(e) -> {
                    try {
                        withTimeout(45_000L) {
                            val resp = argonSearchGroundedModel.generateContent(researchPrompt)
                            val text = resp.text?.trim().orEmpty()
                            val bundle = extractGroundingBundle(GroundingMode.GOOGLE_SEARCH, resp.candidates.firstOrNull()?.groundingMetadata)
                            text to bundle
                        }
                    } catch (e2: CancellationException) {
                        throw e2
                    } catch (e2: Exception) {
                        if (isRecoverableModelFallbackError(e2)) {
                            withTimeout(45_000L) {
                                val fallbackText = fallbackChatModel.generateContent(researchPrompt).text?.trim().orEmpty()
                                fallbackText to GroundingBundle(mode = GroundingMode.NONE)
                            }
                        } else {
                            throw e2
                        }
                    }
                }
                else -> throw e
            }
        }
    }

    private suspend fun callDirectGeminiWithKey(
        apiKey: String,
        model: String,
        prompt: String,
        expectJson: Boolean = false,
        groundingMode: GroundingMode = GroundingMode.NONE
    ): Pair<String, GroundingBundle> = withTimeout(60_000L) {
        withContext(Dispatchers.IO) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val body = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
                if (expectJson) {
                    put(
                        "generationConfig",
                        JSONObject()
                            .put("temperature", 0.2)
                            .put("responseMimeType", "application/json")
                    )
                }
                when (groundingMode) {
                    GroundingMode.GOOGLE_SEARCH -> put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                    GroundingMode.GOOGLE_MAPS -> put("tools", JSONArray().put(JSONObject().put("google_maps", JSONObject())))
                    GroundingMode.NONE -> Unit
                }
            }
            executeGeminiRestCall(endpoint, body, groundingMode)
        }
    }

    private suspend fun callDirectGeminiAudioWithKey(
        apiKey: String,
        model: String,
        audioBytes: ByteArray,
        mimeType: String,
        instruction: String
    ): String = withTimeout(60_000L) {
        withContext(Dispatchers.IO) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val encodedAudio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
            val parts = JSONArray()
                .put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", mimeType)
                            .put("data", encodedAudio)
                    )
                )
                .put(JSONObject().put("text", instruction))
            val body = JSONObject().put(
                "contents",
                JSONArray().put(JSONObject().put("parts", parts))
            )
            executeGeminiRestCall(endpoint, body, GroundingMode.NONE).first
        }
    }

    private suspend fun callDirectGeminiVisionAudioWithKey(
        apiKey: String,
        model: String,
        imageBytes: ByteArray,
        audioBytes: ByteArray?,
        prompt: String
    ): String = withTimeout(30_000L) {
        withContext(Dispatchers.IO) {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val parts = JSONArray().put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", Base64.encodeToString(imageBytes, Base64.NO_WRAP))
                )
            )
            if (audioBytes != null) {
                parts.put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "audio/wav")
                            .put("data", Base64.encodeToString(audioBytes, Base64.NO_WRAP))
                    )
                )
            }
            parts.put(JSONObject().put("text", prompt))
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.25)
                        .put("responseMimeType", "application/json")
                )
            executeGeminiRestCall(endpoint, body, GroundingMode.NONE).first
        }
    }

    private fun executeGeminiRestCall(
        endpoint: String,
        payload: JSONObject,
        groundingMode: GroundingMode
    ): Pair<String, GroundingBundle> {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 45_000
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
            val json = JSONObject(raw)
            val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
                ?: return "" to GroundingBundle(mode = groundingMode)
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
            val textBuilder = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                    if (t.isNotEmpty()) textBuilder.append(t)
                }
            }
            val meta = candidate.optJSONObject("groundingMetadata")
            val webItems = mutableListOf<Triple<String?, String?, String?>>()
            val mapsItems = mutableListOf<Triple<String?, String?, String?>>()
            val chunks = meta?.optJSONArray("groundingChunks")
            if (chunks != null) {
                for (i in 0 until chunks.length()) {
                    val ch = chunks.optJSONObject(i) ?: continue
                    ch.optJSONObject("web")?.let { w ->
                        webItems.add(Triple(w.optString("uri"), w.optString("title"), w.optString("domain")))
                    }
                    ch.optJSONObject("maps")?.let { m ->
                        mapsItems.add(Triple(m.optString("uri"), m.optString("title"), m.optString("placeId")))
                    }
                }
            }
            val widgetHtml = meta?.optJSONObject("searchEntryPoint")?.optString("renderedContent")
            val bundle = buildGroundingBundle(groundingMode, webItems, mapsItems, widgetHtml)
            return textBuilder.toString().trim() to bundle
        } finally {
            conn.disconnect()
        }
    }
}
