package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AutomationCategory(val label: String) {
    MORNING("Morning"),
    HOME("Home"),
    FAMILY("Family"),
    FOCUS("Focus"),
    ALARM("Alarm"),
    CUSTOM("Custom");

    companion object {
        fun fromRaw(raw: String?): AutomationCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CUSTOM
    }
}

enum class AutomationActionType(val label: String) {
    AI_BRIEFING("AI Briefing"),
    SET_ALARM("Set Alarm"),
    FAMILY_BROADCAST("Family Broadcast"),
    OPEN_APP_URL("Open App / Link"),
    TIMER_REMINDER("Timer / Reminder"),
    PHONE_CALL("Phone Call"),
    READ_MESSAGES("Read Messages"),
    MULTI_STEP("Multi-Step Routine");

    companion object {
        fun fromRaw(raw: String?): AutomationActionType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AI_BRIEFING
    }
}

enum class AssistantRole {
    USER,
    LEVI,
    SYSTEM;

    companion object {
        fun fromRaw(raw: String?): AssistantRole =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LEVI
    }
}

enum class FamilyItemType(val label: String) {
    TASK("Task"),
    REMINDER("Reminder"),
    BROADCAST("Broadcast"),
    AUTOMATION("Voice Routine");

    companion object {
        fun fromRaw(raw: String?): FamilyItemType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TASK
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val activeFamilyId: String? = null,
    val wakePhrase: String = "Hey Levi",
    val autoSpeak: Boolean = true,
    val continuousVoice: Boolean = false,
    val installedVersionCode: Long = 0L,
    val installedVersionName: String = "",
    val deviceLabel: String = "",
    val lastConnectedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AutomationRoutine(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val triggerPhrase: String = "",
    val category: String = AutomationCategory.CUSTOM.name,
    val actionType: String = AutomationActionType.AI_BRIEFING.name,
    val actionPayload: String = "",
    val enabled: Boolean = true,
    val runCount: Long = 0L,
    val lastRunAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AssistantMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = AssistantRole.LEVI.name,
    val text: String = "",
    val voiceInput: Boolean = false,
    val automationName: String? = null,
    val actionSummary: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FamilyGroup(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val name: String = "",
    val inviteCode: String = "",
    val memberUids: List<String> = emptyList(),
    val lastJoinCode: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FamilyItem(
    @DocumentId val id: String = "",
    val familyId: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val details: String = "",
    val itemType: String = FamilyItemType.TASK.name,
    val triggerPhrase: String? = null,
    val assignedTo: String = "Everyone",
    val completed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AppReleaseConfig(
    @DocumentId val id: String = "",
    val maintainerUid: String = "",
    val latestVersionCode: Long = 1L,
    val minSupportedVersionCode: Long = 1L,
    val latestVersionName: String = "1.0",
    val releaseNotes: String = "",
    val updateUrl: String = "",
    val serverOnline: Boolean = true,
    val serverBanner: String = "",
    val forceUpdate: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class AppUpdateStatus(
    val isChecking: Boolean = false,
    val serverConnected: Boolean = false,
    val installedVersionCode: Int = 1,
    val installedVersionName: String = "1.0",
    val latestVersionCode: Int = 1,
    val minSupportedVersionCode: Int = 1,
    val latestVersionName: String = "1.0",
    val releaseNotes: String = "",
    val updateUrl: String = "",
    val serverBanner: String = "",
    val updateAvailable: Boolean = false,
    val forceUpdateRequired: Boolean = false,
    val canPublishRelease: Boolean = false,
    val lastSyncLabel: String = "",
    val errorMessage: String? = null
)

object AppUpdateEvaluator {
    const val DEFAULT_UPDATE_URL = "https://ais-pre-q3rcqeafgmuy2vj43x2bqo-157209128378.asia-east1.run.app"
    const val MAINTAINER_EMAIL = "prasansai1611@gmail.com"

    fun sanitizeHttpsUrl(raw: String?, fallback: String = DEFAULT_UPDATE_URL): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed.startsWith("https://", ignoreCase = true) && trimmed.length <= 500) {
            trimmed
        } else {
            fallback
        }
    }

    fun evaluate(
        installedVersionCode: Int,
        installedVersionName: String,
        config: AppReleaseConfig?,
        currentUid: String,
        currentEmail: String?,
        isChecking: Boolean = false,
        lastSyncLabel: String = "",
        errorMessage: String? = null
    ): AppUpdateStatus {
        val latestCode = config?.latestVersionCode?.toInt()?.coerceAtLeast(1) ?: installedVersionCode
        val minCode = config?.minSupportedVersionCode?.toInt()?.coerceIn(1, latestCode) ?: 1
        val latestName = config?.latestVersionName?.ifBlank { installedVersionName } ?: installedVersionName
        val hasNewer = config != null && latestCode > installedVersionCode
        val forced = config != null && (installedVersionCode < minCode || (config.forceUpdate && hasNewer))
        val isMaintainer = config == null ||
            config.maintainerUid == currentUid ||
            currentEmail.equals(MAINTAINER_EMAIL, ignoreCase = true)
        return AppUpdateStatus(
            isChecking = isChecking,
            serverConnected = config != null && config.serverOnline && errorMessage == null,
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            latestVersionCode = latestCode,
            minSupportedVersionCode = minCode,
            latestVersionName = latestName,
            releaseNotes = config?.releaseNotes.orEmpty(),
            updateUrl = sanitizeHttpsUrl(config?.updateUrl),
            serverBanner = config?.serverBanner.orEmpty(),
            updateAvailable = hasNewer,
            forceUpdateRequired = forced,
            canPublishRelease = isMaintainer,
            lastSyncLabel = lastSyncLabel,
            errorMessage = errorMessage
        )
    }
}
