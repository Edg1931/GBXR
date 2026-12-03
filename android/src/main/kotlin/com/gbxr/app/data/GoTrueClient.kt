package com.gbxr.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** Supabase GoTrue session. Tokens stay in memory and in private app storage. */
data class GoTrueSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
)

open class AuthException(message: String) : IOException(message)

class EmailConfirmationRequired :
    AuthException("Check your email to confirm the account, then sign in.")

/**
 * Email and password against Supabase Auth (GoTrue REST).
 * The anon key is the public client key. It is sent as `apikey` and is never logged.
 */
class GoTrueClient(private val http: OkHttpClient) {
    private val jsonType = "application/json".toMediaType()

    fun signIn(supabaseUrl: String, anonKey: String, email: String, password: String): GoTrueSession =
        session(post(supabaseUrl, anonKey, "/auth/v1/token?grant_type=password", credentials(email, password)))

    fun signUp(supabaseUrl: String, anonKey: String, email: String, password: String): GoTrueSession =
        session(post(supabaseUrl, anonKey, "/auth/v1/signup", credentials(email, password)))

    fun refresh(supabaseUrl: String, anonKey: String, refreshToken: String): GoTrueSession =
        session(
            post(
                supabaseUrl,
                anonKey,
                "/auth/v1/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", refreshToken).toString(),
            ),
        )

    private fun credentials(email: String, password: String): String =
        JSONObject().put("email", email).put("password", password).toString()

    private fun session(body: String): GoTrueSession {
        val json = JSONObject(body)
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        if (access.isNullOrBlank() || refresh.isNullOrBlank()) throw EmailConfirmationRequired()
        val expires = json.optLong("expires_in", 3600L).coerceAtLeast(30L)
        return GoTrueSession(access, refresh, expires)
    }

    private fun post(supabaseUrl: String, anonKey: String, path: String, body: String): String {
        val root = supabaseUrl.trim().trimEnd('/')
        val request = Request.Builder()
            .url(root + path)
            .header("apikey", anonKey)
            .header("Authorization", "Bearer $anonKey")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(jsonType))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw AuthException(safeAuthMessage(response.code, text))
            return text
        }
    }
}

/** A short message for the screen. Strips anything that looks like a JWT. */
internal fun safeAuthMessage(status: Int, body: String): String {
    val json = runCatching { JSONObject(body) }.getOrNull()
    val code = json?.optString("error_code").orEmpty().ifBlank { json?.optString("error").orEmpty() }
    val described = json?.optString("error_description").orEmpty().ifBlank { json?.optString("msg").orEmpty() }
    val text = when {
        code.contains("user_already", ignoreCase = true) || described.contains("already", ignoreCase = true) ->
            "An account with that email already exists. Sign in instead."
        code.contains("email_not_confirmed", ignoreCase = true) || described.contains("confirm", ignoreCase = true) ->
            "Confirm the email, then sign in."
        code.contains("invalid", ignoreCase = true) -> "Email or password was not accepted."
        described.isNotBlank() -> described
        else -> "Sign-in failed ($status)."
    }
    return text.replace(JWT, "[token]").take(180)
}

private val JWT = Regex("eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+")
