package com.example.data

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

class LeviRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Levi AI data.")
    }

    private fun <T> Flow<T>.logFirestoreErrors(uid: String, path: String, op: OperationType): Flow<T> =
        catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val exceptionToLog = firestoreError ?: (error as? Exception)
            if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                handleFirestoreError(exceptionToLog, op, path)
            }
            throw error
        }

    // --- USER PROFILE & INITIALIZATION ---

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val docRef = db.collection("users").document(userId)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .logFirestoreErrors(userId, docRef.path, OperationType.GET)
        )
    }

    suspend fun ensureUserProfileAndStarterAutomations(
        userId: String,
        displayName: String
    ): Result<Unit> {
        val userDocPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            val userRef = db.collection("users").document(uid)
            val snapshot = userRef.get().await()
            val cleanName = displayName.trim().ifBlank { "Family Member" }.take(60)

            val cleanDevice = buildDeviceLabel()
            if (!snapshot.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to cleanName,
                    "wakePhrase" to "Hey Levi",
                    "autoSpeak" to true,
                    "continuousVoice" to false,
                    "installedVersionCode" to BuildConfig.VERSION_CODE.toLong(),
                    "installedVersionName" to BuildConfig.VERSION_NAME.take(32),
                    "deviceLabel" to cleanDevice,
                    "lastConnectedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                userRef.set(payload).await()
            } else {
                userRef.update(
                    mapOf(
                        "installedVersionCode" to BuildConfig.VERSION_CODE.toLong(),
                        "installedVersionName" to BuildConfig.VERSION_NAME.take(32),
                        "deviceLabel" to cleanDevice,
                        "lastConnectedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Seed helpful starter automations only if user has zero routines yet
            val existingAutos = userRef.collection("automations").limit(1).get().await()
            if (existingAutos.isEmpty) {
                seedStarterAutomations(uid)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, userDocPath)
            Result.failure(e)
        }
    }

    private suspend fun seedStarterAutomations(uid: String) {
        val col = db.collection("users").document(uid).collection("automations")
        val starters = listOf(
            mapOf(
                "userId" to uid,
                "name" to "Morning Family Briefing",
                "triggerPhrase" to "good morning",
                "category" to AutomationCategory.MORNING.name,
                "actionType" to AutomationActionType.AI_BRIEFING.name,
                "actionPayload" to "Give a cheerful morning briefing summarizing open family tasks, reminders, and today's top priority.",
                "enabled" to true,
                "runCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            mapOf(
                "userId" to uid,
                "name" to "Dinner Call Broadcast",
                "triggerPhrase" to "dinner is ready",
                "category" to AutomationCategory.FAMILY.name,
                "actionType" to AutomationActionType.FAMILY_BROADCAST.name,
                "actionPayload" to "Dinner is ready! Everyone please come to the kitchen.",
                "enabled" to true,
                "runCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            mapOf(
                "userId" to uid,
                "name" to "Bedtime Alarm 10 PM",
                "triggerPhrase" to "bedtime routine",
                "category" to AutomationCategory.ALARM.name,
                "actionType" to AutomationActionType.SET_ALARM.name,
                "actionPayload" to "07:00|Wake up for school & work",
                "enabled" to true,
                "runCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            mapOf(
                "userId" to uid,
                "name" to "5-Minute Focus Timer",
                "triggerPhrase" to "start focus timer",
                "category" to AutomationCategory.FOCUS.name,
                "actionType" to AutomationActionType.TIMER_REMINDER.name,
                "actionPayload" to "300|Levi Focus Sprint",
                "enabled" to true,
                "runCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
        starters.forEach { payload ->
            col.document().set(payload).await()
        }
    }

    suspend fun updateVoicePreferences(
        userId: String,
        displayName: String,
        wakePhrase: String,
        autoSpeak: Boolean,
        continuousVoice: Boolean
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val cleanDisplay = displayName.trim().take(60)
            val cleanWake = wakePhrase.trim().take(40)
            require(cleanDisplay.isNotEmpty()) { "Display name cannot be empty." }
            require(cleanWake.isNotEmpty()) { "Wake phrase cannot be empty." }

            db.collection("users").document(uid).update(
                mapOf(
                    "displayName" to cleanDisplay,
                    "wakePhrase" to cleanWake,
                    "autoSpeak" to autoSpeak,
                    "continuousVoice" to continuousVoice,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setActiveFamilyId(userId: String, familyId: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            db.collection("users").document(uid).update(
                mapOf(
                    "activeFamilyId" to familyId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- PERSONAL AUTOMATIONS ---

    fun observeAutomations(userId: String): Flow<List<AutomationRoutine>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/automations"
        emitAll(
            db.collection("users").document(userId).collection("automations")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(AutomationRoutine::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .logFirestoreErrors(userId, path, OperationType.LIST)
        )
    }

    suspend fun saveAutomation(
        userId: String,
        existingId: String?,
        name: String,
        triggerPhrase: String,
        category: AutomationCategory,
        actionType: AutomationActionType,
        actionPayload: String,
        enabled: Boolean
    ): Result<Unit> {
        val cleanName = name.trim().take(80)
        val cleanTrigger = triggerPhrase.trim().take(120)
        val cleanPayload = actionPayload.trim().take(500)
        val col = db.collection("users").document(userId).collection("automations")
        val docRef = if (existingId.isNullOrBlank()) col.document() else col.document(existingId)

        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(cleanName.isNotEmpty()) { "Automation name is required." }
            require(cleanTrigger.isNotEmpty()) { "Voice trigger phrase is required." }

            if (existingId.isNullOrBlank()) {
                val payload = mapOf(
                    "userId" to uid,
                    "name" to cleanName,
                    "triggerPhrase" to cleanTrigger,
                    "category" to category.name,
                    "actionType" to actionType.name,
                    "actionPayload" to cleanPayload,
                    "enabled" to enabled,
                    "runCount" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                docRef.update(
                    mapOf(
                        "name" to cleanName,
                        "triggerPhrase" to cleanTrigger,
                        "category" to category.name,
                        "actionType" to actionType.name,
                        "actionPayload" to cleanPayload,
                        "enabled" to enabled,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, if (existingId.isNullOrBlank()) OperationType.CREATE else OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun toggleAutomationEnabled(userId: String, routine: AutomationRoutine, enabled: Boolean): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("automations").document(routine.id)
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(routine.id.isNotBlank()) { "Automation ID required." }
            docRef.update(
                mapOf(
                    "enabled" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun recordAutomationRun(userId: String, automationId: String): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("automations").document(automationId)
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(automationId.isNotBlank()) { "Automation ID required." }
            docRef.update(
                mapOf(
                    "runCount" to FieldValue.increment(1L),
                    "lastRunAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteAutomation(userId: String, automationId: String): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("automations").document(automationId)
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(automationId.isNotBlank()) { "Automation ID required." }
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- CONVERSATIONS ---

    fun observeConversations(userId: String): Flow<List<AssistantMessage>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/conversations"
        emitAll(
            db.collection("users").document(userId).collection("conversations")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .limitToLast(60)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(AssistantMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .logFirestoreErrors(userId, path, OperationType.LIST)
        )
    }

    suspend fun addMessage(
        userId: String,
        role: AssistantRole,
        text: String,
        voiceInput: Boolean,
        automationName: String? = null,
        actionSummary: String? = null
    ): Result<Unit> {
        val col = db.collection("users").document(userId).collection("conversations")
        val docRef = col.document()
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val cleanText = text.trim().take(4000)
            require(cleanText.isNotEmpty()) { "Message text cannot be empty." }

            val payload = mapOf(
                "userId" to uid,
                "role" to role.name,
                "text" to cleanText,
                "voiceInput" to voiceInput,
                "automationName" to automationName?.trim()?.take(80)?.ifBlank { null },
                "actionSummary" to actionSummary?.trim()?.take(200)?.ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun clearConversations(userId: String): Result<Unit> {
        val path = "users/$userId/conversations"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snap = db.collection("users").document(uid).collection("conversations").get().await()
            for (doc in snap.documents) {
                doc.reference.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- FAMILY HUB ---

    fun observeMyFamilies(userId: String): Flow<List<FamilyGroup>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "families"
        emitAll(
            db.collection("families")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(FamilyGroup::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(userId, path, OperationType.LIST)
        )
    }

    suspend fun createFamily(userId: String, familyName: String, creatorName: String): Result<FamilyGroup> {
        val famRef = db.collection("families").document()
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val cleanName = familyName.trim().take(60)
            require(cleanName.isNotEmpty()) { "Family name cannot be empty." }

            val inviteCode = generateInviteCode()
            val familyPayload = mapOf(
                "ownerId" to uid,
                "name" to cleanName,
                "inviteCode" to inviteCode,
                "memberUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            famRef.set(familyPayload).await()

            val invitePayload = mapOf(
                "familyId" to famRef.id,
                "familyName" to cleanName,
                "ownerId" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("familyInvites").document(inviteCode).set(invitePayload).await()

            // Set as active family on user profile
            db.collection("users").document(uid).update(
                mapOf(
                    "activeFamilyId" to famRef.id,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            // Add welcoming family board item
            addFamilyItem(
                familyId = famRef.id,
                authorId = uid,
                authorName = creatorName,
                memberUids = listOf(uid),
                title = "Welcome to $cleanName Hub",
                details = "Share invite code $inviteCode so family members can sync tasks, broadcasts, and voice routines.",
                itemType = FamilyItemType.BROADCAST,
                triggerPhrase = null,
                assignedTo = "Everyone"
            )

            val created = FamilyGroup(
                id = famRef.id,
                ownerId = uid,
                name = cleanName,
                inviteCode = inviteCode,
                memberUids = listOf(uid)
            )
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, famRef.path)
            Result.failure(e)
        }
    }

    suspend fun joinFamilyByCode(userId: String, rawCode: String): Result<FamilyGroup> {
        val code = rawCode.trim().uppercase().replace("[^A-Z0-9]".toRegex(), "")
        val invitePath = "familyInvites/$code"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(code.length in 6..12) { "Invite code must be 6 to 12 alphanumeric characters." }

            val inviteSnap = db.collection("familyInvites").document(code).get().await()
            if (!inviteSnap.exists()) {
                return Result.failure(IllegalArgumentException("No family found for invite code $code."))
            }
            val familyId = inviteSnap.getString("familyId")
                ?: return Result.failure(IllegalStateException("Invite is missing family reference."))

            val famRef = db.collection("families").document(familyId)
            // Update memberUids and supply lastJoinCode so security rules validate membership join
            val existingFam = try {
                famRef.get().await()
            } catch (_: Exception) {
                null
            }
            if (existingFam != null && existingFam.exists()) {
                val currentMembers = (existingFam.get("memberUids") as? List<*>)
                    ?.filterIsInstance<String>()
                    ?: emptyList()
                if (uid !in currentMembers) {
                    famRef.update(
                        mapOf(
                            "memberUids" to (currentMembers + uid),
                            "lastJoinCode" to code,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            } else {
                // New joiner cannot read family doc before joining; use FieldValue.arrayUnion(uid)
                famRef.update(
                    mapOf(
                        "memberUids" to FieldValue.arrayUnion(uid),
                        "lastJoinCode" to code,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            db.collection("users").document(uid).update(
                mapOf(
                    "activeFamilyId" to familyId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            val joinedSnap = famRef.get().await()
            val joined = joinedSnap.toObject(FamilyGroup::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: FamilyGroup(id = familyId, name = inviteSnap.getString("familyName") ?: "Family", inviteCode = code)
            Result.success(joined)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, invitePath)
            Result.failure(e)
        }
    }

    fun observeFamilyItems(familyId: String, userId: String): Flow<List<FamilyItem>> = flow {
        require(familyId.isNotBlank() && userId.isNotBlank()) { "Family and User IDs required." }
        val path = "families/$familyId/items"
        emitAll(
            db.collection("families").document(familyId).collection("items")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(FamilyItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(userId, path, OperationType.LIST)
        )
    }

    suspend fun syncFamilyItemMembers(family: FamilyGroup, items: List<FamilyItem>): Result<Unit> {
        val path = "families/${family.id}/items"
        return try {
            val uid = requireUserId()
            if (uid !in family.memberUids) return Result.success(Unit)
            val targetSet = family.memberUids.toSet()
            items.filter { it.memberUids.toSet() != targetSet && uid in it.memberUids }.forEach { item ->
                db.collection("families").document(family.id)
                    .collection("items").document(item.id)
                    .update(
                        mapOf(
                            "memberUids" to family.memberUids,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addFamilyItem(
        familyId: String,
        authorId: String,
        authorName: String,
        memberUids: List<String>,
        title: String,
        details: String,
        itemType: FamilyItemType,
        triggerPhrase: String?,
        assignedTo: String
    ): Result<Unit> {
        val col = db.collection("families").document(familyId).collection("items")
        val docRef = col.document()
        return try {
            val uid = requireUserId()
            check(uid == authorId) { "Signed-in user mismatch." }
            val cleanTitle = title.trim().take(120)
            require(cleanTitle.isNotEmpty()) { "Title cannot be empty." }
            val cleanDetails = details.trim().take(500)
            val cleanAuthor = authorName.trim().ifBlank { "Family Member" }.take(60)
            val cleanAssigned = assignedTo.trim().ifBlank { "Everyone" }.take(60)
            val effectiveMembers = (memberUids + uid).distinct().take(12)

            val payload = mapOf(
                "familyId" to familyId,
                "authorId" to uid,
                "authorName" to cleanAuthor,
                "memberUids" to effectiveMembers,
                "title" to cleanTitle,
                "details" to cleanDetails,
                "itemType" to itemType.name,
                "triggerPhrase" to triggerPhrase?.trim()?.take(120)?.ifBlank { null },
                "assignedTo" to cleanAssigned,
                "completed" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun toggleFamilyItemCompleted(familyId: String, itemId: String, completed: Boolean): Result<Unit> {
        val docRef = db.collection("families").document(familyId).collection("items").document(itemId)
        return try {
            requireUserId()
            require(itemId.isNotBlank()) { "Item ID required." }
            docRef.update(
                mapOf(
                    "completed" to completed,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteFamilyItem(familyId: String, itemId: String): Result<Unit> {
        val docRef = db.collection("families").document(familyId).collection("items").document(itemId)
        return try {
            requireUserId()
            require(itemId.isNotBlank()) { "Item ID required." }
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- CLOUD UPDATE SERVER & AUTO-CONNECT ---

    fun observeAppReleaseConfig(userId: String): Flow<AppReleaseConfig?> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val docRef = db.collection("appConfig").document("release")
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(AppReleaseConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .logFirestoreErrors(userId, docRef.path, OperationType.GET)
        )
    }

    suspend fun syncWithUpdateServer(userId: String, userEmail: String?): Result<AppReleaseConfig> {
        val releaseRef = db.collection("appConfig").document("release")
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            // Record client heartbeat & version telemetry on user doc if it exists
            val userRef = db.collection("users").document(uid)
            val userSnap = userRef.get().await()
            if (userSnap.exists()) {
                userRef.update(
                    mapOf(
                        "installedVersionCode" to BuildConfig.VERSION_CODE.toLong(),
                        "installedVersionName" to BuildConfig.VERSION_NAME.take(32),
                        "deviceLabel" to buildDeviceLabel(),
                        "lastConnectedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val releaseSnap = releaseRef.get().await()
            val installedCode = BuildConfig.VERSION_CODE.toLong()
            val installedName = BuildConfig.VERSION_NAME.take(32)

            if (!releaseSnap.exists()) {
                val seedPayload = mapOf(
                    "maintainerUid" to uid,
                    "latestVersionCode" to installedCode,
                    "minSupportedVersionCode" to 1L,
                    "latestVersionName" to installedName,
                    "releaseNotes" to "Levi Cloud Update Server active. Firebase Auth, App Check token auto-refresh, Tamil Blind Assist, and Tablet Researcher ready.",
                    "updateUrl" to AppUpdateEvaluator.DEFAULT_UPDATE_URL,
                    "serverOnline" to true,
                    "serverBanner" to "Connected to Levi Cloud Server • v$installedName live",
                    "forceUpdate" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                releaseRef.set(seedPayload).await()
                val created = releaseRef.get().await()
                    .toObject(AppReleaseConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: AppReleaseConfig(
                        id = "release",
                        maintainerUid = uid,
                        latestVersionCode = installedCode,
                        minSupportedVersionCode = 1L,
                        latestVersionName = installedName,
                        updateUrl = AppUpdateEvaluator.DEFAULT_UPDATE_URL,
                        serverOnline = true
                    )
                return Result.success(created)
            }

            val existing = releaseSnap.toObject(AppReleaseConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: AppReleaseConfig(id = "release")
            val isMaintainer = existing.maintainerUid == uid ||
                userEmail.equals(AppUpdateEvaluator.MAINTAINER_EMAIL, ignoreCase = true)

            val liveReleaseNotes = "v$installedName Live: Gemini 4 Hydrogen API key support across all features & background services, multi-model fallback, and unlimited local voice commands."
            if (isMaintainer && existing.latestVersionCode < installedCode) {
                releaseRef.update(
                    mapOf(
                        "latestVersionCode" to installedCode,
                        "latestVersionName" to installedName,
                        "releaseNotes" to liveReleaseNotes,
                        "updateUrl" to AppUpdateEvaluator.sanitizeHttpsUrl(existing.updateUrl),
                        "serverOnline" to true,
                        "serverBanner" to "Connected to Levi Cloud Server • v$installedName live",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                val updated = releaseRef.get().await()
                    .toObject(AppReleaseConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: existing.copy(
                        latestVersionCode = installedCode,
                        latestVersionName = installedName,
                        releaseNotes = liveReleaseNotes
                    )
                return Result.success(updated)
            }

            Result.success(existing)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, releaseRef.path)
            Result.failure(e)
        }
    }

    suspend fun publishAppReleaseUpdate(
        userId: String,
        latestVersionCode: Int,
        minSupportedVersionCode: Int,
        latestVersionName: String,
        releaseNotes: String,
        updateUrl: String,
        serverOnline: Boolean,
        serverBanner: String,
        forceUpdate: Boolean
    ): Result<Unit> {
        val releaseRef = db.collection("appConfig").document("release")
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val safeCode = latestVersionCode.coerceIn(1, 1_000_000)
            val safeMinCode = minSupportedVersionCode.coerceIn(1, safeCode)
            val safeName = latestVersionName.trim().ifBlank { BuildConfig.VERSION_NAME }.take(32)
            val safeNotes = releaseNotes.trim().take(600)
            val safeUrl = AppUpdateEvaluator.sanitizeHttpsUrl(updateUrl)
            val safeBanner = serverBanner.trim().take(300)

            val snap = releaseRef.get().await()
            if (!snap.exists()) {
                releaseRef.set(
                    mapOf(
                        "maintainerUid" to uid,
                        "latestVersionCode" to safeCode.toLong(),
                        "minSupportedVersionCode" to safeMinCode.toLong(),
                        "latestVersionName" to safeName,
                        "releaseNotes" to safeNotes,
                        "updateUrl" to safeUrl,
                        "serverOnline" to serverOnline,
                        "serverBanner" to safeBanner,
                        "forceUpdate" to forceUpdate,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                releaseRef.update(
                    mapOf(
                        "latestVersionCode" to safeCode.toLong(),
                        "minSupportedVersionCode" to safeMinCode.toLong(),
                        "latestVersionName" to safeName,
                        "releaseNotes" to safeNotes,
                        "updateUrl" to safeUrl,
                        "serverOnline" to serverOnline,
                        "serverBanner" to safeBanner,
                        "forceUpdate" to forceUpdate,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, releaseRef.path)
            Result.failure(e)
        }
    }

    private fun buildDeviceLabel(): String {
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val joined = if (model.startsWith(mfg, ignoreCase = true)) model else "$mfg $model"
        return joined.trim().ifBlank { "Android Device" }.take(80)
    }

    private fun generateInviteCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val suffix = (1..4).map { chars[Random.nextInt(chars.length)] }.joinToString("")
        return "LEVI$suffix"
    }
}
