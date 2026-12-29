package com.example.data

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

// App Check contract keys defined by Firebase SDK and the runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val APPCHECK_META_PREFS = "floatchat_appcheck_meta"
private const val KEY_HAS_HARNESS_DEBUG_TOKEN = "has_harness_debug_token"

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

private fun installRecaptchaAppCheck(context: Context): Boolean {
    val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
    if (resId == 0) {
        Log.e(TAG, "recaptcha_site_key string resource not found in package.")
        return false
    }
    val siteKey = context.getString(resId)
    if (siteKey.isBlank()) {
        Log.e(TAG, "recaptcha_site_key resource string is blank.")
        return false
    }
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
    )
    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
    return true
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (!ensureFirebaseInitialized(context)) {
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
    }
}
