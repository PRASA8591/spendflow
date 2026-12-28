package com.example.data.remote

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AuthApiResult(
    val ok: Boolean,
    val statusCode: Int,
    val emailAccepted: Boolean = false,
    val alreadyVerified: Boolean = false,
    val challengeId: String? = null,
    val cooldownSeconds: Int = 0,
    val retryAfterSeconds: Int = 0,
    val firebaseEmailVerified: Boolean? = null,
    val customEmailVerified: Boolean? = null,
    val errorCode: String? = null,
    val message: String = ""
)

/**
 * Shared Vercel backend API client for Android.
 *
 * Authenticates requests exclusively with the signed-in user's Firebase ID Token
 * via the `Authorization: Bearer <token>` header.
 * Never embeds Google Apps Script URLs, shared secrets, or OTP hashing secrets.
 */
class AuthApiClient(
    private val baseUrl: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    val isConfigured: Boolean
        get() = baseUrl.trim().startsWith("https://", ignoreCase = true)

    suspend fun requestRegistrationOtp(): AuthApiResult =
        postAuthenticated(
            path = "/api/auth/register/request-otp",
            payload = JSONObject(),
            requireAuth = true
        )

    suspend fun verifyRegistrationOtp(challengeId: String, otpCode: String): AuthApiResult =
        postAuthenticated(
            path = "/api/auth/register/verify-otp",
            payload = JSONObject()
                .put("challengeId", challengeId.trim())
                .put("otp", otpCode.trim()),
            requireAuth = true
        )

    suspend fun sendVerificationEmail(): AuthApiResult =
        postAuthenticated(
            path = "/api/auth/send-verification",
            payload = JSONObject(),
            requireAuth = true
        )

    suspend fun requestPasswordReset(email: String): AuthApiResult =
        postAuthenticated(
            path = "/api/auth/password-reset",
            payload = JSONObject().put("email", email.trim().lowercase()),
            requireAuth = false
        )

    internal fun buildRequest(
        path: String,
        payload: JSONObject,
        bearerToken: String?
    ): Request {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val builder = Request.Builder()
            .url("$cleanBase$cleanPath")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("X-Client-Platform", "android")
        if (!bearerToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $bearerToken")
        }
        return builder.build()
    }

    private suspend fun postAuthenticated(
        path: String,
        payload: JSONObject,
        requireAuth: Boolean
    ): AuthApiResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext AuthApiResult(
                ok = false,
                statusCode = 0,
                errorCode = "api_base_url_missing",
                message = "Backend API HTTPS base URL is not configured."
            )
        }

        val user = Firebase.auth.currentUser
        if (requireAuth && user == null) {
            return@withContext AuthApiResult(
                ok = false,
                statusCode = 401,
                errorCode = "unauthenticated",
                message = "Please sign in first."
            )
        }

        val token = try {
            user?.getIdToken(false)?.await()?.token
        } catch (e: Exception) {
            if (requireAuth) {
                return@withContext AuthApiResult(
                    ok = false,
                    statusCode = 401,
                    errorCode = "token_error",
                    message = "Unable to retrieve Firebase ID token."
                )
            }
            null
        }

        if (requireAuth && token.isNullOrBlank()) {
            return@withContext AuthApiResult(
                ok = false,
                statusCode = 401,
                errorCode = "missing_token",
                message = "Missing Firebase authentication token."
            )
        }

        try {
            val request = buildRequest(path = path, payload = payload, bearerToken = token)
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { if (raw.isNotBlank()) JSONObject(raw) else JSONObject() }
                    .getOrDefault(JSONObject())
                val retryHeader = response.header("Retry-After")?.toIntOrNull() ?: 0
                AuthApiResult(
                    ok = response.isSuccessful && json.optBoolean("ok", false),
                    statusCode = response.code,
                    emailAccepted = json.optBoolean("emailAccepted", false),
                    alreadyVerified = json.optBoolean("alreadyVerified", false),
                    challengeId = json.optString("challengeId").takeIf { it.isNotBlank() },
                    cooldownSeconds = json.optInt("cooldownSeconds", 0),
                    retryAfterSeconds = json.optInt("retryAfterSeconds", retryHeader),
                    firebaseEmailVerified = if (json.has("firebaseEmailVerified")) json.optBoolean("firebaseEmailVerified") else null,
                    customEmailVerified = if (json.has("customEmailVerified")) json.optBoolean("customEmailVerified") else null,
                    errorCode = json.optString("error").takeIf { it.isNotBlank() },
                    message = json.optString("message", if (response.isSuccessful) "OK" else "Request failed (HTTP ${response.code}).")
                )
            }
        } catch (e: Exception) {
            AuthApiResult(
                ok = false,
                statusCode = 0,
                errorCode = "network_error",
                message = "Unable to reach backend email service. Please try again later."
            )
        }
    }
}
