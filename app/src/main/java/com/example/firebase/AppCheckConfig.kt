package com.example.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ai
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.auth
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
const val GEMINI_4_TOKEN_MODEL = "gemini-4-hydrogen"

private val installLock = Any()

@Volatile
private var appCheckFactoryInstalled = false

@Volatile
private var lastAppliedDebugToken: String? = null

data class FirebaseTokenDiagnostics(
    val isChecking: Boolean = false,
    val projectId: String = "",
    val authTokenValid: Boolean = false,
    val authSummary: String = "Checking…",
    val appCheckTokenValid: Boolean = false,
    val appCheckMode: String = if (BuildConfig.DEBUG) "Debug Provider" else "reCAPTCHA Enterprise",
    val appCheckSummary: String = "Checking…",
    val gemini4Model: String = GEMINI_4_TOKEN_MODEL,
    val gemini4TokenValid: Boolean = false,
    val gemini4TokenSummary: String = "Checking $GEMINI_4_TOKEN_MODEL…",
    val lastCheckedLabel: String = ""
)

fun configureAppCheck(context: Context, intent: Intent?) {
    val appCtx = context.applicationContext
    synchronized(installLock) {
        try {
            if (FirebaseApp.getApps(appCtx).isEmpty()) {
                FirebaseApp.initializeApp(appCtx)
            }

            if (BuildConfig.DEBUG) {
                val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
                val tokenChanged = !debugToken.isNullOrEmpty() && debugToken != lastAppliedDebugToken

                if (!debugToken.isNullOrEmpty()) {
                    val persistenceKey = FirebaseApp.getInstance().persistenceKey
                    val prefs = appCtx.getSharedPreferences(
                        "$DEBUG_STORE_PREFIX$persistenceKey",
                        Context.MODE_PRIVATE
                    )
                    // Synchronous commit() ensures the debug secret is persisted before DebugAppCheckProviderFactory reads it.
                    prefs.edit()
                        .putString(DEBUG_SECRET_KEY, debugToken)
                        .commit()
                    lastAppliedDebugToken = debugToken
                    Log.d(TAG, "App Check debug secret configured successfully.")
                } else if (!appCheckFactoryInstalled) {
                    Log.w(TAG, "No debug token found in Intent extra; using persisted/local debug secret.")
                }

                if (!appCheckFactoryInstalled || tokenChanged) {
                    val appCheck = FirebaseAppCheck.getInstance()
                    appCheck.installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    appCheck.setTokenAutoRefreshEnabled(true)
                    appCheckFactoryInstalled = true
                    Log.d(TAG, "DebugAppCheckProviderFactory installed with auto-refresh enabled.")
                }
            } else {
                if (!appCheckFactoryInstalled) {
                    val resId = appCtx.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", appCtx.packageName)
                    if (resId != 0) {
                        val siteKey = appCtx.getString(resId)
                        if (siteKey.isNotBlank()) {
                            val appCheck = FirebaseAppCheck.getInstance()
                            appCheck.installAppCheckProviderFactory(
                                RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                            )
                            appCheck.setTokenAutoRefreshEnabled(true)
                            appCheckFactoryInstalled = true
                            Log.d(TAG, "RecaptchaAppCheckProviderFactory installed with auto-refresh enabled.")
                        } else {
                            Log.e(TAG, "recaptcha_site_key resource string is blank.")
                        }
                    } else {
                        Log.e(TAG, "recaptcha_site_key string resource not found in package.")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Firebase App Check", e)
        }
    }
}

/**
 * Safe lazy initializer for background foreground services (Wake / Blind Assist)
 * when started after process restart without MainActivity having launched first.
 * Never call from Application.onCreate().
 */
fun ensureAppCheckConfiguredForService(context: Context) {
    if (!appCheckFactoryInstalled) {
        configureAppCheck(context.applicationContext, null)
    }
}

/**
 * Ensures Firebase Auth user ID token and Firebase App Check token are warmed
 * and valid before invoking Gemini 4 models.
 */
suspend fun ensureTokensReadyForGemini4(context: Context? = null): Boolean {
    if (context != null) {
        ensureAppCheckConfiguredForService(context)
    }
    var authOk = false
    var appCheckOk = false
    withTimeoutOrNull(4_000L) {
        val user = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (user != null) {
            val cachedAuth = runCatching { user.getIdToken(false).await() }.getOrNull()
            val expMs = (cachedAuth?.expirationTimestamp ?: 0L) * 1000L
            authOk = !cachedAuth?.token.isNullOrBlank() && expMs - System.currentTimeMillis() > 120_000L
            if (!authOk) {
                authOk = runCatching { !user.getIdToken(true).await().token.isNullOrBlank() }
                    .getOrDefault(false)
            }
        }
        val cachedAppCheck = runCatching {
            FirebaseAppCheck.getInstance().getAppCheckToken(false).await()
        }.getOrNull()
        appCheckOk = cachedAppCheck != null &&
            cachedAppCheck.token.isNotBlank() &&
            cachedAppCheck.expireTimeMillis - System.currentTimeMillis() > 120_000L
        if (!appCheckOk) {
            appCheckOk = runCatching {
                FirebaseAppCheck.getInstance().getAppCheckToken(true).await().token.isNotBlank()
            }.getOrDefault(false)
        }
    }
    return authOk || appCheckOk
}

/**
 * Quietly force-refreshes Firebase Auth ID token and Firebase App Check token
 * before retrying a Gemini 4 request that encountered an auth/attestation error.
 */
suspend fun refreshFirebaseTokensQuietly(): Boolean {
    var refreshedAny = false
    withTimeoutOrNull(6_000L) {
        runCatching {
            val user = Firebase.auth.currentUser
            if (user != null) {
                user.getIdToken(true).await()
                refreshedAny = true
            }
        }.onFailure { e ->
            if (e is FirebaseAuthInvalidUserException) {
                Log.w(TAG, "Auth user invalidated; signing out to mint fresh user session.", e)
                runCatching { Firebase.auth.signOut() }
            }
        }
        runCatching {
            val tokenResult = FirebaseAppCheck.getInstance().getAppCheckToken(true).await()
            if (tokenResult.token.isNotBlank()) {
                refreshedAny = true
            }
        }
    }
    return refreshedAny
}

/**
 * Verifies live Firebase Auth user ID token, Firebase App Check token, and
 * Gemini 4 (`gemini-4-hydrogen`) token authorization without exposing raw token secrets.
 */
suspend fun verifyAndRefreshFirebaseTokens(
    context: Context,
    forceRefresh: Boolean = true
): FirebaseTokenDiagnostics {
    val appCtx = context.applicationContext
    ensureAppCheckConfiguredForService(appCtx)

    val projectId = runCatching { FirebaseApp.getInstance().options.projectId.orEmpty() }
        .getOrDefault("")
    val modeLabel = if (BuildConfig.DEBUG) "Debug Provider" else "reCAPTCHA Enterprise"
    val timeFmt = SimpleDateFormat("h:mm:ss a", Locale.US).format(Date())

    var authValid = false
    var authSummary = "Not signed in"
    val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
    if (currentUser != null) {
        val idResult = withTimeoutOrNull(8_000L) {
            runCatching { currentUser.getIdToken(forceRefresh).await() }
        }
        if (idResult == null) {
            authSummary = "Auth token check timed out (offline?)"
        } else {
            idResult.onSuccess { res ->
                val hasJwt = !res.token.isNullOrBlank()
                authValid = hasJwt
                val uidShort = currentUser.uid.take(8)
                val expLabel = if (res.expirationTimestamp > 0L) {
                    val minsLeft = ((res.expirationTimestamp * 1000L - System.currentTimeMillis()) / 60_000L)
                        .coerceAtLeast(0L)
                    " • ${minsLeft}m TTL"
                } else ""
                authSummary = if (hasJwt) "Active (${uidShort}…$expLabel)" else "Empty ID token"
            }.onFailure { err ->
                if (err is FirebaseAuthInvalidUserException) {
                    runCatching { Firebase.auth.signOut() }
                    authSummary = "Session expired — sign in again"
                } else {
                    authSummary = "Error: ${err.localizedMessage?.take(80) ?: "Auth token failed"}"
                }
            }
        }
    }

    var appCheckValid = false
    var appCheckSummary = "Pending"
    val appCheckResult = withTimeoutOrNull(8_000L) {
        runCatching { FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh).await() }
    }
    if (appCheckResult == null) {
        appCheckSummary = "App Check token timed out"
    } else {
        appCheckResult.onSuccess { tokenRes ->
            appCheckValid = tokenRes.token.isNotBlank()
            val minsLeft = ((tokenRes.expireTimeMillis - System.currentTimeMillis()) / 60_000L)
                .coerceAtLeast(0L)
            appCheckSummary = if (appCheckValid) {
                "$modeLabel Active (${minsLeft}m TTL)"
            } else {
                "$modeLabel returned empty token"
            }
        }.onFailure { err ->
            val msg = err.localizedMessage?.take(90) ?: "Attestation failed"
            appCheckSummary = "$modeLabel Error: $msg"
        }
    }

    var gemini4Valid = false
    var gemini4Summary = "Waiting for App Check"
    if (appCheckValid) {
        val probe = withTimeoutOrNull(8_000L) {
            runCatching {
                Firebase.ai.generativeModel(modelName = GEMINI_4_TOKEN_MODEL).countTokens("ping")
            }
        }
        gemini4Summary = when {
            probe == null -> "$GEMINI_4_TOKEN_MODEL token check timed out"
            probe.isSuccess -> {
                gemini4Valid = true
                "Authorized for $GEMINI_4_TOKEN_MODEL"
            }
            else -> {
                val rawErr = probe.exceptionOrNull()?.localizedMessage.orEmpty()
                val lowerErr = rawErr.lowercase()
                if (lowerErr.contains("quota") || lowerErr.contains("429") || lowerErr.contains("resource_exhausted")) {
                    gemini4Valid = true
                    "App Check OK • Cloud free-tier quota reached (add Hydrogen key or Blaze)"
                } else {
                    "Error: ${rawErr.take(80).ifBlank { "Token rejected" }}"
                }
            }
        }
    } else {
        gemini4Summary = "$GEMINI_4_TOKEN_MODEL waiting for valid App Check token"
    }

    return FirebaseTokenDiagnostics(
        isChecking = false,
        projectId = projectId.ifBlank { "gen-lang-client-0658201562" },
        authTokenValid = authValid,
        authSummary = authSummary,
        appCheckTokenValid = appCheckValid,
        appCheckMode = modeLabel,
        appCheckSummary = appCheckSummary,
        gemini4Model = GEMINI_4_TOKEN_MODEL,
        gemini4TokenValid = gemini4Valid,
        gemini4TokenSummary = gemini4Summary,
        lastCheckedLabel = "Checked $timeFmt"
    )
}
