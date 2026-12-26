package com.anas_mugally.videodownloader.data

import android.content.Context
import android.os.Bundle
import com.anas_mugally.videodownloader.BuildConfig
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.messaging.FirebaseMessaging
import java.util.Locale

/**
 * Privacy-safe telemetry facade for Firebase Analytics, Crashlytics, and Messaging topics.
 * Never logs raw user URLs, cookies, auth headers, or device tokens.
 */
object AppTelemetry {
    @Volatile
    private var analytics: FirebaseAnalytics? = null

    fun init(context: Context) {
        runCatching {
            val appCtx = context.applicationContext
            analytics = FirebaseAnalytics.getInstance(appCtx)
            FirebaseCrashlytics.getInstance().apply {
                setCrashlyticsCollectionEnabled(true)
                setCustomKey("app_version", BuildConfig.VERSION_NAME)
                setCustomKey("version_code", BuildConfig.VERSION_CODE)
            }
        }
    }

    fun subscribeDefaultTopics(context: Context) {
        runCatching {
            val messaging = FirebaseMessaging.getInstance()
            messaging.subscribeToTopic("all_users")
            val rawLang = context.resources.configuration.locales[0]?.language
                ?: Locale.getDefault().language
            val cleanLang = rawLang.lowercase(Locale.US).replace(Regex("[^a-z]"), "").take(5)
            if (cleanLang.length >= 2) {
                messaging.subscribeToTopic("lang_$cleanLang")
            }
        }
    }

    fun logScreen(screenName: String) {
        logEvent(
            FirebaseAnalytics.Event.SCREEN_VIEW,
            mapOf(
                FirebaseAnalytics.Param.SCREEN_NAME to sanitizeValue(screenName),
                FirebaseAnalytics.Param.SCREEN_CLASS to sanitizeValue(screenName),
            ),
        )
    }

    fun logEvent(name: String, params: Map<String, Any?> = emptyMap()) {
        runCatching {
            val instance = analytics ?: return
            val bundle = Bundle()
            params.forEach { (rawKey, value) ->
                val key = sanitizeKey(rawKey)
                if (key.isEmpty() || value == null) return@forEach
                when (value) {
                    is Int -> bundle.putLong(key, value.toLong())
                    is Long -> bundle.putLong(key, value)
                    is Double -> bundle.putDouble(key, value)
                    is Float -> bundle.putDouble(key, value.toDouble())
                    is Boolean -> bundle.putLong(key, if (value) 1L else 0L)
                    else -> bundle.putString(key, sanitizeValue(value.toString()))
                }
            }
            instance.logEvent(sanitizeKey(name), bundle)
        }
    }

    fun recordNonFatal(tag: String, throwable: Throwable, extras: Map<String, String> = emptyMap()) {
        runCatching {
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.log("non_fatal:${sanitizeKey(tag)}")
            extras.forEach { (k, v) ->
                crashlytics.setCustomKey(sanitizeKey(k), sanitizeValue(v))
            }
            crashlytics.recordException(throwable)
        }
    }

    private fun sanitizeKey(raw: String): String = raw
        .lowercase(Locale.US)
        .replace(Regex("[^a-z0-9_]"), "_")
        .trim('_')
        .take(40)

    private fun sanitizeValue(raw: String): String = raw
        .replace(Regex("https?://\\S+"), "<url>")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(96)
}
