package com.example.data.remote

import android.util.Log
import com.example.data.local.PendingSyncOpEntity
import com.example.data.model.SyncOpStatus
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.tasks.await
import kotlin.math.min

enum class SyncErrorDisposition {
    PERMANENT_FAILURE,
    TRANSIENT_RETRY
}

data class SyncErrorAnalysis(
    val code: String,
    val disposition: SyncErrorDisposition,
    val userFriendlyMessage: String
)

object SyncErrorClassifier {
    private const val MAX_AUTO_RETRIES = 6

    fun analyze(error: Throwable): SyncErrorAnalysis {
        val fsEx = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        val fsCode = fsEx?.code
        return when (fsCode) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> SyncErrorAnalysis(
                code = "PERMISSION_DENIED",
                disposition = SyncErrorDisposition.PERMANENT_FAILURE,
                userFriendlyMessage = "Permission denied by Firestore security rules. Verify sign-in session and tap Retry."
            )
            FirebaseFirestoreException.Code.UNAUTHENTICATED -> SyncErrorAnalysis(
                code = "UNAUTHENTICATED",
                disposition = SyncErrorDisposition.PERMANENT_FAILURE,
                userFriendlyMessage = "Sign-in session expired. Sign in again and tap Retry."
            )
            FirebaseFirestoreException.Code.INVALID_ARGUMENT -> SyncErrorAnalysis(
                code = "INVALID_ARGUMENT",
                disposition = SyncErrorDisposition.PERMANENT_FAILURE,
                userFriendlyMessage = "Document validation failed on server schema."
            )
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED -> SyncErrorAnalysis(
                code = fsCode.name,
                disposition = SyncErrorDisposition.TRANSIENT_RETRY,
                userFriendlyMessage = "Temporary network/server issue (${fsCode.name}). Will retry automatically."
            )
            else -> SyncErrorAnalysis(
                code = fsCode?.name ?: error.javaClass.simpleName.uppercase().take(32),
                disposition = SyncErrorDisposition.TRANSIENT_RETRY,
                userFriendlyMessage = "Sync interrupted cleanly; queued for retry."
            )
        }
    }

    fun analyzeWithContext(
        error: Throwable,
        collectionName: String,
        documentId: String
    ): SyncErrorAnalysis {
        val base = analyze(error)
        return base.copy(
            userFriendlyMessage = "[${base.code}] $collectionName/$documentId: ${base.userFriendlyMessage}"
        )
    }

    fun computeBackoffDelayMillis(retryCount: Int): Long {
        val clamped = retryCount.coerceIn(0, 6)
        return min(300_000L, 2_000L * (1L shl clamped))
    }

    fun nextOpStateOnFailure(
        op: PendingSyncOpEntity,
        error: Throwable,
        nowMillis: Long = System.currentTimeMillis()
    ): PendingSyncOpEntity {
        val analysis = analyzeWithContext(error, op.collectionName, op.documentId)
        val nextRetries = op.retryCount + 1
        val isTerminal = analysis.disposition == SyncErrorDisposition.PERMANENT_FAILURE ||
            nextRetries >= MAX_AUTO_RETRIES
        val nextStatus = if (isTerminal) SyncOpStatus.FAILED.value else SyncOpStatus.PENDING.value
        val nextRetryAt = if (isTerminal) 0L else nowMillis + computeBackoffDelayMillis(op.retryCount)
        return op.copy(
            retryCount = nextRetries,
            lastError = analysis.userFriendlyMessage,
            status = nextStatus,
            errorCode = analysis.code,
            lastAttemptAtMillis = nowMillis,
            nextRetryAtMillis = nextRetryAt
        )
    }

    /**
     * Checks remote document existence first so repeat-CREATE operations after sign-out/re-login
     * safely dispatch `.update(updateMap)` (avoiding `createdAt`/`userId` overwrite rules -> PERMISSION_DENIED).
     * Also repairs legacy documents missing `createdAt` or `userId`.
     */
    suspend fun pushIdempotent(
        docRef: DocumentReference,
        createMap: Map<String, Any>,
        updateMap: Map<String, Any>
    ) {
        val snapshot = docRef.get().await()
        if (!snapshot.exists()) {
            docRef.set(createMap).await()
        } else {
            val hasCreatedAt = snapshot.contains("createdAt") && snapshot.get("createdAt") != null
            val expectedUid = createMap["userId"] as? String
            val hasMatchingOwner = expectedUid.isNullOrBlank() || snapshot.getString("userId") == expectedUid
            if (!hasCreatedAt || !hasMatchingOwner) {
                val repairMap = updateMap.toMutableMap().apply {
                    if (!hasMatchingOwner && expectedUid != null) put("userId", expectedUid)
                    if (!hasCreatedAt) put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
                }
                docRef.update(repairMap).await()
            } else {
                docRef.update(updateMap).await()
            }
        }
    }

    fun logSafeSyncDiagnostic(tag: String, message: String) {
        Log.i(tag, message)
    }
}
