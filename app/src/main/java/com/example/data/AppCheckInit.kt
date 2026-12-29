package com.example.data

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AppCheckInit"

// App Check contract keys defined by Firebase SDK and the runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val APPCHECK_META_PREFS = "floatchat_appcheck_meta"
private const val KEY_HAS_HARNESS_DEBUG_TOKEN = "has_harness_debug_token"

data class AppCheckDiagnostics(
    val providerMode: String = "Not configured",
    val hasRecaptchaKey: Boolean = false,
    val statusDetail: String = "Pending",
) {
    fun toSummaryTag(): String =
        "v${BuildConfig.VERSION_NAME} · mode=$providerMode · key=${if (hasRecaptchaKey) "yes" else "no"} · $statusDetail"
}

private val _appCheckDiagnostics = MutableStateFlow(AppCheckDiagnostics())
val appCheckDiagnostics: StateFlow<AppCheckDiagnostics> = _appCheckDiagnostics.asStateFlow()

@Volatile
private var appCheckConfigured: Boolean = false

fun isAppCheckConfigured(): Boolean = appCheckConfigured

fun ensureFirebaseInitialized(context: Context): Boolean {
    return try {
        val appContext = context.applicationContext
        if (FirebaseApp.getApps(appContext).isNotEmpty()) {
            true
        } else {
            val app = FirebaseApp.initializeApp(appContext)
            if (app == null) {
                Log.e(
                    TAG,
                    "FirebaseApp.initializeApp returned null. Ensure app/google-services.json is included in this build."
                )
            }
            app != null
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize FirebaseApp", e)
        false
    }
}

private fun hasValidRecaptchaKey(context: Context): String? {
    val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
    if (resId == 0) return null
    return context.getString(resId).takeIf { it.isNotBlank() }
}

private fun probeAppCheckToken(providerMode: String, hasKey: Boolean) {
    runCatching {
        FirebaseAppCheck.getInstance().getAppCheckToken(false)
            .addOnSuccessListener {
                _appCheckDiagnostics.value = AppCheckDiagnostics(
                    providerMode = providerMode,
                    hasRecaptchaKey = hasKey,
                    statusDetail = "token OK",
                )
            }
            .addOnFailureListener { error ->
                val detail = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: error.javaClass.simpleName
                Log.e(TAG, "App Check token probe failed ($providerMode): $detail", error)
                _appCheckDiagnostics.value = AppCheckDiagnostics(
                    providerMode = providerMode,
                    hasRecaptchaKey = hasKey,
                    statusDetail = detail,
                )
            }
    }.onFailure { error ->
        val detail = error.localizedMessage ?: error.javaClass.simpleName
        _appCheckDiagnostics.value = AppCheckDiagnostics(
            providerMode = providerMode,
            hasRecaptchaKey = hasKey,
            statusDetail = detail,
        )
    }
}

private fun installRecaptchaAppCheck(context: Context): Boolean {
    val siteKey = hasValidRecaptchaKey(context)
    if (siteKey == null) {
        Log.e(TAG, "recaptcha_site_key resource missing or blank.")
        return false
    }
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
    )
    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
    _appCheckDiagnostics.value = AppCheckDiagnostics(
        providerMode = "reCAPTCHA",
        hasRecaptchaKey = true,
        statusDetail = "checking token…",
    )
    probeAppCheckToken("reCAPTCHA", true)
    return true
}

fun configureAppCheck(context: Context, intent: Intent?) {
    val keyPresent = hasValidRecaptchaKey(context) != null
    try {
        if (!ensureFirebaseInitialized(context)) {
            _appCheckDiagnostics.value = AppCheckDiagnostics(
                providerMode = "Not configured",
                hasRecaptchaKey = keyPresent,
                statusDetail = "FirebaseApp missing (google-services.json)",
            )
            return
        }

        if (BuildConfig.DEBUG) {
            val metaPrefs = context.applicationContext.getSharedPreferences(
                APPCHECK_META_PREFS,
                Context.MODE_PRIVATE
            )
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() is mandatory so the secret exists before DebugAppCheckProviderFactory reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                metaPrefs.edit()
                    .putBoolean(KEY_HAS_HARNESS_DEBUG_TOKEN, true)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            }

            val hasHarnessToken = !debugToken.isNullOrEmpty() ||
                metaPrefs.getBoolean(KEY_HAS_HARNESS_DEBUG_TOKEN, false)

            if (hasHarnessToken) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                Log.d(TAG, "DebugAppCheckProviderFactory installed.")
                _appCheckDiagnostics.value = AppCheckDiagnostics(
                    providerMode = "Debug token",
                    hasRecaptchaKey = keyPresent,
                    statusDetail = "checking token…",
                )
                probeAppCheckToken("Debug token", keyPresent)
            } else {
                // On physical devices running a sideloaded debug APK with no harness debug token,
                // DebugAppCheckProviderFactory generates an unregistered secret that fails attestation.
                // Use reCAPTCHA Enterprise attestation so real devices work out of the box.
                Log.i(TAG, "No harness debug token found; using RecaptchaAppCheckProviderFactory.")
                if (!installRecaptchaAppCheck(context)) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    Log.w(TAG, "Fell back to DebugAppCheckProviderFactory because recaptcha_site_key is unavailable.")
                    _appCheckDiagnostics.value = AppCheckDiagnostics(
                        providerMode = "Debug fallback",
                        hasRecaptchaKey = false,
                        statusDetail = "recaptcha_site_key missing",
                    )
                    probeAppCheckToken("Debug fallback", false)
                }
            }
            appCheckConfigured = true
        } else {
            if (installRecaptchaAppCheck(context)) {
                appCheckConfigured = true
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
        _appCheckDiagnostics.value = AppCheckDiagnostics(
            providerMode = "Error",
            hasRecaptchaKey = keyPresent,
            statusDetail = e.localizedMessage ?: e.javaClass.simpleName,
        )
    }
}
