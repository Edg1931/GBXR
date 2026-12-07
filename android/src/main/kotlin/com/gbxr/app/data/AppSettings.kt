package com.gbxr.app.data

import android.content.Context
import com.gbxr.app.BuildConfig
import com.gbxr.app.xr.AuraPanel
import com.gbxr.core.runtime.isAcceptableBackendUrl

data class DebugDraft(
    val backendUrl: String,
    val supabaseUrl: String,
    val supabaseAnonKey: String,
    val devUserId: String,
    val panelWidth: String,
    val panelHeight: String,
)

/**
 * Backend URL, Supabase project, and the signed-in session.
 * Debug overrides live in a separate file from the session tokens.
 */
class AppSettings(context: Context) {
    private val auth = context.getSharedPreferences("gbxr_auth", Context.MODE_PRIVATE)
    private val debug = context.getSharedPreferences("gbxr_debug", Context.MODE_PRIVATE)

    fun backendUrl(): String = debugString("backend_url") ?: BuildConfig.BACKEND_URL

    fun supabaseUrl(): String = debugString("supabase_url") ?: BuildConfig.SUPABASE_URL

    fun supabaseAnonKey(): String {
        // A saved debug value wins. Otherwise the legacy anon key, then the
        // publishable client key. Both are public and baked in at build time.
        debugString("supabase_anon_key")?.let { return it }
        val legacy = BuildConfig.SUPABASE_ANON_KEY.trim()
        if (legacy.isNotEmpty()) return legacy
        return BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()
    }

    /** Local `dev:<id>` user. Debug builds only. Release always returns blank. */
    fun devUserId(): String {
        if (!BuildConfig.DEBUG) return ""
        return debug.getString("dev_user", "").orEmpty().trim()
    }

    fun panelWidthDp(): Int = panelDim("panel_width", AuraPanel.DEFAULT_WIDTH_DP)

    fun panelHeightDp(): Int = panelDim("panel_height", AuraPanel.DEFAULT_HEIGHT_DP)

    fun debugDraft(): DebugDraft = DebugDraft(
        backendUrl = backendUrl(),
        supabaseUrl = supabaseUrl(),
        supabaseAnonKey = if (BuildConfig.DEBUG) supabaseAnonKey() else "",
        devUserId = devUserId(),
        panelWidth = panelWidthDp().toString(),
        panelHeight = panelHeightDp().toString(),
    )

    /** @return an error message, or null when the values were stored. */
    fun saveDebug(draft: DebugDraft): String? {
        if (!BuildConfig.DEBUG) return "Debug settings are not available in this build."
        val backend = draft.backendUrl.trim()
        if (backend.isNotEmpty() && !isAcceptableBackendUrl(backend)) {
            return "Backend URL must be https, or http://127.0.0.1 or http://localhost for adb reverse."
        }
        val supabase = draft.supabaseUrl.trim()
        if (supabase.isNotEmpty() && !isAcceptableBackendUrl(supabase)) {
            return "Supabase URL must be https, or http://127.0.0.1 or http://localhost."
        }
        val width = draft.panelWidth.trim().toIntOrNull()
        val height = draft.panelHeight.trim().toIntOrNull()
        if (width == null || width !in PANEL_RANGE || height == null || height !in PANEL_RANGE) {
            return "Panel size must be between 320 and 1600 dp."
        }
        val dev = draft.devUserId.trim()
        if (dev.isNotEmpty() && !DEV_USER.matches(dev)) {
            return "Dev user id can use letters, numbers, dots, dashes, and underscores."
        }
        debug.edit()
            .putString("backend_url", backend)
            .putString("supabase_url", supabase)
            .putString("supabase_anon_key", draft.supabaseAnonKey.trim())
            .putString("dev_user", dev)
            .putInt("panel_width", width)
            .putInt("panel_height", height)
            .commit()
        return null
    }

    fun hasUsableSession(): Boolean {
        if (BuildConfig.DEBUG && devUserId().isNotEmpty()) return true
        return !auth.getString("refresh_token", null).isNullOrBlank()
    }

    fun readSession(): StoredSession? {
        val access = auth.getString("access_token", null) ?: return null
        val refresh = auth.getString("refresh_token", null) ?: return null
        if (access.isBlank() || refresh.isBlank()) return null
        return StoredSession(access, refresh, auth.getLong("expires_at", 0L))
    }

    fun saveSession(session: GoTrueSession, nowMillis: Long = System.currentTimeMillis()) {
        auth.edit()
            .putString("access_token", session.accessToken)
            .putString("refresh_token", session.refreshToken)
            .putLong("expires_at", nowMillis + session.expiresInSeconds * 1000L)
            .apply()
    }

    fun clearSession() {
        auth.edit().clear().apply()
    }

    fun clearDevUser() {
        if (!BuildConfig.DEBUG) return
        debug.edit().putString("dev_user", "").apply()
    }

    private fun debugString(key: String): String? {
        if (!BuildConfig.DEBUG) return null
        return debug.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun panelDim(key: String, fallback: Int): Int {
        if (!BuildConfig.DEBUG) return fallback
        return debug.getInt(key, fallback).coerceIn(PANEL_RANGE)
    }

    data class StoredSession(val accessToken: String, val refreshToken: String, val expiresAtMillis: Long)

    private companion object {
        val PANEL_RANGE = 320..1600
        val DEV_USER = Regex("[A-Za-z0-9._-]{1,64}")
    }
}
