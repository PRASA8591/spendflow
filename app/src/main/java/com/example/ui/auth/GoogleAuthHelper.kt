package com.example.ui.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

object AuthValidator {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun isValidEmail(email: String): Boolean = EMAIL_REGEX.matches(email.trim())

    fun validateLogin(email: String, password: String): String? {
        val trimmedEmail = email.trim()
        return when {
            trimmedEmail.isBlank() -> "Email address is required."
            !isValidEmail(trimmedEmail) -> "Please enter a valid email address."
            password.isEmpty() -> "Password is required."
            password.length < 6 -> "Password must be at least 6 characters."
            else -> null
        }
    }

    fun validateRegistration(
        fullName: String,
        email: String,
        password: String,
        confirmPassword: String
    ): String? {
        val trimmedName = fullName.trim()
        val trimmedEmail = email.trim()
        return when {
            trimmedName.length < 2 -> "Please enter your full name."
            trimmedEmail.isBlank() -> "Email address is required."
            !isValidEmail(trimmedEmail) -> "Please enter a valid email address."
            password.length < 8 -> "Password must be at least 8 characters."
            !password.any { it.isDigit() } || !password.any { it.isLetter() } ->
                "Password must include at least one letter and one number."
            password != confirmPassword -> "Passwords do not match."
            else -> null
        }
    }

    fun mapAuthException(error: Throwable): String {
        if (error is FirebaseNetworkException) {
            return "Network unavailable. Please check your internet connection and try again."
        }
        if (error is FirebaseAuthException) {
            return when (error.errorCode) {
                "ERROR_INVALID_CREDENTIAL",
                "ERROR_WRONG_PASSWORD",
                "ERROR_USER_NOT_FOUND" -> "Incorrect email or password. Please verify and try again."
                "ERROR_INVALID_EMAIL" -> "The email address format is invalid."
                "ERROR_EMAIL_ALREADY_IN_USE" -> "An account with this email already exists. Please sign in instead."
                "ERROR_WEAK_PASSWORD" -> "Please choose a stronger password (at least 8 characters with letters and numbers)."
                "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Please wait a moment before trying again."
                "ERROR_USER_DISABLED" -> "This account has been disabled."
                "ERROR_CREDENTIAL_ALREADY_IN_USE" -> "This account is already linked to another PrasaTek SpendFlow profile."
                "ERROR_EXPIRED_ACTION_CODE" -> "This verification or reset link has expired. Please request a new email."
                "ERROR_INVALID_ACTION_CODE" -> "This verification or reset link is invalid or has already been used."
                "ERROR_OPERATION_NOT_ALLOWED" ->
                    "This sign-in method is not enabled yet in Firebase Console (Authentication -> Sign-in method)."
                else -> error.localizedMessage ?: "Authentication failed (${error.errorCode})."
            }
        }
        return error.localizedMessage ?: "Authentication failed. Please try again."
    }
}

object EmailCooldownTracker {
    const val DEFAULT_COOLDOWN_MS = 60_000L
    private val lastSentByKey = mutableMapOf<String, Long>()

    @Synchronized
    fun remainingSeconds(key: String, nowMs: Long = System.currentTimeMillis(), cooldownMs: Long = DEFAULT_COOLDOWN_MS): Int {
        val last = lastSentByKey[key] ?: return 0
        val remaining = last + cooldownMs - nowMs
        return if (remaining > 0L) ((remaining + 999L) / 1000L).toInt() else 0
    }

    @Synchronized
    fun recordSent(key: String, nowMs: Long = System.currentTimeMillis()) {
        lastSentByKey[key] = nowMs
    }

    @Synchronized
    fun resetForTest(key: String? = null) {
        if (key == null) lastSentByKey.clear() else lastSentByKey.remove(key)
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    scope.launch {
        try {
            val credContext = context.findActivity() ?: context
            val result = credentialManager.getCredential(credContext, request)
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            val activity = context.findActivity()
                ?: throw IllegalStateException("Google Sign-In requires an Activity context.")
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Unexpected credential type returned.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed", e)
            onAuthError(AuthValidator.mapAuthException(e))
        }
    }
}

fun signInWithEmail(
    email: String,
    password: String,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit
) {
    val validationError = AuthValidator.validateLogin(email, password)
    if (validationError != null) {
        onAuthError(validationError)
        return
    }
    scope.launch {
        try {
            Firebase.auth.signInWithEmailAndPassword(email.trim(), password).await()
            onAuthSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Email sign-in failed", e)
            onAuthError(AuthValidator.mapAuthException(e))
        }
    }
}

fun registerWithEmail(
    fullName: String,
    email: String,
    password: String,
    confirmPassword: String,
    scope: CoroutineScope,
    onAuthSuccess: (verificationSent: Boolean) -> Unit,
    onAuthError: (String) -> Unit
) {
    val validationError = AuthValidator.validateRegistration(fullName, email, password, confirmPassword)
    if (validationError != null) {
        onAuthError(validationError)
        return
    }
    scope.launch {
        try {
            val result = Firebase.auth.createUserWithEmailAndPassword(email.trim(), password).await()
            val user = result.user
            if (user != null) {
                runCatching {
                    val profileUpdate = UserProfileChangeRequest.Builder()
                        .setDisplayName(fullName.trim().take(80))
                        .build()
                    user.updateProfile(profileUpdate).await()
                }
                val verifiedSent = runCatching {
                    user.sendEmailVerification().await()
                    true
                }.getOrDefault(false)
                onAuthSuccess(verifiedSent)
            } else {
                onAuthError("Account creation did not return a valid session.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Email registration failed", e)
            onAuthError(AuthValidator.mapAuthException(e))
        }
    }
}

fun sendPasswordReset(
    email: String,
    scope: CoroutineScope,
    onSent: () -> Unit,
    onError: (String) -> Unit
) {
    val trimmed = email.trim()
    if (!AuthValidator.isValidEmail(trimmed)) {
        onError("Enter the valid email address linked to your account.")
        return
    }
    scope.launch {
        try {
            Firebase.auth.sendPasswordResetEmail(trimmed).await()
            onSent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(AuthValidator.mapAuthException(e))
        }
    }
}

fun signInAsGuest(
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit
) {
    scope.launch {
        try {
            Firebase.auth.signInAnonymously().await()
            onAuthSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Guest sign-in failed", e)
            onAuthError(AuthValidator.mapAuthException(e))
        }
    }
}

fun linkGuestWithEmail(
    fullName: String,
    email: String,
    password: String,
    confirmPassword: String,
    scope: CoroutineScope,
    onSuccess: (displayName: String, email: String, verificationSent: Boolean) -> Unit,
    onError: (String) -> Unit
) {
    val validationError = AuthValidator.validateRegistration(fullName, email, password, confirmPassword)
    if (validationError != null) {
        onError(validationError)
        return
    }
    val user = Firebase.auth.currentUser
    if (user == null) {
        onError("No active guest session found.")
        return
    }
    scope.launch {
        try {
            val credential = EmailAuthProvider.getCredential(email.trim(), password)
            user.linkWithCredential(credential).await()
            val trimmedName = fullName.trim().take(80)
            runCatching {
                val profileUpdate = UserProfileChangeRequest.Builder()
                    .setDisplayName(trimmedName)
                    .build()
                user.updateProfile(profileUpdate).await()
            }
            val verificationSent = runCatching {
                user.sendEmailVerification().await()
                true
            }.getOrDefault(false)
            onSuccess(trimmedName, email.trim(), verificationSent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(AuthValidator.mapAuthException(e))
        }
    }
}

fun linkGuestWithGoogle(
    context: Context,
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSuccess: (displayName: String?, email: String?, photoUrl: String?) -> Unit,
    onError: (String) -> Unit,
    onCancelled: () -> Unit = {}
) {
    val user = Firebase.auth.currentUser
    if (user == null) {
        onError("No active guest session found.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onError("Google Sign-In configuration missing: default_web_client_id not found")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            val activity = context.findActivity()
                ?: throw IllegalStateException("Google Sign-In requires an Activity context.")
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
                val authRes = user.linkWithCredential(firebaseCred).await()
                val updatedUser = authRes.user ?: user
                onSuccess(
                    updatedUser.displayName ?: googleCred.displayName,
                    updatedUser.email ?: googleCred.id,
                    updatedUser.photoUrl?.toString() ?: googleCred.profilePictureUri?.toString()
                )
            } else {
                onError("Unexpected credential type returned.")
            }
        } catch (e: GetCredentialCancellationException) {
            onCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(AuthValidator.mapAuthException(e))
        }
    }
}

fun resendVerificationEmail(
    scope: CoroutineScope,
    onSent: () -> Unit,
    onError: (String) -> Unit
) {
    val user = Firebase.auth.currentUser
    if (user == null) {
        onError("No signed-in user.")
        return
    }
    if (user.email.isNullOrBlank()) {
        onError("This account does not have an email address.")
        return
    }
    if (user.isEmailVerified) {
        onError("Your email address is already verified.")
        return
    }
    val waitSec = EmailCooldownTracker.remainingSeconds("verify_${user.uid}")
    if (waitSec > 0) {
        onError("Please wait $waitSec seconds before requesting another verification email.")
        return
    }
    scope.launch {
        try {
            user.sendEmailVerification().await()
            EmailCooldownTracker.recordSent("verify_${user.uid}")
            Log.i("AuthEmail", "Verification send request accepted by Firebase Auth for uid=${user.uid.take(6)}…")
            onSent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AuthEmail", "Verification email request failed: ${e.javaClass.simpleName}")
            onError(AuthValidator.mapAuthException(e))
        }
    }
}

fun refreshEmailVerificationStatus(
    scope: CoroutineScope,
    onResult: (verified: Boolean, message: String) -> Unit
) {
    val user = Firebase.auth.currentUser
    if (user == null) {
        onResult(false, "No signed-in user.")
        return
    }
    scope.launch {
        try {
            user.reload().await()
            // Force token refresh so JWT email_verified claim stays in sync with Auth backend
            runCatching { user.getIdToken(true).await() }
            val verified = Firebase.auth.currentUser?.isEmailVerified == true
            onResult(
                verified,
                if (verified) "Email verified successfully!"
                else "Email is still unverified. Open the verification link in your inbox (check spam/junk) and try again."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onResult(false, AuthValidator.mapAuthException(e))
        }
    }
}

fun signOutUser(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    beforeSignOut: suspend () -> Unit = {},
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                beforeSignOut()
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
