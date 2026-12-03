package com.gbxr.app.data

import com.gbxr.app.BuildConfig
import java.io.IOException

/**
 * The signed-in user's session token, sent to the backend as a Bearer JWT.
 *
 * Production and debug both use Supabase email and password (GoTrue). The
 * backend checks the JWT with SUPABASE_JWKS_URL.
 *
 * A debug build can instead send `dev:<userId>` when the settings screen has
 * a dev user id. That only works against a local backend started with
 * DEV_AUTH=1. Release builds never take that path, and the backend ignores
 * DEV_AUTH when NODE_ENV=production or VERCEL=1.
 */
fun interface AuthSession {
    fun token(): String
}

class SupabaseAuthSession(
    private val settings: AppSettings,
    private val goTrue: GoTrueClient,
) : AuthSession {
    @Synchronized
    override fun token(): String {
        if (BuildConfig.DEBUG) {
            val dev = settings.devUserId()
            if (dev.isNotEmpty() && DEV_USER.matches(dev)) return "dev:$dev"
        }
        val current = settings.readSession() ?: throw IOException("Sign in required")
        if (current.expiresAtMillis > System.currentTimeMillis() + 60_000L) return current.accessToken
        val url = settings.supabaseUrl()
        val key = settings.supabaseAnonKey()
        if (url.isBlank() || key.isBlank()) throw IOException("Supabase project is not configured")
        val refreshed = goTrue.refresh(url, key, current.refreshToken)
        settings.saveSession(refreshed)
        return refreshed.accessToken
    }

    private companion object {
        val DEV_USER = Regex("[A-Za-z0-9._-]{1,64}")
    }
}
