package com.example.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.ai.ApiKeyStatus
import com.example.ai.GeneratedStudioMedia
import com.example.ai.GroundedStreamChunk
import com.example.ai.GroundingBundle
import com.example.ai.GroundingMode
import com.example.ai.DailyRoutineVoiceAction
import com.example.ai.LeviAiService
import com.example.ai.LeviCommandIntent
import com.example.ai.MediaStudioService
import com.example.ai.StudioAspectRatio
import com.example.ai.UserApiKeyStore
import com.example.data.AppUpdateEvaluator
import com.example.data.AppUpdateStatus
import com.example.data.AssistantMessage
import com.example.data.AssistantRole
import com.example.data.AutomationActionType
import com.example.data.AutomationCategory
import com.example.data.AutomationRoutine
import com.example.data.FamilyGroup
import com.example.data.FamilyItem
import com.example.data.FamilyItemType
import com.example.data.LeviRepository
import com.example.data.UserProfile
import com.example.firebase.FirebaseTokenDiagnostics
import com.example.firebase.verifyAndRefreshFirebaseTokens as runFirebaseTokenVerification
import com.example.voice.AutomationExecResult
import com.example.voice.BlindAssistLanguageMode
import com.example.voice.BlindCallTurn
import com.example.voice.ContactLookupHelper
import com.example.voice.ContactMatch
import com.example.voice.DailyRoutineScheduler
import com.example.voice.DailyScheduleConfig
import com.example.voice.DailyScheduleItem
import com.example.voice.DailyScheduleKind
import com.example.voice.DailyScheduleMath
import com.example.voice.DailyScheduleStore
import com.example.voice.FoundPhoneFile
import com.example.voice.IncomingAppMessage
import com.example.voice.LeviAccessibilityService
import com.example.voice.LeviBackgroundVoiceService
import com.example.voice.LeviBlindAssistService
import com.example.voice.LeviNotificationListenerService
import com.example.voice.MealAnchor
import com.example.voice.MusicPlaybackAction
import com.example.voice.MusicProvider
import com.example.voice.PhoneFileSearchHelper
import com.example.voice.ProductCameraCaptureHelper
import com.example.voice.RealTimeVoiceEngine
import com.example.voice.SystemAssistantHelper
import com.example.voice.SystemAutomationExecutor
import com.example.voice.TouchActionType
import com.example.voice.VoiceGuardStatus
import com.example.voice.VoicePrintManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AssistantProcessingState {
    IDLE,
    THINKING,
    STREAMING
}

data class VoiceEnrollmentUiState(
    val isOpen: Boolean = false,
    val currentStep: Int = 0,
    val totalSteps: Int = 3,
    val isRecording: Boolean = false,
    val isCompleted: Boolean = false,
    val isTestingMatch: Boolean = false,
    val testResultMessage: String? = null,
    val stepError: String? = null
)

data class PendingContactChoice(
    val isWhatsApp: Boolean,
    val query: String,
    val prefillMessage: String?,
    val matches: List<ContactMatch>,
    val fileToSend: FoundPhoneFile? = null
)

data class PendingMusicChoice(
    val provider: MusicProvider,
    val promptText: String,
    val quickMoods: List<Pair<String, String>> = listOf(
        "Tamil Melody" to "Tamil melody mood",
        "Tamil Vibe" to "Tamil party hits",
        "Tamil Sad" to "Tamil sad mood",
        "English Chill" to "English calm chill mood",
        "English Pop" to "English happy pop hits",
        "Workout" to "Workout energetic music",
        "Devotional" to "Tamil devotional songs"
    )
)

sealed interface StudioMediaUiState {
    data object Idle : StudioMediaUiState
    data class Generating(val isVideo: Boolean, val progressMessage: String) : StudioMediaUiState
    data class Ready(val media: GeneratedStudioMedia) : StudioMediaUiState
    data class Error(val message: String) : StudioMediaUiState
}

sealed interface ProductAnalysisUiState {
    data object Idle : ProductAnalysisUiState
    data class Working(val stage: String) : ProductAnalysisUiState
    data class Ready(
        val summary: String,
        val grounding: GroundingBundle,
        val previewBitmap: Bitmap?,
        val inTamil: Boolean
    ) : ProductAnalysisUiState
    data class Error(val message: String) : ProductAnalysisUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class LeviViewModel(
    private val repository: LeviRepository,
    private val aiService: LeviAiService,
    private val appContext: Context,
    val currentUserId: String,
    val currentUserDisplayName: String
) : ViewModel() {

    companion object {
        private const val TAG = "LeviViewModel"
        private const val STOP_TIMEOUT_MILLIS = 5000L
    }

    private fun <T> Flow<T>.asUiState(errorFallback: String): StateFlow<UiState<T>> =
        map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, errorFallback, rootError)
                emit(UiState.Error(rootError.localizedMessage ?: errorFallback))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val voicePrintManager = VoicePrintManager(appContext, currentUserId)
    val userApiKeyStore = UserApiKeyStore(appContext, currentUserId)
    val apiKeyStatus: StateFlow<ApiKeyStatus> = userApiKeyStore.status
    val voiceGuardStatus: StateFlow<VoiceGuardStatus> = voicePrintManager.status
    val enrollmentAmplitude: StateFlow<Float> = voicePrintManager.enrollmentAmplitude
    val enrollmentProgress: StateFlow<Float> = voicePrintManager.enrollmentProgress
    val recentAppMessages: StateFlow<List<IncomingAppMessage>> = LeviNotificationListenerService.recentMessages

    private val studioService = MediaStudioService()

    private val _hasNotificationAccess = MutableStateFlow(
        LeviNotificationListenerService.isPermissionGranted(appContext)
    )
    val hasNotificationAccess: StateFlow<Boolean> = _hasNotificationAccess.asStateFlow()

    private val _hasContactsPermission = MutableStateFlow(
        ContactLookupHelper.hasContactsPermission(appContext)
    )
    val hasContactsPermission: StateFlow<Boolean> = _hasContactsPermission.asStateFlow()

    private val _hasCallPhonePermission = MutableStateFlow(
        ContactLookupHelper.hasCallPhonePermission(appContext)
    )
    val hasCallPhonePermission: StateFlow<Boolean> = _hasCallPhonePermission.asStateFlow()

    private val _hasMicPermission = MutableStateFlow(
        SystemAssistantHelper.hasMicPermission(appContext)
    )
    val hasMicPermission: StateFlow<Boolean> = _hasMicPermission.asStateFlow()

    private val _hasCameraPermission = MutableStateFlow(
        SystemAssistantHelper.hasCameraPermission(appContext)
    )
    val hasCameraPermission: StateFlow<Boolean> = _hasCameraPermission.asStateFlow()

    private val _hasAnswerCallsPermission = MutableStateFlow(
        SystemAssistantHelper.hasAnswerCallsPermission(appContext)
    )
    val hasAnswerCallsPermission: StateFlow<Boolean> = _hasAnswerCallsPermission.asStateFlow()

    private val _hasNotificationsPermission = MutableStateFlow(
        SystemAssistantHelper.hasPostNotificationsPermission(appContext)
    )
    val hasNotificationsPermission: StateFlow<Boolean> = _hasNotificationsPermission.asStateFlow()

    private val _hasLinkedFolders = MutableStateFlow(
        PhoneFileSearchHelper.hasLinkedFolders(appContext)
    )
    val hasLinkedFolders: StateFlow<Boolean> = _hasLinkedFolders.asStateFlow()

    private val _linkedFolderCount = MutableStateFlow(
        SystemAssistantHelper.getFileSearchFolderUris(appContext).size
    )
    val linkedFolderCount: StateFlow<Int> = _linkedFolderCount.asStateFlow()

    private val _isDefaultAssistant = MutableStateFlow(
        SystemAssistantHelper.isDefaultAssistant(appContext)
    )
    val isDefaultAssistant: StateFlow<Boolean> = _isDefaultAssistant.asStateFlow()

    private val _isAccessibilityTouchEnabled = MutableStateFlow(
        SystemAssistantHelper.isAccessibilityTouchEnabled(appContext)
    )
    val isAccessibilityTouchEnabled: StateFlow<Boolean> = _isAccessibilityTouchEnabled.asStateFlow()

    private val _isBlindAssistEnabled = MutableStateFlow(
        SystemAssistantHelper.isBlindAssistEnabled(appContext)
    )
    val isBlindAssistEnabled: StateFlow<Boolean> = _isBlindAssistEnabled.asStateFlow()

    private val _isBlindDualCamera = MutableStateFlow(
        SystemAssistantHelper.isBlindDualCameraEnabled(appContext)
    )
    val isBlindDualCamera: StateFlow<Boolean> = _isBlindDualCamera.asStateFlow()

    val isBlindAssistActive: StateFlow<Boolean> = LeviBlindAssistService.isActive
    val isBlindVideoCallOpen: StateFlow<Boolean> = LeviBlindAssistService.isVideoCallOpen
    val blindLatestTamil: StateFlow<String> = LeviBlindAssistService.latestTamilInstruction
    val blindLatestEnglish: StateFlow<String> = LeviBlindAssistService.latestEnglishInstruction
    val blindSeenItems: StateFlow<List<String>> = LeviBlindAssistService.latestSeenItems
    val blindNavigationCue: StateFlow<String> = LeviBlindAssistService.navigationCue
    val blindIsHazardWarning: StateFlow<Boolean> = LeviBlindAssistService.isHazardWarning
    val blindPreviewBitmap: StateFlow<Bitmap?> = LeviBlindAssistService.latestPreviewBitmap
    val blindCallHistory: StateFlow<List<BlindCallTurn>> = LeviBlindAssistService.callHistory
    val blindLanguageMode: StateFlow<BlindAssistLanguageMode> = LeviBlindAssistService.languageMode
    val blindTamilTtsSupported: StateFlow<Boolean> = LeviBlindAssistService.tamilTtsSupported
    val isBlindAnalyzingQuestion: StateFlow<Boolean> = LeviBlindAssistService.isAnalyzingQuestion
    val blindCameraFacing: StateFlow<Int> = LeviBlindAssistService.currentCameraFacing
    val blindDualCameraActive: StateFlow<Boolean> = LeviBlindAssistService.dualCameraAlternating
    val blindStatusNote: StateFlow<String> = LeviBlindAssistService.statusNote

    private val _isRecordingVideoQuestion = MutableStateFlow(false)
    val isRecordingVideoQuestion: StateFlow<Boolean> = _isRecordingVideoQuestion.asStateFlow()

    val isBackgroundWakeRunning: StateFlow<Boolean> = LeviBackgroundVoiceService.isRunning

    private val _showSetupWizard = MutableStateFlow(
        !SystemAssistantHelper.isInitialSetupCompleted(appContext) ||
            !SystemAssistantHelper.hasAllCorePermissions(appContext)
    )
    val showSetupWizard: StateFlow<Boolean> = _showSetupWizard.asStateFlow()

    private val _foundPhoneFiles = MutableStateFlow<List<FoundPhoneFile>>(emptyList())
    val foundPhoneFiles: StateFlow<List<FoundPhoneFile>> = _foundPhoneFiles.asStateFlow()

    private val _isSearchingFiles = MutableStateFlow(false)
    val isSearchingFiles: StateFlow<Boolean> = _isSearchingFiles.asStateFlow()

    private val _lastFileSearchQuery = MutableStateFlow("")
    val lastFileSearchQuery: StateFlow<String> = _lastFileSearchQuery.asStateFlow()

    private val _studioState = MutableStateFlow<StudioMediaUiState>(StudioMediaUiState.Idle)
    val studioState: StateFlow<StudioMediaUiState> = _studioState.asStateFlow()

    private val _studioHistory = MutableStateFlow<List<GeneratedStudioMedia>>(emptyList())
    val studioHistory: StateFlow<List<GeneratedStudioMedia>> = _studioHistory.asStateFlow()

    private val _navigateToStudio = MutableStateFlow(false)
    val navigateToStudio: StateFlow<Boolean> = _navigateToStudio.asStateFlow()

    private val dailyScheduleStore = DailyScheduleStore(appContext, currentUserId)
    private val _dailyScheduleConfig = MutableStateFlow(dailyScheduleStore.load())
    val dailyScheduleConfig: StateFlow<DailyScheduleConfig> = _dailyScheduleConfig.asStateFlow()

    private val _canScheduleExactAlarms = MutableStateFlow(
        DailyRoutineScheduler.canScheduleExactAlarms(appContext)
    )
    val canScheduleExactAlarms: StateFlow<Boolean> = _canScheduleExactAlarms.asStateFlow()

    private val _productAnalysisState = MutableStateFlow<ProductAnalysisUiState>(ProductAnalysisUiState.Idle)
    val productAnalysisState: StateFlow<ProductAnalysisUiState> = _productAnalysisState.asStateFlow()

    private val _firebaseTokenStatus = MutableStateFlow(FirebaseTokenDiagnostics())
    val firebaseTokenStatus: StateFlow<FirebaseTokenDiagnostics> = _firebaseTokenStatus.asStateFlow()

    private val _updateSyncChecking = MutableStateFlow(false)
    private val _updateLastSyncLabel = MutableStateFlow("")
    private val _updateSyncError = MutableStateFlow<String?>(null)
    private val _updateBannerDismissed = MutableStateFlow(false)
    val updateBannerDismissed: StateFlow<Boolean> = _updateBannerDismissed.asStateFlow()

    val appUpdateState: StateFlow<AppUpdateStatus> =
        combine(
            repository.observeAppReleaseConfig(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Update server stream error", rootError)
                    _updateSyncError.value = rootError.localizedMessage
                    emit(null)
                },
            _updateSyncChecking,
            _updateLastSyncLabel,
            _updateSyncError
        ) { releaseConfig, checking, syncLabel, syncError ->
            AppUpdateEvaluator.evaluate(
                installedVersionCode = BuildConfig.VERSION_CODE,
                installedVersionName = BuildConfig.VERSION_NAME,
                config = releaseConfig,
                currentUid = currentUserId,
                currentEmail = Firebase.auth.currentUser?.email,
                isChecking = checking,
                lastSyncLabel = syncLabel,
                errorMessage = if (releaseConfig != null) null else syncError
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = AppUpdateEvaluator.evaluate(
                installedVersionCode = BuildConfig.VERSION_CODE,
                installedVersionName = BuildConfig.VERSION_NAME,
                config = null,
                currentUid = currentUserId,
                currentEmail = null,
                isChecking = true
            )
        )

    val userProfileState: StateFlow<UiState<UserProfile?>> =
        repository.observeUserProfile(currentUserId)
            .asUiState("Failed to load profile")

    val automationsState: StateFlow<UiState<List<AutomationRoutine>>> =
        repository.observeAutomations(currentUserId)
            .asUiState("Failed to load automations")

    val messagesState: StateFlow<UiState<List<AssistantMessage>>> =
        repository.observeConversations(currentUserId)
            .asUiState("Failed to load conversation history")

    val familiesState: StateFlow<UiState<List<FamilyGroup>>> =
        repository.observeMyFamilies(currentUserId)
            .asUiState("Failed to load family spaces")

    val activeFamily: StateFlow<FamilyGroup?> =
        combine(userProfileState, familiesState) { profileUi, familiesUi ->
            val families = (familiesUi as? UiState.Success)?.data ?: emptyList()
            val preferredId = (profileUi as? UiState.Success)?.data?.activeFamilyId
            families.firstOrNull { it.id == preferredId } ?: families.firstOrNull()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

    val familyItemsState: StateFlow<UiState<List<FamilyItem>>> =
        activeFamily.flatMapLatest { fam ->
            if (fam == null) {
                flowOf(UiState.Success(emptyList()))
            } else {
                repository.observeFamilyItems(fam.id, currentUserId)
                    .map<List<FamilyItem>, UiState<List<FamilyItem>>> { items ->
                        if (items.any { it.memberUids.toSet() != fam.memberUids.toSet() }) {
                            viewModelScope.launch {
                                repository.syncFamilyItemMembers(fam, items)
                            }
                        }
                        UiState.Success(items)
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Failed to observe family items", rootError)
                        emit(UiState.Error(rootError.localizedMessage ?: "Failed to load family items"))
                    }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    private val _processingState = MutableStateFlow(AssistantProcessingState.IDLE)
    val processingState: StateFlow<AssistantProcessingState> = _processingState.asStateFlow()

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _lastAutomationBanner = MutableStateFlow<String?>(null)
    val lastAutomationBanner: StateFlow<String?> = _lastAutomationBanner.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _groundingModeOverride = MutableStateFlow<GroundingMode?>(null)
    val groundingModeOverride: StateFlow<GroundingMode?> = _groundingModeOverride.asStateFlow()

    private val _messageGroundings = MutableStateFlow<Map<String, GroundingBundle>>(emptyMap())
    val messageGroundings: StateFlow<Map<String, GroundingBundle>> = _messageGroundings.asStateFlow()

    private val _isTranscribingAudio = MutableStateFlow(false)
    val isTranscribingAudio: StateFlow<Boolean> = _isTranscribingAudio.asStateFlow()

    private val _transcribedDraft = MutableStateFlow<String?>(null)
    val transcribedDraft: StateFlow<String?> = _transcribedDraft.asStateFlow()

    private val _isEnrollingVoice = MutableStateFlow(false)
    val isEnrollingVoice: StateFlow<Boolean> = _isEnrollingVoice.asStateFlow()

    private val _enrollmentUi = MutableStateFlow(VoiceEnrollmentUiState())
    val enrollmentUi: StateFlow<VoiceEnrollmentUiState> = _enrollmentUi.asStateFlow()
    private val capturedEnrollmentVectors = mutableListOf<FloatArray>()

    private val _pendingContactChoice = MutableStateFlow<PendingContactChoice?>(null)
    val pendingContactChoice: StateFlow<PendingContactChoice?> = _pendingContactChoice.asStateFlow()

    private val _pendingMusicChoice = MutableStateFlow<PendingMusicChoice?>(null)
    val pendingMusicChoice: StateFlow<PendingMusicChoice?> = _pendingMusicChoice.asStateFlow()

    private val _requestContactsCallPermission = MutableStateFlow(false)
    val requestContactsCallPermission: StateFlow<Boolean> = _requestContactsCallPermission.asStateFlow()

    private var pendingPermissionRetryAction: (suspend () -> Unit)? = null
    private var lastOpenedExternalTarget: String? = null
    private var pausedExternalAppTimestamp: Long = 0L

    val voiceEngine: RealTimeVoiceEngine = RealTimeVoiceEngine(
        context = appContext,
        scope = viewModelScope,
        voicePrintManager = voicePrintManager,
        onTranscriptFinalized = { transcript ->
            processUserCommand(transcript, fromVoice = true)
        },
        onAudioClipRecorded = { wavBytes, speakerApproved, score ->
            if (_isRecordingVideoQuestion.value) {
                submitVideoCallAudioQuestion(wavBytes)
            } else {
                processDirectAudio(wavBytes, speakerApproved, score)
            }
        },
        onSpeechPlaybackDone = {
            val profile = (userProfileState.value as? UiState.Success)?.data
            if (profile?.continuousVoice == true &&
                _processingState.value == AssistantProcessingState.IDLE &&
                !LeviBlindAssistService.isActive.value &&
                !_isTranscribingAudio.value &&
                !_enrollmentUi.value.isOpen
            ) {
                voiceEngine.startListening()
            }
        },
        onEngineError = { err ->
            if (_isRecordingVideoQuestion.value) {
                _isRecordingVideoQuestion.value = false
                LeviBlindAssistService.setExternalMicPaused(false)
            }
            _statusBanner.value = err
        },
        onTranscribeClipRecorded = { wavBytes ->
            transcribeClipToDraft(wavBytes)
        }
    )

    init {
        viewModelScope.launch {
            val res = repository.ensureUserProfileAndStarterAutomations(
                userId = currentUserId,
                displayName = currentUserDisplayName
            )
            res.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Failed to initialize Levi profile."
            }
            checkUpdateServer(showBanner = false)
        }
        viewModelScope.launch {
            userProfileState.collect { ui ->
                val prof = (ui as? UiState.Success)?.data
                if (prof != null) {
                    SystemAssistantHelper.saveRuntimeContext(appContext, currentUserId, prof.wakePhrase)
                }
            }
        }
        if (SystemAssistantHelper.isBackgroundWakeEnabled(appContext) &&
            SystemAssistantHelper.hasMicPermission(appContext) &&
            !LeviBackgroundVoiceService.isRunning.value
        ) {
            LeviBackgroundVoiceService.start(appContext)
        }
        if (_dailyScheduleConfig.value.isEnabled) {
            DailyRoutineScheduler.rescheduleAll(appContext, currentUserId)
        }
        verifyAndRefreshFirebaseTokens(showBanner = false)
    }

    fun checkUpdateServer(showBanner: Boolean = true) {
        viewModelScope.launch {
            _updateSyncChecking.value = true
            _updateSyncError.value = null
            val res = repository.syncWithUpdateServer(
                userId = currentUserId,
                userEmail = Firebase.auth.currentUser?.email
            )
            _updateSyncChecking.value = false
            res.onSuccess { cfg ->
                val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(Date())
                _updateLastSyncLabel.value = "Synced $timeStr"
                val hasNewer = cfg.latestVersionCode > BuildConfig.VERSION_CODE
                if (hasNewer) {
                    _updateBannerDismissed.value = false
                }
                if (showBanner) {
                    _statusBanner.value = if (hasNewer) {
                        "Update v${cfg.latestVersionName} available on Cloud Update Server."
                    } else {
                        "Connected to Levi Update Server • Running latest v${BuildConfig.VERSION_NAME}."
                    }
                }
            }.onFailure { e ->
                val msg = e.localizedMessage ?: "Unable to reach Cloud Update Server."
                _updateSyncError.value = msg
                if (showBanner) {
                    _statusBanner.value = msg
                }
            }
        }
    }

    fun dismissUpdateBanner() {
        _updateBannerDismissed.value = true
    }

    fun openAppUpdateLink() {
        val safeUrl = AppUpdateEvaluator.sanitizeHttpsUrl(appUpdateState.value.updateUrl)
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open update URL", e)
            _statusBanner.value = "Open $safeUrl in your browser to install the latest Levi AI update."
        }
    }

    fun publishAppReleaseUpdate(
        latestVersionCode: Int,
        minSupportedVersionCode: Int,
        latestVersionName: String,
        releaseNotes: String,
        updateUrl: String,
        serverOnline: Boolean,
        serverBanner: String,
        forceUpdate: Boolean
    ) {
        viewModelScope.launch {
            _updateSyncChecking.value = true
            val res = repository.publishAppReleaseUpdate(
                userId = currentUserId,
                latestVersionCode = latestVersionCode,
                minSupportedVersionCode = minSupportedVersionCode,
                latestVersionName = latestVersionName,
                releaseNotes = releaseNotes,
                updateUrl = updateUrl,
                serverOnline = serverOnline,
                serverBanner = serverBanner,
                forceUpdate = forceUpdate
            )
            _updateSyncChecking.value = false
            res.onSuccess {
                val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(Date())
                _updateLastSyncLabel.value = "Published $timeStr"
                _statusBanner.value = "Published v$latestVersionName (Build $latestVersionCode) to all connected users."
            }.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Failed to publish release update."
            }
        }
    }

    fun verifyAndRefreshFirebaseTokens(showBanner: Boolean = false) {
        viewModelScope.launch {
            _firebaseTokenStatus.value = _firebaseTokenStatus.value.copy(isChecking = true)
            val diag = runFirebaseTokenVerification(appContext, forceRefresh = true)
            _firebaseTokenStatus.value = diag
            if (showBanner) {
                _statusBanner.value = if (diag.authTokenValid && diag.appCheckTokenValid && diag.gemini4TokenValid) {
                    "Firebase User, App Check & ${diag.gemini4Model} tokens verified and refreshed."
                } else {
                    "Token check: Auth=${diag.authSummary} | App Check=${diag.appCheckSummary} | ${diag.gemini4TokenSummary}"
                }
            }
        }
    }

    fun refreshNotificationAccess() {
        _hasNotificationAccess.value = LeviNotificationListenerService.isPermissionGranted(appContext)
        _hasContactsPermission.value = ContactLookupHelper.hasContactsPermission(appContext)
        _hasCallPhonePermission.value = ContactLookupHelper.hasCallPhonePermission(appContext)
        _hasMicPermission.value = SystemAssistantHelper.hasMicPermission(appContext)
        _hasCameraPermission.value = SystemAssistantHelper.hasCameraPermission(appContext)
        _hasAnswerCallsPermission.value = SystemAssistantHelper.hasAnswerCallsPermission(appContext)
        _hasNotificationsPermission.value = SystemAssistantHelper.hasPostNotificationsPermission(appContext)
        _hasLinkedFolders.value = PhoneFileSearchHelper.hasLinkedFolders(appContext)
        _linkedFolderCount.value = SystemAssistantHelper.getFileSearchFolderUris(appContext).size
        _isDefaultAssistant.value = SystemAssistantHelper.isDefaultAssistant(appContext)
        _isAccessibilityTouchEnabled.value = SystemAssistantHelper.isAccessibilityTouchEnabled(appContext)
        _isBlindAssistEnabled.value = SystemAssistantHelper.isBlindAssistEnabled(appContext)
        _isBlindDualCamera.value = SystemAssistantHelper.isBlindDualCameraEnabled(appContext)
        _canScheduleExactAlarms.value = DailyRoutineScheduler.canScheduleExactAlarms(appContext)
        _dailyScheduleConfig.value = dailyScheduleStore.load()
    }

    fun openSetupWizard() {
        refreshNotificationAccess()
        _showSetupWizard.value = true
    }

    fun completeInitialSetup() {
        SystemAssistantHelper.markInitialSetupCompleted(appContext, true)
        _showSetupWizard.value = false
    }

    fun openAccessibilitySettings() {
        SystemAssistantHelper.openAccessibilitySettings(appContext)
    }

    fun setBackgroundWakeEnabled(enabled: Boolean) {
        if (enabled) {
            if (!SystemAssistantHelper.hasMicPermission(appContext)) {
                _statusBanner.value = "Grant Microphone permission first to run background Hey Levi."
                return
            }
            val started = LeviBackgroundVoiceService.start(appContext)
            _statusBanner.value = if (started) {
                "Background \"Hey Levi\" listener active."
            } else {
                "Could not start background voice service on this device."
            }
        } else {
            LeviBackgroundVoiceService.stop(appContext)
            _statusBanner.value = "Background \"Hey Levi\" listener stopped."
        }
    }

    fun setBlindAssistEnabled(enabled: Boolean) {
        SystemAssistantHelper.setBlindAssistEnabled(appContext, enabled)
        _isBlindAssistEnabled.value = enabled
        if (!enabled && LeviBlindAssistService.isActive.value) {
            LeviBlindAssistService.stop(appContext)
        }
        _statusBanner.value = if (enabled) {
            "Tamil Live Blind Guidance feature enabled."
        } else {
            "Tamil Live Blind Guidance disabled."
        }
    }

    fun setBlindDualCamera(enabled: Boolean) {
        SystemAssistantHelper.setBlindDualCameraEnabled(appContext, enabled)
        _isBlindDualCamera.value = enabled
    }

    fun startBlindAssist(
        destination: String = "",
        useFrontCamera: Boolean = false,
        dualCamera: Boolean = _isBlindDualCamera.value,
        openVideoCallUi: Boolean = true,
        preferEnglish: Boolean = false,
        initialQuestion: String? = null
    ): Boolean {
        if (!_isBlindAssistEnabled.value) {
            setBlindAssistEnabled(true)
        }
        if (!SystemAssistantHelper.hasCameraPermission(appContext) ||
            !SystemAssistantHelper.hasMicPermission(appContext)
        ) {
            _statusBanner.value = "Grant Camera and Microphone permissions first for Live Camera Vision."
            return false
        }
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        val started = LeviBlindAssistService.start(
            context = appContext,
            destination = destination,
            useFrontCamera = useFrontCamera,
            dualCamera = dualCamera,
            openVideoCallUi = openVideoCallUi,
            preferEnglish = preferEnglish,
            initialQuestion = initialQuestion
        )
        _statusBanner.value = if (started) {
            "Live Camera Assistant started (${if (dualCamera) "Dual Cameras" else if (useFrontCamera) "Front Camera" else "Rear Camera"})."
        } else {
            "Could not start Live Camera Assistant."
        }
        return started
    }

    fun stopBlindAssist() {
        _isRecordingVideoQuestion.value = false
        LeviBlindAssistService.setExternalMicPaused(false)
        LeviBlindAssistService.stop(appContext)
        _statusBanner.value = "Stopped live camera assistant."
    }

    fun openBlindVideoCall() {
        if (LeviBlindAssistService.isActive.value) {
            LeviBlindAssistService.setVideoCallOpen(true)
        } else {
            startBlindAssist(openVideoCallUi = true)
        }
    }

    fun minimizeBlindVideoCall() {
        LeviBlindAssistService.setVideoCallOpen(false)
        _statusBanner.value = "Video call minimized — background audio guidance continues."
    }

    fun scanBlindCameraNow() {
        LeviBlindAssistService.triggerScanNow(appContext)
    }

    fun askBlindCameraQuestion(questionText: String) {
        val clean = questionText.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            LeviBlindAssistService.askCameraQuestion(questionText = clean)
        }
    }

    fun toggleVideoCallMicQuestion() {
        if (!LeviBlindAssistService.isActive.value) return
        if (_isRecordingVideoQuestion.value) {
            voiceEngine.stopListening()
            return
        }
        _isRecordingVideoQuestion.value = true
        LeviBlindAssistService.setExternalMicPaused(true)
        voiceEngine.startListening()
    }

    private fun submitVideoCallAudioQuestion(wavBytes: ByteArray) {
        _isRecordingVideoQuestion.value = false
        viewModelScope.launch {
            try {
                LeviBlindAssistService.askCameraQuestion(audioBytes = wavBytes)
            } finally {
                LeviBlindAssistService.setExternalMicPaused(false)
            }
        }
    }

    fun setBlindLanguageMode(mode: BlindAssistLanguageMode) {
        LeviBlindAssistService.setLanguageMode(mode)
    }

    fun toggleBlindDualCameraLive() {
        val next = !LeviBlindAssistService.dualCameraAlternating.value
        setBlindDualCamera(next)
        LeviBlindAssistService.setDualCameraAlternating(next)
    }

    fun switchBlindAssistCamera(useFront: Boolean) {
        LeviBlindAssistService.switchCamera(appContext, useFront)
    }

    fun updateBlindAssistDestination(destination: String) {
        LeviBlindAssistService.updateDestination(destination)
    }

    fun persistSearchFolder(treeUri: Uri) {
        val ok = PhoneFileSearchHelper.persistFolderGrant(appContext, treeUri)
        refreshNotificationAccess()
        _statusBanner.value = if (ok) {
            "Phone folder linked for voice file search & WhatsApp sharing."
        } else {
            "Could not save permission for that folder."
        }
    }

    fun clearSearchFolders() {
        SystemAssistantHelper.clearFileSearchFolders(appContext)
        refreshNotificationAccess()
        _foundPhoneFiles.value = emptyList()
        _statusBanner.value = "Cleared linked search folders."
    }

    fun searchPhoneFiles(query: String) {
        val clean = query.trim()
        _lastFileSearchQuery.value = clean
        viewModelScope.launch {
            _isSearchingFiles.value = true
            val results = withContext(Dispatchers.IO) {
                PhoneFileSearchHelper.searchFiles(appContext, clean)
            }
            _foundPhoneFiles.value = results
            _isSearchingFiles.value = false
            if (results.isEmpty() && !PhoneFileSearchHelper.hasLinkedFolders(appContext)) {
                _statusBanner.value = "Link Downloads or Documents in Studio so Levi can search all phone files."
            }
        }
    }

    fun clearFoundPhoneFiles() {
        _foundPhoneFiles.value = emptyList()
        _lastFileSearchQuery.value = ""
    }

    fun openPhoneFile(file: FoundPhoneFile) {
        val exec = SystemAutomationExecutor.openPhoneFile(
            context = appContext,
            fileUri = file.uri,
            mimeType = file.mimeType,
            fileName = file.displayName
        )
        _statusBanner.value = exec.summary
    }

    fun sendFileViaWhatsApp(
        file: FoundPhoneFile,
        recipientQuery: String?,
        message: String?
    ) {
        val exec = SystemAutomationExecutor.sendFileToWhatsApp(
            context = appContext,
            fileUri = file.uri,
            mimeType = file.mimeType,
            fileName = file.displayName,
            recipientQuery = recipientQuery,
            message = message
        )
        if (exec.requiresContactsPermission) {
            pendingPermissionRetryAction = {
                sendFileViaWhatsApp(file, recipientQuery, message)
            }
            _requestContactsCallPermission.value = true
        }
        if (exec.ambiguousContacts.isNotEmpty()) {
            _pendingContactChoice.value = PendingContactChoice(
                isWhatsApp = true,
                query = recipientQuery.orEmpty(),
                prefillMessage = message,
                matches = exec.ambiguousContacts,
                fileToSend = file
            )
        }
        if (exec.launchedSystemIntent) {
            pausedExternalAppTimestamp = System.currentTimeMillis()
        }
        _lastAutomationBanner.value = "WhatsApp File Share • ${exec.summary}"
        _statusBanner.value = exec.summary
    }

    fun consumeNavigateToStudio() {
        _navigateToStudio.value = false
    }

    // --- OPT-IN DAILY MEAL & TABLET SCHEDULE ---

    private fun saveAndRescheduleDailyConfig(updated: DailyScheduleConfig) {
        dailyScheduleStore.save(updated)
        _dailyScheduleConfig.value = updated
        if (updated.isEnabled) {
            DailyRoutineScheduler.rescheduleAll(appContext, currentUserId)
        } else {
            DailyRoutineScheduler.cancelAll(appContext, currentUserId)
        }
    }

    fun setDailyScheduleEnabled(enabled: Boolean) {
        val current = _dailyScheduleConfig.value
        val nextItems = if (enabled && current.items.isEmpty()) {
            DailyScheduleMath.defaultMealItems(
                breakfastMin = current.breakfastMinutes,
                lunchMin = current.lunchMinutes,
                dinnerMin = current.dinnerMinutes
            )
        } else {
            current.items
        }
        saveAndRescheduleDailyConfig(current.copy(isEnabled = enabled, items = nextItems))
        _statusBanner.value = if (enabled) {
            "Daily meal & tablet schedule enabled using your real phone time."
        } else {
            "Daily meal & tablet schedule turned off."
        }
    }

    fun setDailyScheduleTamil(tamilEnabled: Boolean) {
        val current = _dailyScheduleConfig.value
        saveAndRescheduleDailyConfig(current.copy(tamilEnabled = tamilEnabled))
        _statusBanner.value = if (tamilEnabled) {
            "Tamil (தமிழ்) voice active for daily reminders & product analysis."
        } else {
            "Switched daily reminders & product analysis to English."
        }
    }

    fun updateMealAnchorTime(mealKey: String, hour: Int, minute: Int) {
        val current = _dailyScheduleConfig.value
        val mins = (hour.coerceIn(0, 23) * 60) + minute.coerceIn(0, 59)
        val baseItems = if (current.items.isEmpty()) {
            DailyScheduleMath.defaultMealItems(current.breakfastMinutes, current.lunchMinutes, current.dinnerMinutes)
        } else {
            current.items
        }
        val updated = when {
            mealKey.contains("breakfast", ignoreCase = true) -> current.copy(
                breakfastMinutes = mins,
                items = baseItems.map { if (it.id == "meal_breakfast") it.copy(fixedMinutes = mins) else it }
            )
            mealKey.contains("lunch", ignoreCase = true) -> current.copy(
                lunchMinutes = mins,
                items = baseItems.map { if (it.id == "meal_lunch") it.copy(fixedMinutes = mins) else it }
            )
            else -> current.copy(
                dinnerMinutes = mins,
                items = baseItems.map { if (it.id == "meal_dinner") it.copy(fixedMinutes = mins) else it }
            )
        }
        saveAndRescheduleDailyConfig(updated)
        val formatted = DailyScheduleMath.formatMinutesOfDay(mins, updated.tamilEnabled)
        _statusBanner.value = "Updated $mealKey to $formatted & synced dependent tablets in real time."
    }

    fun addOrUpdateDailyScheduleItem(
        existingId: String? = null,
        title: String,
        kind: DailyScheduleKind,
        anchor: MealAnchor,
        offsetMinutes: Int,
        fixedHour: Int,
        fixedMinute: Int,
        enabled: Boolean = true
    ) {
        val cleanTitle = title.trim().ifBlank { "Daily Reminder" }
        val current = _dailyScheduleConfig.value
        val seedItems = if (current.items.isEmpty()) {
            DailyScheduleMath.defaultMealItems(current.breakfastMinutes, current.lunchMinutes, current.dinnerMinutes)
        } else {
            current.items
        }
        val fixedMin = (fixedHour.coerceIn(0, 23) * 60) + fixedMinute.coerceIn(0, 59)
        val newItem = DailyScheduleItem(
            id = existingId ?: "item_${UUID.randomUUID().toString().take(8)}",
            title = cleanTitle,
            kind = kind,
            anchor = anchor,
            offsetMinutes = offsetMinutes.coerceIn(0, 240),
            fixedMinutes = fixedMin,
            enabled = enabled
        )
        val nextItems = if (existingId != null && seedItems.any { it.id == existingId }) {
            seedItems.map { if (it.id == existingId) newItem else it }
        } else {
            seedItems + newItem
        }
        val updated = current.copy(isEnabled = true, items = nextItems)
        saveAndRescheduleDailyConfig(updated)
        val triggerMin = DailyScheduleMath.resolveTriggerMinutes(newItem, updated)
        val triggerStr = DailyScheduleMath.formatMinutesOfDay(triggerMin, updated.tamilEnabled)
        _statusBanner.value = "Scheduled \"$cleanTitle\" at $triggerStr."
    }

    fun toggleDailyScheduleItem(itemId: String, enabled: Boolean) {
        val current = _dailyScheduleConfig.value
        val next = current.items.map { if (it.id == itemId) it.copy(enabled = enabled) else it }
        saveAndRescheduleDailyConfig(current.copy(items = next))
    }

    fun deleteDailyScheduleItem(itemId: String) {
        val current = _dailyScheduleConfig.value
        val next = current.items.filterNot { it.id == itemId }
        saveAndRescheduleDailyConfig(current.copy(items = next))
    }

    fun testDailyAlertSpeechNow(item: DailyScheduleItem) {
        val cfg = _dailyScheduleConfig.value
        val speech = DailyScheduleMath.formatAlertSpeech(
            item = item,
            nowMillis = System.currentTimeMillis(),
            isTamil = cfg.tamilEnabled
        )
        _statusBanner.value = speech
        voiceEngine.speak(speech, useTamil = cfg.tamilEnabled)
    }

    fun openExactAlarmPermissionSettings() {
        DailyRoutineScheduler.openExactAlarmSettings(appContext)
    }

    // --- TABLET & PRODUCT CAMERA RESEARCHER ---

    fun clearProductAnalysis() {
        _productAnalysisState.value = ProductAnalysisUiState.Idle
    }

    fun analyzeProductWithBitmap(
        bitmap: Bitmap?,
        queryHint: String = "",
        inTamil: Boolean = _dailyScheduleConfig.value.tamilEnabled,
        postToChat: Boolean = false
    ) {
        viewModelScope.launch {
            if (bitmap == null && queryHint.isBlank()) {
                _productAnalysisState.value = ProductAnalysisUiState.Error(
                    "Provide a camera photo, live camera scan, or tablet name to analyze."
                )
                return@launch
            }
            _productAnalysisState.value = ProductAnalysisUiState.Working(
                if (bitmap != null) "Reading label & researching purpose online…" else "Researching tablet/product online…"
            )
            try {
                val (summary, bundle) = aiService.researchProductOrTablet(
                    bitmap = bitmap,
                    queryHint = queryHint,
                    inTamil = inTamil,
                    userApiKey = userApiKeyStore.getApiKey()
                )
                val finalSummary = summary.ifBlank {
                    "Could not clearly read that tablet or product. Hold the label closer in bright light and try again."
                }
                _productAnalysisState.value = ProductAnalysisUiState.Ready(
                    summary = finalSummary,
                    grounding = bundle,
                    previewBitmap = bitmap,
                    inTamil = inTamil
                )
                if (bundle.hasSources) {
                    _messageGroundings.value = _messageGroundings.value + (finalSummary to bundle)
                }
                val autoSpeak = (userProfileState.value as? UiState.Success)?.data?.autoSpeak ?: true
                if (postToChat) {
                    finishWithActionReply(
                        reply = finalSummary,
                        automationName = if (inTamil) "Product AI (தமிழ்)" else "Product & Tablet AI",
                        actionSummary = bundle.toConciseSummary() ?: "Researched product purpose",
                        autoSpeak = autoSpeak,
                        useTamilSpeech = inTamil
                    )
                } else {
                    _statusBanner.value = "Product research ready."
                    if (autoSpeak) voiceEngine.speak(finalSummary, useTamil = inTamil)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Product research failed", e)
                val msg = LeviAiService.formatFriendlyAiError(e)
                _productAnalysisState.value = ProductAnalysisUiState.Error(msg)
                if (postToChat) {
                    _processingState.value = AssistantProcessingState.IDLE
                    repository.addMessage(
                        userId = currentUserId,
                        role = AssistantRole.LEVI,
                        text = msg,
                        voiceInput = false
                    )
                }
                _statusBanner.value = msg
            }
        }
    }

    fun analyzeProductWithLiveCamera(
        queryHint: String = "",
        inTamil: Boolean = _dailyScheduleConfig.value.tamilEnabled,
        postToChat: Boolean = false
    ) {
        viewModelScope.launch {
            if (!SystemAssistantHelper.hasCameraPermission(appContext)) {
                val msg = "Camera permission is required for live tablet & product analysis."
                _productAnalysisState.value = ProductAnalysisUiState.Error(msg)
                _statusBanner.value = msg
                return@launch
            }
            _productAnalysisState.value = ProductAnalysisUiState.Working("Capturing live camera view…")
            val frameRes = ProductCameraCaptureHelper.captureLiveCameraFrame(appContext)
            frameRes.onSuccess { bmp ->
                analyzeProductWithBitmap(bmp, queryHint, inTamil, postToChat)
            }.onFailure { err ->
                if (queryHint.isNotBlank()) {
                    analyzeProductWithBitmap(null, queryHint, inTamil, postToChat)
                } else {
                    val msg = err.localizedMessage ?: "Live camera capture failed."
                    _productAnalysisState.value = ProductAnalysisUiState.Error(msg)
                    _statusBanner.value = msg
                }
            }
        }
    }

    fun generateStudioImage(
        prompt: String,
        aspectRatio: StudioAspectRatio = StudioAspectRatio.SQUARE,
        referenceBitmap: Bitmap? = null
    ) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a prompt describing the image you want to create."
            return
        }
        viewModelScope.launch {
            _studioState.value = StudioMediaUiState.Generating(
                isVideo = false,
                progressMessage = if (referenceBitmap != null) {
                    "Editing image with Gemini 4 Hydrogen Studio…"
                } else {
                    "Generating image with Gemini 4 Hydrogen Studio…"
                }
            )
            try {
                val media = studioService.generateImage(
                    context = appContext,
                    prompt = clean,
                    aspectRatio = aspectRatio,
                    referenceBitmap = referenceBitmap,
                    userApiKey = userApiKeyStore.getApiKey()
                )
                _studioHistory.value = listOf(media) + _studioHistory.value
                _studioState.value = StudioMediaUiState.Ready(media)
                _statusBanner.value = "Image generated and saved (${media.file.name})."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Studio image generation failed", e)
                val msg = LeviAiService.formatFriendlyAiError(e)
                _studioState.value = StudioMediaUiState.Error(msg)
                _statusBanner.value = msg
            }
        }
    }

    fun generateStudioVideo(
        prompt: String,
        aspectRatio: StudioAspectRatio = StudioAspectRatio.PORTRAIT
    ) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a prompt describing the video you want to create."
            return
        }
        viewModelScope.launch {
            _studioState.value = StudioMediaUiState.Generating(
                isVideo = true,
                progressMessage = "Starting AI video storyboard…"
            )
            try {
                val media = studioService.generateVideo(
                    context = appContext,
                    prompt = clean,
                    aspectRatio = aspectRatio,
                    userApiKey = userApiKeyStore.getApiKey(),
                    onProgress = { stage ->
                        _studioState.value = StudioMediaUiState.Generating(
                            isVideo = true,
                            progressMessage = stage
                        )
                    }
                )
                _studioHistory.value = listOf(media) + _studioHistory.value
                _studioState.value = StudioMediaUiState.Ready(media)
                _statusBanner.value = "MP4 video created (${media.file.name})."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Studio video generation failed", e)
                val msg = LeviAiService.formatFriendlyAiError(e)
                _studioState.value = StudioMediaUiState.Error(msg)
                _statusBanner.value = msg
            }
        }
    }

    fun onAppResumed() {
        refreshNotificationAccess()
        verifyAndRefreshFirebaseTokens(showBanner = false)
        checkUpdateServer(showBanner = false)
        val pausedAt = pausedExternalAppTimestamp
        if (pausedAt > 0L) {
            pausedExternalAppTimestamp = 0L
            val withinWindow = (System.currentTimeMillis() - pausedAt) < 15 * 60 * 1000L
            if (withinWindow) {
                viewModelScope.launch {
                    maybeResumeContinuousListening()
                }
            }
        }
    }

    fun requestContactsAndCallPermissions() {
        _requestContactsCallPermission.value = true
    }

    fun onContactsPermissionResult(contactsGranted: Boolean) {
        _requestContactsCallPermission.value = false
        refreshNotificationAccess()
        val retry = pendingPermissionRetryAction
        pendingPermissionRetryAction = null
        if (contactsGranted && retry != null) {
            viewModelScope.launch {
                retry()
            }
        } else if (!contactsGranted && retry != null) {
            _statusBanner.value = "Contacts permission is needed to find people by name for calls & WhatsApp."
        }
    }

    fun dismissPendingContactChoice() {
        _pendingContactChoice.value = null
    }

    fun dismissPendingMusicChoice() {
        _pendingMusicChoice.value = null
    }

    fun selectMusicMoodSuggestion(moodOrSongQuery: String) {
        val pending = _pendingMusicChoice.value ?: return
        _pendingMusicChoice.value = null
        val autoSpeak = (userProfileState.value as? UiState.Success)?.data?.autoSpeak ?: true
        viewModelScope.launch {
            _processingState.value = AssistantProcessingState.THINKING
            try {
                executeMusicPlayPlan(
                    provider = pending.provider,
                    rawQuery = moodOrSongQuery,
                    languageHint = null,
                    moodHint = null,
                    autoSpeak = autoSpeak
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _processingState.value = AssistantProcessingState.IDLE
                _statusBanner.value = LeviAiService.formatFriendlyAiError(e)
            }
        }
    }

    fun openSelectedMusicAppHome() {
        val pending = _pendingMusicChoice.value ?: return
        _pendingMusicChoice.value = null
        val autoSpeak = (userProfileState.value as? UiState.Success)?.data?.autoSpeak ?: true
        val target = if (pending.provider == MusicProvider.AMAZON_MUSIC) "amazon music" else "spotify"
        viewModelScope.launch {
            val exec = SystemAutomationExecutor.openAppOrUrl(appContext, target)
            finishWithActionReply(
                reply = exec.summary,
                automationName = pending.provider.label,
                actionSummary = exec.summary,
                autoSpeak = autoSpeak,
                launchedExternalApp = exec.launchedSystemIntent
            )
        }
    }

    fun selectAmbiguousContact(match: ContactMatch) {
        val choice = _pendingContactChoice.value ?: return
        _pendingContactChoice.value = null
        val autoSpeak = (userProfileState.value as? UiState.Success)?.data?.autoSpeak ?: true
        viewModelScope.launch {
            val exec = if (choice.fileToSend != null) {
                SystemAutomationExecutor.sendFileToWhatsApp(
                    context = appContext,
                    fileUri = choice.fileToSend.uri,
                    mimeType = choice.fileToSend.mimeType,
                    fileName = choice.fileToSend.displayName,
                    recipientQuery = match.displayName,
                    explicitPhone = match.phoneNumber,
                    message = choice.prefillMessage
                )
            } else if (choice.isWhatsApp) {
                SystemAutomationExecutor.openWhatsAppChat(
                    context = appContext,
                    recipientQuery = match.displayName,
                    explicitPhone = match.phoneNumber,
                    message = choice.prefillMessage
                )
            } else {
                SystemAutomationExecutor.dialPhone(
                    context = appContext,
                    phoneOrQuery = match.phoneNumber,
                    contactLabel = match.displayName
                )
            }
            finishWithActionReply(
                reply = exec.summary,
                automationName = if (choice.fileToSend != null) {
                    "WhatsApp File Share"
                } else if (choice.isWhatsApp) {
                    "WhatsApp Chat"
                } else {
                    "Phone Dialer"
                },
                actionSummary = exec.summary,
                autoSpeak = autoSpeak,
                launchedExternalApp = exec.launchedSystemIntent
            )
        }
    }

    fun openNotificationAccessSettings() {
        SystemAutomationExecutor.openNotificationAccessSettings(appContext)
    }

    fun openVoiceEnrollment() {
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        capturedEnrollmentVectors.clear()
        _enrollmentUi.value = VoiceEnrollmentUiState(
            isOpen = true,
            currentStep = 0,
            totalSteps = 3,
            isRecording = false,
            isCompleted = false,
            stepError = null
        )
    }

    fun closeVoiceEnrollment() {
        if (_enrollmentUi.value.isRecording || _enrollmentUi.value.isTestingMatch) return
        capturedEnrollmentVectors.clear()
        _enrollmentUi.value = VoiceEnrollmentUiState()
    }

    fun stopEnrollmentRecordingEarly() {
        voicePrintManager.stopCurrentRecordingEarly()
    }

    fun recordEnrollmentStep() {
        val current = _enrollmentUi.value
        if (current.isRecording || current.isCompleted) return

        viewModelScope.launch {
            voiceEngine.stopListening()
            voiceEngine.stopSpeaking()
            LeviBackgroundVoiceService.pauseAndAwaitMicRelease()
            _isEnrollingVoice.value = true
            _enrollmentUi.value = current.copy(isRecording = true, stepError = null)

            val res = voicePrintManager.recordEnrollmentSample(maxDurationMs = 4500L)
            _isEnrollingVoice.value = false

            res.onSuccess { vector ->
                capturedEnrollmentVectors.add(vector)
                val nextStep = capturedEnrollmentVectors.size
                if (nextStep >= current.totalSteps) {
                    val commitRes = voicePrintManager.commitEnrolledSamples(capturedEnrollmentVectors)
                    commitRes.onSuccess {
                        _enrollmentUi.value = current.copy(
                            currentStep = current.totalSteps,
                            isRecording = false,
                            isCompleted = true,
                            stepError = null
                        )
                        _statusBanner.value = "Vocal fingerprint saved for $currentUserDisplayName. Voice Guard active."
                    }.onFailure { err ->
                        _enrollmentUi.value = current.copy(
                            isRecording = false,
                            stepError = err.localizedMessage ?: "Could not save vocal fingerprint."
                        )
                    }
                } else {
                    _enrollmentUi.value = current.copy(
                        currentStep = nextStep,
                        isRecording = false,
                        isCompleted = false,
                        stepError = null
                    )
                }
            }.onFailure { err ->
                _enrollmentUi.value = current.copy(
                    isRecording = false,
                    stepError = err.localizedMessage ?: "Couldn't hear clearly. Speak naturally into the mic."
                )
            }
        }
    }

    fun testVoiceMatchInSheet() {
        val current = _enrollmentUi.value
        if (current.isTestingMatch || current.isRecording) return
        viewModelScope.launch {
            voiceEngine.stopListening()
            voiceEngine.stopSpeaking()
            _enrollmentUi.value = current.copy(
                isTestingMatch = true,
                testResultMessage = null,
                stepError = null
            )
            val res = voicePrintManager.testVoiceMatch()
            res.onSuccess { (approved, score) ->
                val pct = (score * 100).toInt()
                val msg = if (approved) {
                    "Verified ($pct% match) — Welcome, $currentUserDisplayName."
                } else {
                    "Not recognized ($pct% match) — Blocked by Voice Guard."
                }
                _enrollmentUi.value = _enrollmentUi.value.copy(
                    isTestingMatch = false,
                    testResultMessage = msg
                )
            }.onFailure { err ->
                _enrollmentUi.value = _enrollmentUi.value.copy(
                    isTestingMatch = false,
                    stepError = err.localizedMessage ?: "Voice test failed."
                )
            }
        }
    }

    fun enrollOwnerVoice() {
        openVoiceEnrollment()
    }

    fun setVoiceGuardEnabled(enabled: Boolean) {
        if (enabled && !voiceGuardStatus.value.isEnrolled) {
            _statusBanner.value = "Record your vocal fingerprint first to enable Voice Guard."
            openVoiceEnrollment()
            return
        }
        voicePrintManager.setGuardEnabled(enabled)
    }

    fun clearVoiceEnrollment() {
        voicePrintManager.clearEnrollment()
        _statusBanner.value = "Vocal fingerprint cleared."
    }

    fun showBanner(message: String) {
        _statusBanner.value = message
    }

    fun dismissStatusBanner() {
        _statusBanner.value = null
    }

    fun dismissAutomationBanner() {
        _lastAutomationBanner.value = null
    }

    fun setGroundingModeOverride(mode: GroundingMode?) {
        _groundingModeOverride.value = if (_groundingModeOverride.value == mode) null else mode
        _statusBanner.value = when (_groundingModeOverride.value) {
            GroundingMode.GOOGLE_SEARCH -> "Web Search grounding enabled (gemini-4-hydrogen)"
            GroundingMode.GOOGLE_MAPS -> "Google Maps grounding enabled (gemini-4-hydrogen)"
            else -> "Smart Auto-Grounding active"
        }
    }

    fun startVoiceTranscription() {
        voiceEngine.startTranscribeCapture()
    }

    fun consumeTranscribedDraft() {
        _transcribedDraft.value = null
    }

    fun saveCustomApiKey(rawKey: String) {
        userApiKeyStore.saveApiKey(rawKey)
        _statusBanner.value = if (userApiKeyStore.getApiKey() != null) {
            "Personal Gemini API key saved on this device."
        } else {
            "Switched back to auto-connected Firebase AI Logic."
        }
    }

    fun clearCustomApiKey() {
        userApiKeyStore.clearApiKey()
        _statusBanner.value = "Cleared personal API key — using Firebase AI Logic."
    }

    private fun transcribeClipToDraft(wavBytes: ByteArray) {
        viewModelScope.launch {
            _isTranscribingAudio.value = true
            try {
                val transcript = aiService.transcribeAndUnderstandAudio(
                    audioBytes = wavBytes,
                    mimeType = "audio/wav",
                    userApiKey = userApiKeyStore.getApiKey()
                )
                if (transcript.isBlank() || transcript.equals("EMPTY", ignoreCase = true)) {
                    _statusBanner.value = "Didn't hear intelligible speech to transcribe."
                } else {
                    _transcribedDraft.value = transcript
                    _statusBanner.value = "Transcribed with gemini-4-hydrogen"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Audio transcription failed", e)
                _statusBanner.value = LeviAiService.formatFriendlyAiError(e)
            } finally {
                _isTranscribingAudio.value = false
            }
        }
    }

    private fun processDirectAudio(wavBytes: ByteArray, speakerApproved: Boolean, similarityScore: Float) {
        viewModelScope.launch {
            if (!speakerApproved) {
                val pct = (similarityScore * 100).toInt()
                val msg = "Voice not recognized ($pct% match). Action blocked by Owner Voice Guard."
                _statusBanner.value = msg
                _lastAutomationBanner.value = "Voice Guard • Unverified speaker blocked"
                val autoSpeak = (userProfileState.value as? UiState.Success)?.data?.autoSpeak ?: true
                if (autoSpeak) {
                    voiceEngine.speak("Sorry, I only run voice commands for my enrolled owner.")
                }
                return@launch
            }

            _processingState.value = AssistantProcessingState.THINKING
            try {
                val transcript = aiService.transcribeAndUnderstandAudio(
                    audioBytes = wavBytes,
                    mimeType = "audio/wav",
                    userApiKey = userApiKeyStore.getApiKey()
                )
                if (transcript.isBlank() || transcript.equals("EMPTY", ignoreCase = true)) {
                    _processingState.value = AssistantProcessingState.IDLE
                    _statusBanner.value = "Couldn't hear a clear voice command. Please try again."
                } else {
                    processUserCommand(transcript, fromVoice = true)
                }
            } catch (e: TimeoutCancellationException) {
                _processingState.value = AssistantProcessingState.IDLE
                _statusBanner.value = "Audio transcription timed out after 60 seconds."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Direct audio transcription failed", e)
                _processingState.value = AssistantProcessingState.IDLE
                val detail = LeviAiService.formatFriendlyAiError(e)
                _statusBanner.value = detail
                repository.addMessage(
                    userId = currentUserId,
                    role = AssistantRole.LEVI,
                    text = "I verified your Voice ID, but could not transcribe your audio: $detail",
                    voiceInput = false
                )
            }
        }
    }

    fun processUserCommand(rawText: String, fromVoice: Boolean = false) {
        val text = rawText.trim()
        if (text.isEmpty()) return

        viewModelScope.launch {
            _processingState.value = AssistantProcessingState.THINKING
            _streamingReply.value = ""
            _statusBanner.value = null
            _pendingContactChoice.value = null

            val profile = (userProfileState.value as? UiState.Success)?.data
            val wakePhrase = profile?.wakePhrase ?: "Hey Levi"
            val autoSpeak = profile?.autoSpeak ?: true
            val automations = (automationsState.value as? UiState.Success)?.data ?: emptyList()
            val family = activeFamily.value
            val familyItems = (familyItemsState.value as? UiState.Success)?.data ?: emptyList()
            val history = ((messagesState.value as? UiState.Success)?.data ?: emptyList())
                .map { it.role to it.text }

            repository.addMessage(
                userId = currentUserId,
                role = AssistantRole.USER,
                text = text,
                voiceInput = fromVoice
            )

            try {
                val normalized = text.replace(wakePhrase, "", ignoreCase = true).trim().lowercase()
                if (LeviBlindAssistService.isActive.value &&
                    (normalized == "stop" || normalized == "stop guidance" || normalized == "stop blind assist" ||
                        normalized.contains("நிறுத்து") || normalized.contains("niruthu"))
                ) {
                    LeviBlindAssistService.stop(appContext)
                    finishWithActionReply(
                        reply = "Stopped Tamil live camera guidance.",
                        automationName = "Blind Assist (Tamil)",
                        actionSummary = "Guidance stopped",
                        autoSpeak = autoSpeak
                    )
                    return@launch
                }
                val directMatch = automations.firstOrNull { routine ->
                    val trigger = routine.triggerPhrase.trim().lowercase()
                    routine.enabled && trigger.isNotEmpty() && normalized.contains(trigger)
                }

                if (directMatch != null) {
                    lastOpenedExternalTarget = null
                    executeMatchedAutomation(
                        routine = directMatch,
                        family = family,
                        familyItems = familyItems,
                        automations = automations,
                        userName = profile?.displayName ?: currentUserDisplayName,
                        autoSpeak = autoSpeak
                    )
                    return@launch
                }

                val cleanedForFollowUp = text.replace(wakePhrase, "", ignoreCase = true).trim().ifBlank { text }
                val activeMusicPending = _pendingMusicChoice.value
                if (activeMusicPending != null) {
                    val lowerReply = cleanedForFollowUp.lowercase()
                    val isCancelOrOtherIntent = lowerReply in setOf("cancel", "nevermind", "never mind", "stop") ||
                        lowerReply.startsWith("call ") ||
                        lowerReply.contains("whatsapp") ||
                        lowerReply.contains("blind assist") ||
                        lowerReply.contains("video call")
                    _pendingMusicChoice.value = null
                    if (!isCancelOrOtherIntent) {
                        val directParsed = aiService.parseMusicCommand(cleanedForFollowUp)
                        val resolvedProvider = if (directParsed != null && directParsed.provider != MusicProvider.ANY) {
                            directParsed.provider
                        } else {
                            activeMusicPending.provider
                        }
                        executeMusicPlayPlan(
                            provider = resolvedProvider,
                            rawQuery = directParsed?.rawQuery?.ifBlank { cleanedForFollowUp } ?: cleanedForFollowUp,
                            languageHint = directParsed?.languageHint,
                            moodHint = directParsed?.moodHint,
                            autoSpeak = autoSpeak
                        )
                        return@launch
                    }
                }

                val followUpWhatsApp = if (lastOpenedExternalTarget == "whatsapp") {
                    aiService.parseFollowUpWhatsAppCommand(cleanedForFollowUp)
                } else {
                    null
                }

                val intent = followUpWhatsApp ?: aiService.interpretCommand(
                    userCommand = text,
                    wakePhrase = wakePhrase,
                    automations = automations,
                    familyName = family?.name,
                    familyItems = familyItems,
                    groundingOverride = _groundingModeOverride.value,
                    userApiKey = userApiKeyStore.getApiKey()
                )

                when (intent) {
                    is LeviCommandIntent.LocalReply -> {
                        finishWithActionReply(
                            reply = intent.reply,
                            automationName = intent.automationName.orEmpty(),
                            actionSummary = intent.actionSummary.orEmpty(),
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.RunAutomation -> {
                        val routine = automations.firstOrNull { it.id == intent.routineId }
                        if (routine != null) {
                            executeMatchedAutomation(
                                routine = routine,
                                family = family,
                                familyItems = familyItems,
                                automations = automations,
                                userName = profile?.displayName ?: currentUserDisplayName,
                                autoSpeak = autoSpeak
                            )
                        } else {
                            streamConversationalReply(
                                prompt = text,
                                userName = profile?.displayName ?: currentUserDisplayName,
                                family = family,
                                familyItems = familyItems,
                                automations = automations,
                                history = history,
                                autoSpeak = autoSpeak
                            )
                        }
                    }

                    is LeviCommandIntent.CreateAutomation -> {
                        val saveRes = repository.saveAutomation(
                            userId = currentUserId,
                            existingId = null,
                            name = intent.name,
                            triggerPhrase = intent.triggerPhrase,
                            category = intent.category,
                            actionType = intent.actionType,
                            actionPayload = intent.actionPayload,
                            enabled = true
                        )
                        val summary = if (saveRes.isSuccess) {
                            "Saved routine '${intent.name}' (say \"${intent.triggerPhrase}\")"
                        } else {
                            saveRes.exceptionOrNull()?.localizedMessage ?: "Could not save routine."
                        }
                        finishWithActionReply(
                            reply = intent.spokenConfirmation,
                            automationName = intent.name,
                            actionSummary = summary,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.SetAlarm -> {
                        val exec = SystemAutomationExecutor.setAlarm(
                            appContext,
                            intent.hour,
                            intent.minute,
                            intent.label
                        )
                        finishWithActionReply(
                            reply = intent.spokenConfirmation,
                            automationName = "Alarm Automation",
                            actionSummary = exec.summary,
                            autoSpeak = autoSpeak,
                            launchedExternalApp = exec.launchedSystemIntent
                        )
                    }

                    is LeviCommandIntent.SetTimer -> {
                        val exec = SystemAutomationExecutor.setTimer(
                            appContext,
                            intent.seconds,
                            intent.label
                        )
                        finishWithActionReply(
                            reply = intent.spokenConfirmation,
                            automationName = "Timer Automation",
                            actionSummary = exec.summary,
                            autoSpeak = autoSpeak,
                            launchedExternalApp = exec.launchedSystemIntent
                        )
                    }

                    is LeviCommandIntent.DialPhone -> {
                        lastOpenedExternalTarget = null
                        executeDialPhoneIntent(
                            phoneNumber = intent.phoneNumber,
                            contactLabel = intent.contactLabel,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.OpenAppOrUrl -> {
                        executeOpenAppIntent(intent, autoSpeak)
                    }

                    is LeviCommandIntent.ReadMessages -> {
                        handleReadMessages(intent.appFilter, autoSpeak)
                    }

                    is LeviCommandIntent.AddFamilyItem -> {
                        val targetFamily = family
                        val summary = if (targetFamily != null) {
                            val addRes = repository.addFamilyItem(
                                familyId = targetFamily.id,
                                authorId = currentUserId,
                                authorName = profile?.displayName ?: currentUserDisplayName,
                                memberUids = targetFamily.memberUids,
                                title = intent.title,
                                details = intent.details,
                                itemType = intent.itemType,
                                triggerPhrase = null,
                                assignedTo = intent.assignedTo
                            )
                            if (addRes.isSuccess) {
                                "Added ${intent.itemType.label} to ${targetFamily.name}: ${intent.title}"
                            } else {
                                addRes.exceptionOrNull()?.localizedMessage ?: "Failed to add family item."
                            }
                        } else {
                            "Create or join a Family Hub on the Family tab to share '${intent.title}'."
                        }
                        finishWithActionReply(
                            reply = if (targetFamily != null) {
                                intent.spokenConfirmation
                            } else {
                                "You aren't in a family hub yet. Open the Family tab to create or join one first."
                            },
                            automationName = "Family Hub",
                            actionSummary = summary,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.TouchControl -> {
                        val exec = LeviAccessibilityService.executeTouchAction(intent.action, intent.targetText)
                        finishWithActionReply(
                            reply = exec.summary,
                            automationName = "Touch • ${intent.action.label}",
                            actionSummary = exec.summary,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.PhoneCallControl -> {
                        val exec = if (intent.answerCall) {
                            SystemAutomationExecutor.answerIncomingCall(appContext)
                        } else {
                            SystemAutomationExecutor.endActiveCall(appContext)
                        }
                        finishWithActionReply(
                            reply = exec.summary,
                            automationName = if (intent.answerCall) "Answer Call" else "End Call",
                            actionSummary = exec.summary,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.MuteMedia -> {
                        val exec = LeviAccessibilityService.muteActiveReelOrMedia(appContext, intent.unmute)
                        finishWithActionReply(
                            reply = exec.summary,
                            automationName = if (intent.unmute) "Unmute Audio" else "Mute Audio",
                            actionSummary = exec.summary,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.ReadScreen -> {
                        handleReadScreen(intent.userPrompt, autoSpeak)
                    }

                    is LeviCommandIntent.SearchFiles -> {
                        handleSearchFilesCommand(intent, autoSpeak)
                    }

                    is LeviCommandIntent.GenerateMedia -> {
                        handleGenerateMediaCommand(intent, autoSpeak)
                    }

                    is LeviCommandIntent.BlindAssistCommand -> {
                        handleBlindAssistCommand(intent, autoSpeak)
                    }

                    is LeviCommandIntent.PlayMusic -> {
                        handlePlayMusicCommand(intent, autoSpeak)
                    }

                    is LeviCommandIntent.ControlMediaPlayback -> {
                        val exec = SystemAutomationExecutor.controlMusicPlayback(appContext, intent.action)
                        finishWithActionReply(
                            reply = intent.spokenConfirmation,
                            automationName = "Music Control",
                            actionSummary = exec.summary,
                            autoSpeak = autoSpeak
                        )
                    }

                    is LeviCommandIntent.AnalyzeProduct -> {
                        handleAnalyzeProductCommand(intent, autoSpeak)
                    }

                    is LeviCommandIntent.ManageDailyRoutine -> {
                        handleManageDailyRoutineCommand(intent, autoSpeak)
                    }

                    is LeviCommandIntent.GeneralChat -> {
                        streamConversationalReply(
                            prompt = intent.promptToStream,
                            userName = profile?.displayName ?: currentUserDisplayName,
                            family = family,
                            familyItems = familyItems,
                            automations = automations,
                            history = history,
                            autoSpeak = autoSpeak
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Levi AI command timed out", e)
                _processingState.value = AssistantProcessingState.IDLE
                val timeoutMsg = "Levi AI timed out after 60 seconds. Check your internet connection and try again."
                _statusBanner.value = timeoutMsg
                repository.addMessage(
                    userId = currentUserId,
                    role = AssistantRole.LEVI,
                    text = timeoutMsg,
                    voiceInput = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Levi AI command failed", e)
                _processingState.value = AssistantProcessingState.IDLE
                val detail = LeviAiService.formatFriendlyAiError(e)
                _statusBanner.value = detail
                repository.addMessage(
                    userId = currentUserId,
                    role = AssistantRole.LEVI,
                    text = detail,
                    voiceInput = false
                )
            }
        }
    }

    private suspend fun handleReadScreen(userPrompt: String, autoSpeak: Boolean) {
        val snapshot = LeviAccessibilityService.captureVisibleScreenSummary()
        if (snapshot == null) {
            val accessibilityOn = SystemAssistantHelper.isAccessibilityTouchEnabled(appContext)
            val reply = if (!accessibilityOn) {
                "Enable Voice Touch Control in Settings so Levi can read and understand whatever page is open on your screen."
            } else {
                "Open the page or message you want me to read on screen, then ask \"Read this page\" via the background overlay or voice."
            }
            finishWithActionReply(
                reply = reply,
                automationName = "Screen Reader",
                actionSummary = if (accessibilityOn) "No readable text on active window" else "Accessibility disabled",
                autoSpeak = autoSpeak
            )
            return
        }

        val summary = aiService.summarizeScreenContent(
            packageName = snapshot.packageName,
            visibleText = snapshot.visibleText,
            userPrompt = userPrompt,
            userApiKey = userApiKeyStore.getApiKey()
        )
        finishWithActionReply(
            reply = summary,
            automationName = "Screen Reader",
            actionSummary = "Read active screen (${snapshot.packageName.substringAfterLast('.')})",
            autoSpeak = autoSpeak
        )
    }

    private suspend fun handleSearchFilesCommand(
        intent: LeviCommandIntent.SearchFiles,
        autoSpeak: Boolean
    ) {
        _lastFileSearchQuery.value = intent.query
        _isSearchingFiles.value = true
        val results = withContext(Dispatchers.IO) {
            PhoneFileSearchHelper.searchFiles(appContext, intent.query)
        }
        _isSearchingFiles.value = false
        _foundPhoneFiles.value = results

        val hasFolders = PhoneFileSearchHelper.hasLinkedFolders(appContext)
        if (results.isEmpty()) {
            val reply = if (!hasFolders) {
                "I couldn't find \"${intent.query}\" in Levi Studio yet. Open Studio or Setup Permissions and tap Link Phone Folder (Downloads/Documents) so I can search your phone files."
            } else {
                "I didn't find any files matching \"${intent.query}\" in your linked phone folders or Studio media."
            }
            finishWithActionReply(
                reply = reply,
                automationName = "File Finder",
                actionSummary = "0 files matched \"${intent.query}\"",
                autoSpeak = autoSpeak
            )
            return
        }

        val topFile = results.first()
        if (!intent.sendRecipient.isNullOrBlank()) {
            val exec = SystemAutomationExecutor.sendFileToWhatsApp(
                context = appContext,
                fileUri = topFile.uri,
                mimeType = topFile.mimeType,
                fileName = topFile.displayName,
                recipientQuery = intent.sendRecipient,
                message = intent.sendMessage
            )
            handleContactAwareExecResult(
                exec = exec,
                isWhatsApp = true,
                query = intent.sendRecipient,
                prefillMessage = intent.sendMessage,
                fileToSend = topFile,
                automationName = "WhatsApp File Share",
                replyOverride = null,
                autoSpeak = autoSpeak
            ) {
                val retryExec = SystemAutomationExecutor.sendFileToWhatsApp(
                    context = appContext,
                    fileUri = topFile.uri,
                    mimeType = topFile.mimeType,
                    fileName = topFile.displayName,
                    recipientQuery = intent.sendRecipient,
                    message = intent.sendMessage
                )
                finishWithActionReply(
                    reply = retryExec.summary,
                    automationName = "WhatsApp File Share",
                    actionSummary = retryExec.summary,
                    autoSpeak = autoSpeak,
                    launchedExternalApp = retryExec.launchedSystemIntent
                )
            }
            return
        }

        val namesPreview = results.take(4).joinToString(", ") { it.displayName }
        finishWithActionReply(
            reply = "Found ${results.size} file${if (results.size == 1) "" else "s"}: $namesPreview. Tap any file card below to open or send it on WhatsApp.",
            automationName = "File Finder",
            actionSummary = "${results.size} file(s) shown on screen",
            autoSpeak = autoSpeak
        )
    }

    private suspend fun handleGenerateMediaCommand(
        intent: LeviCommandIntent.GenerateMedia,
        autoSpeak: Boolean
    ) {
        _navigateToStudio.value = true
        _studioState.value = StudioMediaUiState.Generating(
            isVideo = intent.isVideo,
            progressMessage = if (intent.isVideo) "Starting Gemini 4 Hydrogen storyboard…" else "Generating image with Gemini 4 Hydrogen Studio…"
        )
        val media = if (intent.isVideo) {
            studioService.generateVideo(
                context = appContext,
                prompt = intent.prompt,
                aspectRatio = StudioAspectRatio.PORTRAIT,
                userApiKey = userApiKeyStore.getApiKey(),
                onProgress = { stage ->
                    _studioState.value = StudioMediaUiState.Generating(isVideo = true, progressMessage = stage)
                }
            )
        } else {
            studioService.generateImage(
                context = appContext,
                prompt = intent.prompt,
                aspectRatio = StudioAspectRatio.SQUARE,
                userApiKey = userApiKeyStore.getApiKey()
            )
        }
        _studioHistory.value = listOf(media) + _studioHistory.value
        _studioState.value = StudioMediaUiState.Ready(media)
        _foundPhoneFiles.value = listOf(
            FoundPhoneFile(
                uri = media.contentUri,
                displayName = media.file.name,
                mimeType = media.mimeType,
                sizeBytes = media.file.length(),
                sourceLabel = "Levi Studio"
            )
        )
        finishWithActionReply(
            reply = "${intent.spokenConfirmation} Saved ${media.file.name} in Levi Studio — you can preview it or send it on WhatsApp.",
            automationName = if (intent.isVideo) "AI Video Studio" else "AI Image Studio",
            actionSummary = media.file.name,
            autoSpeak = autoSpeak
        )
    }

    private suspend fun handlePlayMusicCommand(
        intent: LeviCommandIntent.PlayMusic,
        autoSpeak: Boolean
    ) {
        if (intent.needsClarification) {
            val appLabel = if (intent.provider == MusicProvider.ANY) "Spotify or Amazon Music" else intent.provider.label
            val promptMsg = "Which song would you like to play on $appLabel, or what mood are you in?"
            _pendingMusicChoice.value = PendingMusicChoice(
                provider = intent.provider,
                promptText = promptMsg
            )
            finishWithActionReply(
                reply = intent.spokenConfirmation,
                automationName = intent.provider.label,
                actionSummary = "Waiting for song or mood selection",
                autoSpeak = autoSpeak
            )
            return
        }

        executeMusicPlayPlan(
            provider = intent.provider,
            rawQuery = intent.rawQuery,
            languageHint = intent.languageHint,
            moodHint = intent.moodHint,
            autoSpeak = autoSpeak
        )
    }

    private suspend fun executeMusicPlayPlan(
        provider: MusicProvider,
        rawQuery: String,
        languageHint: String?,
        moodHint: String?,
        autoSpeak: Boolean
    ) {
        val plan = aiService.resolveMusicPlayPlan(
            userInstruction = rawQuery,
            provider = provider,
            languageHint = languageHint,
            moodHint = moodHint,
            userApiKey = userApiKeyStore.getApiKey()
        )
        val exec = SystemAutomationExecutor.playMusic(
            context = appContext,
            provider = provider,
            searchQuery = plan.searchQuery,
            songTitle = plan.songTitle,
            artist = plan.artist
        )
        val isTamil = plan.language.equals("Tamil", ignoreCase = true)
        finishWithActionReply(
            reply = plan.spokenConfirmation,
            automationName = "${provider.label} • ${plan.language} ${plan.mood}",
            actionSummary = exec.summary,
            autoSpeak = autoSpeak,
            useTamilSpeech = isTamil,
            launchedExternalApp = exec.launchedSystemIntent
        )
    }

    private suspend fun handleBlindAssistCommand(
        intent: LeviCommandIntent.BlindAssistCommand,
        autoSpeak: Boolean
    ) {
        if (!intent.start) {
            stopBlindAssist()
            finishWithActionReply(
                reply = "Stopped live camera assistant.",
                automationName = "Live Camera Assistant",
                actionSummary = "Video guidance stopped",
                autoSpeak = autoSpeak
            )
            return
        }

        if (!_isBlindAssistEnabled.value) {
            setBlindAssistEnabled(true)
        }

        if (!SystemAssistantHelper.hasCameraPermission(appContext) ||
            !SystemAssistantHelper.hasMicPermission(appContext)
        ) {
            finishWithActionReply(
                reply = "Please grant Camera and Microphone permissions in Setup or Studio so Levi can start the live camera vision assistant.",
                automationName = "Live Camera Assistant",
                actionSummary = "Camera/Mic permission needed",
                autoSpeak = autoSpeak
            )
            return
        }

        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        val started = LeviBlindAssistService.start(
            context = appContext,
            destination = intent.destination,
            useFrontCamera = intent.useFrontCamera,
            dualCamera = intent.dualCamera || _isBlindDualCamera.value,
            openVideoCallUi = intent.preferVideoCallUi,
            preferEnglish = intent.preferEnglish,
            initialQuestion = intent.initialQuestion
        )
        val destLabel = intent.destination.takeIf { it.isNotBlank() }?.let { " toward $it" }.orEmpty()
        finishWithActionReply(
            reply = if (started) {
                "Started live camera assistant$destLabel. Say \"Stop\" anytime to end."
            } else {
                "Could not start live camera assistant on this device."
            },
            automationName = "Live Camera Assistant",
            actionSummary = if (started) "Gemini 4 Vision Call active" else "Start failed",
            autoSpeak = false
        )
    }

    private suspend fun handleAnalyzeProductCommand(
        intent: LeviCommandIntent.AnalyzeProduct,
        autoSpeak: Boolean
    ) {
        val useTamil = intent.inTamil || _dailyScheduleConfig.value.tamilEnabled
        if (LeviBlindAssistService.isActive.value) {
            LeviBlindAssistService.stop(appContext)
        }

        val hasCam = SystemAssistantHelper.hasCameraPermission(appContext)
        if (!hasCam && intent.queryHint.isBlank()) {
            _navigateToStudio.value = true
            finishWithActionReply(
                reply = "Grant Camera permission or pick/take a photo in Studio so I can scan the tablet or product and research its purpose.",
                automationName = "Product & Tablet AI",
                actionSummary = "Camera permission needed",
                autoSpeak = autoSpeak
            )
            return
        }

        _productAnalysisState.value = ProductAnalysisUiState.Working(
            if (intent.useLiveCamera && hasCam) "Capturing live camera footage…" else "Researching online…"
        )
        val capturedBmp = if (intent.useLiveCamera && hasCam) {
            ProductCameraCaptureHelper.captureLiveCameraFrame(appContext).getOrNull()
        } else {
            null
        }

        if (capturedBmp == null && intent.queryHint.isBlank()) {
            _navigateToStudio.value = true
            _productAnalysisState.value = ProductAnalysisUiState.Error(
                "Could not capture live camera frame. Tap Take Photo or Live Camera Scan in Studio."
            )
            finishWithActionReply(
                reply = "I opened Levi Studio so you can snap a clear picture of the tablet or product for background research.",
                automationName = "Product & Tablet AI",
                actionSummary = "Opened Studio scanner",
                autoSpeak = autoSpeak
            )
            return
        }

        _productAnalysisState.value = ProductAnalysisUiState.Working("Researching product purpose in background…")
        val (summary, bundle) = aiService.researchProductOrTablet(
            bitmap = capturedBmp,
            queryHint = intent.queryHint,
            inTamil = useTamil,
            userApiKey = userApiKeyStore.getApiKey()
        )
        val finalSummary = summary.ifBlank {
            "I couldn't identify that tablet clearly. Hold the label closer or type the tablet name in Studio."
        }
        _productAnalysisState.value = ProductAnalysisUiState.Ready(
            summary = finalSummary,
            grounding = bundle,
            previewBitmap = capturedBmp,
            inTamil = useTamil
        )
        if (bundle.hasSources) {
            _messageGroundings.value = _messageGroundings.value + (finalSummary to bundle)
        }
        finishWithActionReply(
            reply = finalSummary,
            automationName = if (useTamil) "Product AI (தமிழ்)" else "Product & Tablet AI",
            actionSummary = bundle.toConciseSummary() ?: "Researched from camera",
            autoSpeak = autoSpeak,
            useTamilSpeech = useTamil
        )
    }

    private suspend fun handleManageDailyRoutineCommand(
        intent: LeviCommandIntent.ManageDailyRoutine,
        autoSpeak: Boolean
    ) {
        val current = _dailyScheduleConfig.value
        val isTamilAfter = when (intent.action) {
            DailyRoutineVoiceAction.SET_TAMIL -> intent.tamilToggle ?: !current.tamilEnabled
            else -> current.tamilEnabled
        }

        val reply: String = when (intent.action) {
            DailyRoutineVoiceAction.ENABLE -> {
                setDailyScheduleEnabled(true)
                val cfg = _dailyScheduleConfig.value
                val bf = DailyScheduleMath.formatMinutesOfDay(cfg.breakfastMinutes, cfg.tamilEnabled)
                val lu = DailyScheduleMath.formatMinutesOfDay(cfg.lunchMinutes, cfg.tamilEnabled)
                val di = DailyScheduleMath.formatMinutesOfDay(cfg.dinnerMinutes, cfg.tamilEnabled)
                if (cfg.tamilEnabled) {
                    "உங்க தினசரி சாப்பாடு மற்றும் மாத்திரை நினைவூட்டல் ஆன் பண்ணியாச்சு. காலை $bf, மதியம் $lu, இரவு $di நேரத்துக்கு அலர்ட் வரும்."
                } else {
                    "Daily meal & tablet schedule is now enabled for your account. Meals are set for Breakfast at $bf, Lunch at $lu, and Dinner at $di using your phone's real time."
                }
            }

            DailyRoutineVoiceAction.DISABLE -> {
                setDailyScheduleEnabled(false)
                if (current.tamilEnabled) {
                    "உங்க தினசரி சாப்பாடு மற்றும் மாத்திரை நினைவூட்டல் நிறுத்தப்பட்டிருக்கு."
                } else {
                    "Daily meal & tablet schedule has been turned off."
                }
            }

            DailyRoutineVoiceAction.SET_TAMIL -> {
                val enableTamil = intent.tamilToggle ?: true
                setDailyScheduleTamil(enableTamil)
                if (enableTamil) {
                    "சரி சார், இனிமே தினசரி சாப்பாடு, மாத்திரை நினைவூட்டல் மற்றும் ப்ராடக்ட் தகவல்கள் தமிழ்ல பேசப்படும்."
                } else {
                    "Switched daily reminders and product analysis back to English."
                }
            }

            DailyRoutineVoiceAction.SET_MEAL_TIME -> {
                val mealTitle = intent.itemTitle ?: "Breakfast"
                val h = intent.fixedHour ?: 8
                val m = intent.fixedMinute ?: 0
                updateMealAnchorTime(mealTitle, h, m)
                val updated = _dailyScheduleConfig.value
                val formatted = DailyScheduleMath.formatMinutesOfDay(h * 60 + m, updated.tamilEnabled)
                if (updated.tamilEnabled) {
                    "$mealTitle நேரம் $formatted-க்கு அப்டேட் ஆயிடுச்சு. அதுக்கு ஏத்த மாத்திரை நேரமும் தானா மாறிடுச்சு."
                } else {
                    "Updated your daily $mealTitle time to $formatted and recalculated all dependent tablet reminders in real time."
                }
            }

            DailyRoutineVoiceAction.ADD_OR_UPDATE -> {
                val title = intent.itemTitle ?: "Daily Tablet"
                val anchor = intent.anchor ?: MealAnchor.AFTER_BREAKFAST
                val offset = intent.offsetMinutes ?: 20
                val kind = intent.kind ?: DailyScheduleKind.TABLET
                addOrUpdateDailyScheduleItem(
                    title = title,
                    kind = kind,
                    anchor = anchor,
                    offsetMinutes = offset,
                    fixedHour = intent.fixedHour ?: 8,
                    fixedMinute = intent.fixedMinute ?: 30
                )
                val updated = _dailyScheduleConfig.value
                val latest = updated.items.lastOrNull()
                val triggerMin = if (latest != null) DailyScheduleMath.resolveTriggerMinutes(latest, updated) else 8 * 60
                val timeStr = DailyScheduleMath.formatMinutesOfDay(triggerMin, updated.tamilEnabled)
                if (updated.tamilEnabled) {
                    "சரி சார், ${anchor.tamilPhrase} $title மாத்திரை தினமும் $timeStr-க்கு நினைவூட்ட செட் பண்ணியாச்சு."
                } else {
                    "Added $title (${anchor.label}) to your daily schedule — I'll remind you at $timeStr using your phone's real time."
                }
            }

            DailyRoutineVoiceAction.LIST_TODAY -> {
                if (!current.isEnabled) {
                    if (current.tamilEnabled) {
                        "தினசரி அட்டவணை இப்போ ஆஃப்ல இருக்கு. Routines பக்கத்துல ஆன் பண்ணலாம்."
                    } else {
                        "Your opt-in Daily Meal & Tablet Schedule is currently off. Say \"enable daily schedule\" or turn it on in Routines."
                    }
                } else {
                    val summary = current.items.filter { it.enabled }.joinToString(", ") { item ->
                        val t = DailyScheduleMath.formatMinutesOfDay(
                            DailyScheduleMath.resolveTriggerMinutes(item, current),
                            current.tamilEnabled
                        )
                        "${item.title} at $t"
                    }.ifBlank { "No active items" }
                    "Today's active daily schedule: $summary."
                }
            }
        }

        finishWithActionReply(
            reply = reply,
            automationName = if (isTamilAfter) "Daily Routine (தமிழ்)" else "Daily Meal & Tablet Schedule",
            actionSummary = reply.take(80),
            autoSpeak = autoSpeak,
            useTamilSpeech = isTamilAfter
        )
    }

    private suspend fun handleReadMessages(appFilter: String?, autoSpeak: Boolean) {
        refreshNotificationAccess()
        val screenSnapshot = LeviAccessibilityService.captureVisibleScreenSummary()
        if (!_hasNotificationAccess.value && screenSnapshot == null) {
            finishWithActionReply(
                reply = "To read WhatsApp, Instagram, Facebook, or SMS notifications aloud, please grant opt-in Notification Access in Settings first. Levi never collects or accesses messages without your permission.",
                automationName = "Message Reader",
                actionSummary = "Notification Access not granted yet",
                autoSpeak = autoSpeak
            )
            return
        }

        val all = recentAppMessages.value
        val filtered = if (appFilter.isNullOrBlank()) {
            all
        } else {
            all.filter { it.appName.contains(appFilter, ignoreCase = true) }
        }

        if (filtered.isEmpty()) {
            if (screenSnapshot != null) {
                handleReadScreen(
                    userPrompt = appFilter?.let { "Read the $it messages or content visible on this screen." }
                        ?: "Read the messages or content visible on this screen.",
                    autoSpeak = autoSpeak
                )
                return
            }
            finishWithActionReply(
                reply = if (appFilter.isNullOrBlank()) {
                    "You have no new buffered messages right now."
                } else {
                    "You have no recent $appFilter notifications right now."
                },
                automationName = "Message Reader",
                actionSummary = "0 unread buffered notifications",
                autoSpeak = autoSpeak
            )
            return
        }

        val summaryText = filtered.take(5).joinToString(" ") { msg ->
            "On ${msg.appName}, ${msg.sender} wrote: ${msg.body}."
        }
        finishWithActionReply(
            reply = "Here are your latest permitted messages: $summaryText",
            automationName = "Message Reader",
            actionSummary = "Read ${filtered.take(5).size} message(s)",
            autoSpeak = autoSpeak
        )
    }

    fun runAutomationManually(routine: AutomationRoutine) {
        viewModelScope.launch {
            _processingState.value = AssistantProcessingState.THINKING
            val profile = (userProfileState.value as? UiState.Success)?.data
            val family = activeFamily.value
            val familyItems = (familyItemsState.value as? UiState.Success)?.data ?: emptyList()
            val automations = (automationsState.value as? UiState.Success)?.data ?: emptyList()

            repository.addMessage(
                userId = currentUserId,
                role = AssistantRole.USER,
                text = "Run automation: ${routine.name}",
                voiceInput = false
            )

            try {
                executeMatchedAutomation(
                    routine = routine,
                    family = family,
                    familyItems = familyItems,
                    automations = automations,
                    userName = profile?.displayName ?: currentUserDisplayName,
                    autoSpeak = profile?.autoSpeak ?: true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _processingState.value = AssistantProcessingState.IDLE
                _statusBanner.value = e.localizedMessage ?: "Automation failed."
            }
        }
    }

    private suspend fun executeMatchedAutomation(
        routine: AutomationRoutine,
        family: FamilyGroup?,
        familyItems: List<FamilyItem>,
        automations: List<AutomationRoutine>,
        userName: String,
        autoSpeak: Boolean
    ) {
        repository.recordAutomationRun(currentUserId, routine.id)
        val actionType = AutomationActionType.fromRaw(routine.actionType)

        when (actionType) {
            AutomationActionType.SET_ALARM -> {
                val parts = routine.actionPayload.split("|")
                val timeParts = parts.firstOrNull()?.trim()?.split(":")
                val hour = timeParts?.getOrNull(0)?.toIntOrNull() ?: 7
                val minute = timeParts?.getOrNull(1)?.toIntOrNull() ?: 0
                val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { routine.name }
                val exec = SystemAutomationExecutor.setAlarm(appContext, hour, minute, label)
                finishWithActionReply(
                    reply = "Running ${routine.name}. ${exec.summary}.",
                    automationName = routine.name,
                    actionSummary = exec.summary,
                    autoSpeak = autoSpeak,
                    launchedExternalApp = exec.launchedSystemIntent
                )
            }

            AutomationActionType.TIMER_REMINDER -> {
                val parts = routine.actionPayload.split("|")
                val seconds = parts.firstOrNull()?.trim()?.toIntOrNull() ?: 300
                val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { routine.name }
                val exec = SystemAutomationExecutor.setTimer(appContext, seconds, label)
                finishWithActionReply(
                    reply = "Started ${routine.name}. ${exec.summary}.",
                    automationName = routine.name,
                    actionSummary = exec.summary,
                    autoSpeak = autoSpeak,
                    launchedExternalApp = exec.launchedSystemIntent
                )
            }

            AutomationActionType.PHONE_CALL -> {
                val parts = routine.actionPayload.split("|")
                val number = parts.firstOrNull()?.trim().orEmpty()
                val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { routine.name }
                val exec = SystemAutomationExecutor.dialPhone(appContext, number, label)
                finishWithActionReply(
                    reply = "Opening dialer for $label.",
                    automationName = routine.name,
                    actionSummary = exec.summary,
                    autoSpeak = autoSpeak,
                    launchedExternalApp = exec.launchedSystemIntent
                )
            }

            AutomationActionType.OPEN_APP_URL -> {
                val target = routine.actionPayload.trim().ifBlank { "https://www.google.com" }
                val exec = SystemAutomationExecutor.openAppOrUrl(appContext, target)
                finishWithActionReply(
                    reply = "Launching ${routine.name}.",
                    automationName = routine.name,
                    actionSummary = exec.summary,
                    autoSpeak = autoSpeak,
                    launchedExternalApp = exec.launchedSystemIntent
                )
            }

            AutomationActionType.READ_MESSAGES -> {
                val filter = routine.actionPayload.trim().ifBlank { null }
                handleReadMessages(filter, autoSpeak)
            }

            AutomationActionType.FAMILY_BROADCAST -> {
                val msg = routine.actionPayload.trim().ifBlank { routine.name }
                val summary = if (family != null) {
                    val res = repository.addFamilyItem(
                        familyId = family.id,
                        authorId = currentUserId,
                        authorName = userName,
                        memberUids = family.memberUids,
                        title = routine.name,
                        details = msg,
                        itemType = FamilyItemType.BROADCAST,
                        triggerPhrase = routine.triggerPhrase,
                        assignedTo = "Everyone"
                    )
                    if (res.isSuccess) "Broadcast sent to ${family.name}: $msg"
                    else res.exceptionOrNull()?.localizedMessage ?: "Broadcast failed."
                } else {
                    "No active Family Hub yet — open the Family tab to create one."
                }
                finishWithActionReply(
                    reply = if (family != null) "Sent family broadcast: $msg" else summary,
                    automationName = routine.name,
                    actionSummary = summary,
                    autoSpeak = autoSpeak
                )
            }

            AutomationActionType.AI_BRIEFING,
            AutomationActionType.MULTI_STEP -> {
                _processingState.value = AssistantProcessingState.STREAMING
                val accumulated = StringBuilder()
                val briefingPrompt = """
                    Execute the custom automation named "${routine.name}".
                    Instructions: ${routine.actionPayload.ifBlank { "Provide a concise helpful briefing." }}
                """.trimIndent()
                aiService.streamAssistantReply(
                    prompt = briefingPrompt,
                    userName = userName,
                    familyName = family?.name,
                    familyItems = familyItems,
                    automations = automations,
                    recentMessages = recentAppMessages.value,
                    recentHistory = emptyList(),
                    userApiKey = userApiKeyStore.getApiKey()
                ).collect { partial ->
                    accumulated.append(partial.removePrefix(accumulated.toString()))
                    _streamingReply.value = partial
                }
                val finalReply = _streamingReply.value.ifBlank { "Completed ${routine.name}." }
                finishWithActionReply(
                    reply = finalReply,
                    automationName = routine.name,
                    actionSummary = "Executed ${actionType.label}",
                    autoSpeak = autoSpeak
                )
            }
        }
    }

    private suspend fun streamConversationalReply(
        prompt: String,
        userName: String,
        family: FamilyGroup?,
        familyItems: List<FamilyItem>,
        automations: List<AutomationRoutine>,
        history: List<Pair<String, String>>,
        autoSpeak: Boolean
    ) {
        _processingState.value = AssistantProcessingState.STREAMING
        _streamingReply.value = ""
        var latestGrounding = GroundingBundle()
        aiService.streamGroundedAssistantReply(
            prompt = prompt,
            userName = userName,
            familyName = family?.name,
            familyItems = familyItems,
            automations = automations,
            recentMessages = recentAppMessages.value,
            recentHistory = history,
            groundingOverride = _groundingModeOverride.value,
            userApiKey = userApiKeyStore.getApiKey()
        ).collect { chunk: GroundedStreamChunk ->
            _streamingReply.value = chunk.accumulatedText
            latestGrounding = chunk.grounding
        }

        val finalReply = _streamingReply.value.trim()
        _streamingReply.value = ""
        _processingState.value = AssistantProcessingState.IDLE

        if (finalReply.isNotEmpty()) {
            if (latestGrounding.hasSources) {
                _messageGroundings.value = _messageGroundings.value + (finalReply to latestGrounding)
            }
            repository.addMessage(
                userId = currentUserId,
                role = AssistantRole.LEVI,
                text = finalReply,
                voiceInput = false,
                automationName = when (latestGrounding.mode) {
                    GroundingMode.GOOGLE_SEARCH -> if (latestGrounding.hasSources) "Google Search" else null
                    GroundingMode.GOOGLE_MAPS -> if (latestGrounding.hasSources) "Google Maps" else null
                    GroundingMode.NONE -> null
                },
                actionSummary = latestGrounding.toConciseSummary()
            )
            val spoke = if (autoSpeak) voiceEngine.speak(finalReply) else false
            if (!spoke) {
                maybeResumeContinuousListening()
            }
        } else {
            _statusBanner.value = "Levi AI returned an empty response."
            maybeResumeContinuousListening()
        }
    }

    private suspend fun executeDialPhoneIntent(
        phoneNumber: String,
        contactLabel: String,
        autoSpeak: Boolean
    ) {
        val exec = SystemAutomationExecutor.dialPhone(appContext, phoneNumber, contactLabel)
        handleContactAwareExecResult(
            exec = exec,
            isWhatsApp = false,
            query = contactLabel,
            prefillMessage = null,
            automationName = "Phone Dialer",
            replyOverride = null,
            autoSpeak = autoSpeak
        ) {
            executeDialPhoneIntent(phoneNumber, contactLabel, autoSpeak)
        }
    }

    private suspend fun executeOpenAppIntent(
        intent: LeviCommandIntent.OpenAppOrUrl,
        autoSpeak: Boolean
    ) {
        val exec = SystemAutomationExecutor.openAppOrUrl(
            context = appContext,
            target = intent.target,
            prefillMessage = intent.prefillMessage,
            recipientQuery = intent.recipientQuery
        )
        val isWhatsApp = intent.target.contains("whatsapp", ignoreCase = true)
        if (isWhatsApp && exec.launchedSystemIntent) {
            lastOpenedExternalTarget = "whatsapp"
        } else if (!isWhatsApp) {
            lastOpenedExternalTarget = null
        }

        val replyOverride = if (isWhatsApp && exec.launchedSystemIntent && intent.recipientQuery.isNullOrBlank() && intent.prefillMessage.isNullOrBlank()) {
            "Opened WhatsApp. While WhatsApp is open, Android pauses Levi's mic and resumes when you return — or say \"Send WhatsApp to [Name] saying [message]\" here to jump straight into their chat."
        } else {
            null
        }

        handleContactAwareExecResult(
            exec = exec,
            isWhatsApp = isWhatsApp,
            query = intent.recipientQuery ?: intent.label,
            prefillMessage = intent.prefillMessage,
            automationName = if (isWhatsApp && (!intent.recipientQuery.isNullOrBlank() || !intent.prefillMessage.isNullOrBlank())) "WhatsApp Chat" else "App Automation",
            replyOverride = replyOverride ?: if (isWhatsApp || exec.requiresContactsPermission || exec.ambiguousContacts.isNotEmpty() || !exec.launchedSystemIntent) null else intent.spokenConfirmation,
            autoSpeak = autoSpeak
        ) {
            executeOpenAppIntent(intent, autoSpeak)
        }
    }

    private suspend fun handleContactAwareExecResult(
        exec: AutomationExecResult,
        isWhatsApp: Boolean,
        query: String,
        prefillMessage: String?,
        fileToSend: FoundPhoneFile? = null,
        automationName: String,
        replyOverride: String?,
        autoSpeak: Boolean,
        retryBlock: suspend () -> Unit
    ) {
        if (exec.requiresContactsPermission) {
            pendingPermissionRetryAction = retryBlock
            _requestContactsCallPermission.value = true
        }
        if (exec.ambiguousContacts.isNotEmpty()) {
            _pendingContactChoice.value = PendingContactChoice(
                isWhatsApp = isWhatsApp,
                query = query,
                prefillMessage = prefillMessage,
                matches = exec.ambiguousContacts,
                fileToSend = fileToSend
            )
        }
        finishWithActionReply(
            reply = replyOverride ?: exec.summary,
            automationName = automationName,
            actionSummary = exec.summary,
            autoSpeak = autoSpeak,
            launchedExternalApp = exec.launchedSystemIntent
        )
    }

    private suspend fun finishWithActionReply(
        reply: String,
        automationName: String,
        actionSummary: String,
        autoSpeak: Boolean,
        launchedExternalApp: Boolean = false,
        useTamilSpeech: Boolean = false
    ) {
        _streamingReply.value = ""
        _processingState.value = AssistantProcessingState.IDLE
        _lastAutomationBanner.value = "$automationName • $actionSummary"
        SystemAutomationExecutor.vibratePulse(appContext)
        if (launchedExternalApp) {
            pausedExternalAppTimestamp = System.currentTimeMillis()
        }
        repository.addMessage(
            userId = currentUserId,
            role = AssistantRole.LEVI,
            text = reply,
            voiceInput = false,
            automationName = automationName,
            actionSummary = actionSummary
        )
        val spoke = if (autoSpeak) voiceEngine.speak(reply, useTamil = useTamilSpeech) else false
        if (!spoke && !launchedExternalApp) {
            maybeResumeContinuousListening()
        }
    }

    private suspend fun maybeResumeContinuousListening() {
        val profile = (userProfileState.value as? UiState.Success)?.data
        if (profile?.continuousVoice == true &&
            _processingState.value == AssistantProcessingState.IDLE &&
            !_enrollmentUi.value.isOpen &&
            !LeviBlindAssistService.isActive.value &&
            !_isTranscribingAudio.value
        ) {
            delay(450L)
            if (_processingState.value == AssistantProcessingState.IDLE &&
                !voiceEngine.isListening.value &&
                !LeviBlindAssistService.isActive.value
            ) {
                voiceEngine.startListening()
            }
        }
    }

    // --- AUTOMATION CRUD ---

    fun saveAutomation(
        existingId: String?,
        name: String,
        triggerPhrase: String,
        category: AutomationCategory,
        actionType: AutomationActionType,
        actionPayload: String,
        enabled: Boolean,
        onComplete: () -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.saveAutomation(
                userId = currentUserId,
                existingId = existingId,
                name = name,
                triggerPhrase = triggerPhrase,
                category = category,
                actionType = actionType,
                actionPayload = actionPayload,
                enabled = enabled
            )
            res.onSuccess {
                _statusBanner.value = if (existingId == null) "Routine '$name' created." else "Routine '$name' updated."
                onComplete()
            }.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Failed to save automation."
            }
        }
    }

    fun toggleAutomation(routine: AutomationRoutine, enabled: Boolean) {
        viewModelScope.launch {
            repository.toggleAutomationEnabled(currentUserId, routine, enabled)
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Failed to update routine." }
        }
    }

    fun deleteAutomation(automationId: String) {
        viewModelScope.launch {
            repository.deleteAutomation(currentUserId, automationId)
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Failed to delete routine." }
        }
    }

    // --- FAMILY HUB ACTIONS ---

    fun createFamily(name: String, onDone: () -> Unit) {
        viewModelScope.launch {
            val profileName = (userProfileState.value as? UiState.Success)?.data?.displayName
                ?: currentUserDisplayName
            val res = repository.createFamily(currentUserId, name, profileName)
            res.onSuccess { fam ->
                _statusBanner.value = "Created '${fam.name}' (Invite Code: ${fam.inviteCode})"
                onDone()
            }.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Could not create family."
            }
        }
    }

    fun joinFamily(inviteCode: String, onDone: () -> Unit) {
        viewModelScope.launch {
            val res = repository.joinFamilyByCode(currentUserId, inviteCode)
            res.onSuccess { fam ->
                _statusBanner.value = "Joined '${fam.name}'!"
                onDone()
            }.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Could not join family."
            }
        }
    }

    fun selectActiveFamily(familyId: String) {
        viewModelScope.launch {
            repository.setActiveFamilyId(currentUserId, familyId)
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Failed to switch family." }
        }
    }

    fun addFamilyItem(
        title: String,
        details: String,
        itemType: FamilyItemType,
        assignedTo: String,
        triggerPhrase: String?,
        onDone: () -> Unit
    ) {
        val fam = activeFamily.value ?: return
        val profileName = (userProfileState.value as? UiState.Success)?.data?.displayName
            ?: currentUserDisplayName
        viewModelScope.launch {
            val res = repository.addFamilyItem(
                familyId = fam.id,
                authorId = currentUserId,
                authorName = profileName,
                memberUids = fam.memberUids,
                title = title,
                details = details,
                itemType = itemType,
                triggerPhrase = triggerPhrase,
                assignedTo = assignedTo
            )
            res.onSuccess { onDone() }
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Failed to add family item." }
        }
    }

    fun toggleFamilyItem(item: FamilyItem) {
        val fam = activeFamily.value ?: return
        viewModelScope.launch {
            repository.toggleFamilyItemCompleted(fam.id, item.id, !item.completed)
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Failed to update item." }
        }
    }

    fun deleteFamilyItem(itemId: String) {
        val fam = activeFamily.value ?: return
        viewModelScope.launch {
            repository.deleteFamilyItem(fam.id, itemId)
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Failed to delete item." }
        }
    }

    // --- SETTINGS & CONVERSATION ---

    fun updateSettings(
        displayName: String,
        wakePhrase: String,
        autoSpeak: Boolean,
        continuousVoice: Boolean
    ) {
        viewModelScope.launch {
            repository.updateVoicePreferences(
                userId = currentUserId,
                displayName = displayName,
                wakePhrase = wakePhrase,
                autoSpeak = autoSpeak,
                continuousVoice = continuousVoice
            ).onSuccess {
                SystemAssistantHelper.saveRuntimeContext(appContext, currentUserId, wakePhrase)
                _statusBanner.value = "Levi AI preferences saved."
            }.onFailure { e ->
                _statusBanner.value = e.localizedMessage ?: "Failed to save preferences."
            }
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch {
            repository.clearConversations(currentUserId)
                .onSuccess { _statusBanner.value = "Conversation cleared." }
                .onFailure { e -> _statusBanner.value = e.localizedMessage ?: "Could not clear chat." }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceEngine.release()
    }
}
