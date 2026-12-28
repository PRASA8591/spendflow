package com.example.data.remote

import com.example.BuildConfig
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.SupportedCurrency
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.UUID

/**
 * Pure, unit-testable evaluator for Firebase Auth JWT custom claims and the matching
 * server-protected Firestore users/{uid} authorization document.
 * Never grants admin access based solely on email address, UI flags, or plain strings.
 */
object AdminClaimEvaluator {
    private val ACCEPTED_SUPER_ADMIN_ROLES = setOf("super_admin", "superadmin")

    fun isAdminClaims(claims: Map<String, Any?>?): Boolean {
        if (claims == null) return false
        val adminFlag = claims["admin"] == true
        val superAdminFlag = claims["superAdmin"] == true
        val roleClaim = (claims["role"] as? String)?.trim()?.lowercase()
        return adminFlag || superAdminFlag || roleClaim in ACCEPTED_SUPER_ADMIN_ROLES
    }

    fun isAdminUserDoc(data: Map<String, Any?>?): Boolean {
        if (data == null) return false
        val adminFlag = data["admin"] == true
        val role = (data["role"] as? String)?.trim()?.lowercase()
        return adminFlag && role in ACCEPTED_SUPER_ADMIN_ROLES
    }

    fun resolveAuthorizationSource(claimAdmin: Boolean, userDocAdmin: Boolean): String {
        return when {
            claimAdmin && userDocAdmin -> "both"
            claimAdmin -> "custom_claim"
            userDocAdmin -> "firestore_user_doc"
            else -> "none"
        }
    }

    fun isMustChangePassword(claims: Map<String, Any?>?): Boolean {
        return claims?.get("mustChangePassword") == true
    }

    fun toClaimInfo(
        claims: Map<String, Any?>?,
        signInProvider: String = "",
        issuedAtMillis: Long = 0L,
        expiresAtMillis: Long = 0L,
        userDocData: Map<String, Any?>? = null,
        userDocFound: Boolean = false,
        userDocError: String? = null
    ): AdminClaimInfo {
        val claimIsAdmin = isAdminClaims(claims)
        val docIsAdmin = isAdminUserDoc(userDocData)
        val isAdmin = claimIsAdmin || docIsAdmin
        val rawClaimRole = (claims?.get("role") as? String)?.trim().orEmpty()
        val rawDocRole = (userDocData?.get("role") as? String)?.trim().orEmpty()
        val effectiveRole = when {
            rawClaimRole.isNotBlank() && claimIsAdmin -> rawClaimRole
            rawDocRole.isNotBlank() && docIsAdmin -> rawDocRole
            rawClaimRole.isNotBlank() -> rawClaimRole
            rawDocRole.isNotBlank() -> rawDocRole
            isAdmin -> "superadmin"
            else -> "user"
        }
        return AdminClaimInfo(
            isAdmin = isAdmin,
            claimAdmin = claimIsAdmin,
            userDocAdmin = docIsAdmin,
            userDocFound = userDocFound,
            userDocRole = rawDocRole,
            userDocError = userDocError,
            authorizationSource = resolveAuthorizationSource(claimIsAdmin, docIsAdmin),
            role = effectiveRole,
            adminFlag = claims?.get("admin") == true,
            superAdminFlag = claims?.get("superAdmin") == true,
            mustChangePassword = isMustChangePassword(claims),
            signInProvider = signInProvider,
            issuedAtMillis = issuedAtMillis,
            expiresAtMillis = expiresAtMillis,
            verifiedAtMillis = System.currentTimeMillis(),
            verified = true,
            isVerifying = false
        )
    }
}

data class AdminClaimInfo(
    val isAdmin: Boolean = false,
    val claimAdmin: Boolean = false,
    val userDocAdmin: Boolean = false,
    val userDocFound: Boolean = false,
    val userDocRole: String = "",
    val userDocError: String? = null,
    val authorizationSource: String = "none", // "both" | "custom_claim" | "firestore_user_doc" | "none"
    val role: String = "user",
    val adminFlag: Boolean = false,
    val superAdminFlag: Boolean = false,
    val mustChangePassword: Boolean = false,
    val signInProvider: String = "",
    val issuedAtMillis: Long = 0L,
    val expiresAtMillis: Long = 0L,
    val verifiedAtMillis: Long = 0L,
    val verified: Boolean = false,
    val isVerifying: Boolean = false,
    val emailVerified: Boolean = false
)

data class DirectoryUser(
    val uid: String = "",
    val displayName: String = "PrasaTek SpendFlow User",
    val email: String = "",
    val emailVerified: Boolean? = null,
    val baseCurrency: String = DEFAULT_BASE_CURRENCY,
    val accountStatus: String = "active",
    val suspendedReason: String = "",
    val roleNote: String = "",
    val mustChangePassword: Boolean = false,
    val platform: String = "android",
    val appVersion: String = "",
    val syncHealth: String = "healthy",
    val createdAtMillis: Long = 0L,
    val lastSeenAtMillis: Long = 0L
)

data class AdminEmailDeliveryLog(
    val id: String = "",
    val type: String = "",
    val recipientMasked: String = "",
    val provider: String = "",
    val accepted: Boolean = false,
    val statusCode: Int? = null,
    val errorSummary: String? = null,
    val createdAtMillis: Long = 0L
)

data class SystemFeatureFlags(
    val smsDetectionEnabled: Boolean = true,
    val aiAssistantEnabled: Boolean = true,
    val multiCurrencyEnabled: Boolean = true
)

data class SystemConfigData(
    val maintenanceMode: Boolean = false,
    val maintenanceMessage: String = "System operational.",
    val allowNewSignups: Boolean = true,
    val minSupportedVersion: String = BuildConfig.VERSION_NAME,
    val defaultCurrency: String = DEFAULT_BASE_CURRENCY,
    val featureFlags: SystemFeatureFlags = SystemFeatureFlags(),
    val updatedAtMillis: Long = 0L
)

data class AdminAnnouncement(
    val id: String = "",
    val title: String = "",
    val body: String = "",
    val severity: String = "info",
    val active: Boolean = true,
    val createdByUid: String = "",
    val updatedAtMillis: Long = 0L
)

data class AdminAuditLog(
    val id: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val action: String = "",
    val target: String = "",
    val summary: String = "",
    val createdAtMillis: Long = 0L
)

/**
 * Metadata-only repository for role verification, platform configuration, announcements,
 * user directory status, and immutable append-only audit logging.
 *
 * Strictly NEVER reads or writes users' private financial subcollections (/users/{uid}/...).
 */
class AdminRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth
) {
    /**
     * Verifies administrator authorization for the authenticated Firebase UID using:
     * 1. Firebase Auth JWT custom claims (preferred server-side mechanism)
     * 2. Matching server-protected Firestore users/{uid} document ({ admin: true, role: "superadmin" })
     *
     * Never grants admin access based solely on email address.
     */
    suspend fun verifyCurrentClaims(forceRefresh: Boolean = true): AdminClaimInfo {
        val user = auth.currentUser ?: return AdminClaimInfo(verified = true, isVerifying = false)

        // 1. Check JWT custom claims (force-refresh first, fallback to cached token if offline)
        var claimsMap: Map<String, Any?>? = null
        var signInProvider = ""
        var issuedAtMillis = 0L
        var expiresAtMillis = 0L
        try {
            val res = user.getIdToken(forceRefresh).await()
            claimsMap = res.claims
            signInProvider = res.signInProvider.orEmpty()
            issuedAtMillis = res.issuedAtTimestamp * 1000L
            expiresAtMillis = res.expirationTimestamp * 1000L
        } catch (_: Exception) {
            if (forceRefresh) {
                runCatching {
                    val cached = user.getIdToken(false).await()
                    claimsMap = cached.claims
                    signInProvider = cached.signInProvider.orEmpty()
                    issuedAtMillis = cached.issuedAtTimestamp * 1000L
                    expiresAtMillis = cached.expirationTimestamp * 1000L
                }
            }
        }

        // 2. Check server-protected root users/{uid} Firestore document for exact authenticated UID
        var userDocData: Map<String, Any?>? = null
        var userDocFound = false
        var userDocError: String? = null
        try {
            val docSnap = db.collection("users").document(user.uid).get().await()
            if (docSnap.exists() && docSnap.id == user.uid) {
                userDocFound = true
                userDocData = docSnap.data
            }
        } catch (err: Exception) {
            userDocError = err.localizedMessage?.take(120) ?: "Unable to verify users/${user.uid}"
        }

        return AdminClaimEvaluator.toClaimInfo(
            claims = claimsMap,
            signInProvider = signInProvider,
            issuedAtMillis = issuedAtMillis,
            expiresAtMillis = expiresAtMillis,
            userDocData = userDocData,
            userDocFound = userDocFound,
            userDocError = userDocError
        ).copy(emailVerified = user.isEmailVerified)
    }

    suspend fun syncCurrentUserDirectory(
        displayName: String,
        baseCurrency: String,
        syncHealth: String = "healthy"
    ) {
        val user = auth.currentUser ?: return
        val uid = user.uid
        val ref = db.collection("userDirectory").document(uid)
        val snap = ref.get().await()
        val cleanName = displayName.trim().ifBlank { user.displayName ?: "PrasaTek SpendFlow User" }.take(80)
        val cleanCurrency = SupportedCurrency.fromCode(baseCurrency).code
        val email = user.email?.trim()?.take(160).orEmpty()
        val cleanHealth = syncHealth.trim().ifBlank { "healthy" }.take(40)

        if (snap.exists()) {
            val update = mutableMapOf<String, Any>(
                "displayName" to cleanName,
                "baseCurrency" to cleanCurrency,
                "emailVerified" to user.isEmailVerified,
                "platform" to "android",
                "appVersion" to BuildConfig.VERSION_NAME.take(24),
                "syncHealth" to cleanHealth,
                "lastSeenAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (email.isNotBlank()) update["email"] = email
            if (snap.getTimestamp("createdAt") == null) update["createdAt"] = FieldValue.serverTimestamp()
            if (snap.getString("userId").isNullOrBlank()) update["userId"] = uid
            ref.update(update).await()
        } else {
            val create = mutableMapOf<String, Any>(
                "userId" to uid,
                "displayName" to cleanName,
                "baseCurrency" to cleanCurrency,
                "emailVerified" to user.isEmailVerified,
                "accountStatus" to "active",
                "platform" to "android",
                "appVersion" to BuildConfig.VERSION_NAME.take(24),
                "syncHealth" to cleanHealth,
                "lastSeenAt" to FieldValue.serverTimestamp(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (email.isNotBlank()) create["email"] = email
            ref.set(create).await()
        }
    }

    fun observeOwnDirectoryEntry(uid: String): Flow<DirectoryUser?> = callbackFlow {
        if (uid.isBlank()) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        val reg: ListenerRegistration = db.collection("userDirectory").document(uid)
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                trySend(snap?.takeIf { it.exists() }?.let(::mapDirectoryUser))
            }
        awaitClose { reg.remove() }
    }

    fun observeSystemConfig(): Flow<SystemConfigData> = callbackFlow {
        val reg = db.collection("systemConfig").document("main")
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                if (snap == null || !snap.exists()) {
                    trySend(SystemConfigData())
                    return@addSnapshotListener
                }
                val flagsRaw = snap.get("featureFlags") as? Map<*, *>
                val flags = SystemFeatureFlags(
                    smsDetectionEnabled = flagsRaw?.get("smsDetectionEnabled") as? Boolean ?: true,
                    aiAssistantEnabled = flagsRaw?.get("aiAssistantEnabled") as? Boolean ?: true,
                    multiCurrencyEnabled = flagsRaw?.get("multiCurrencyEnabled") as? Boolean ?: true
                )
                trySend(
                    SystemConfigData(
                        maintenanceMode = snap.getBoolean("maintenanceMode") ?: false,
                        maintenanceMessage = snap.getString("maintenanceMessage") ?: "System operational.",
                        allowNewSignups = snap.getBoolean("allowNewSignups") ?: true,
                        minSupportedVersion = snap.getString("minSupportedVersion") ?: BuildConfig.VERSION_NAME,
                        defaultCurrency = snap.getString("defaultCurrency") ?: DEFAULT_BASE_CURRENCY,
                        featureFlags = flags,
                        updatedAtMillis = snap.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                    )
                )
            }
        awaitClose { reg.remove() }
    }

    fun observeAnnouncements(): Flow<List<AdminAnnouncement>> = callbackFlow {
        val reg = db.collection("adminAnnouncements")
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val items = snap?.documents.orEmpty().map { d ->
                    AdminAnnouncement(
                        id = d.id,
                        title = d.getString("title").orEmpty(),
                        body = d.getString("body").orEmpty(),
                        severity = d.getString("severity") ?: "info",
                        active = d.getBoolean("active") ?: true,
                        createdByUid = d.getString("createdByUid").orEmpty(),
                        updatedAtMillis = d.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                    )
                }.sortedByDescending { it.updatedAtMillis }
                trySend(items)
            }
        awaitClose { reg.remove() }
    }

    fun observeAdminDirectory(): Flow<List<DirectoryUser>> = callbackFlow {
        val reg = db.collection("userDirectory")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val users = snap?.documents.orEmpty()
                    .map(::mapDirectoryUser)
                    .sortedByDescending { it.lastSeenAtMillis }
                trySend(users)
            }
        awaitClose { reg.remove() }
    }

    fun observeAuditLogs(): Flow<List<AdminAuditLog>> = callbackFlow {
        val reg = db.collection("auditLogs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(150)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val logs = snap?.documents.orEmpty().map { d ->
                    AdminAuditLog(
                        id = d.id,
                        actorUid = d.getString("actorUid").orEmpty(),
                        actorEmail = d.getString("actorEmail").orEmpty(),
                        action = d.getString("action").orEmpty(),
                        target = d.getString("target").orEmpty(),
                        summary = d.getString("summary").orEmpty(),
                        createdAtMillis = d.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                    )
                }
                trySend(logs)
            }
        awaitClose { reg.remove() }
    }

    fun observeEmailDeliveryLogs(): Flow<List<AdminEmailDeliveryLog>> = callbackFlow {
        val reg = db.collection("emailDeliveryLogs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val logs = snap?.documents.orEmpty().map { d ->
                    AdminEmailDeliveryLog(
                        id = d.id,
                        type = d.getString("type").orEmpty(),
                        recipientMasked = d.getString("recipientMasked").orEmpty(),
                        provider = d.getString("provider").orEmpty(),
                        accepted = d.getBoolean("accepted") ?: false,
                        statusCode = d.getLong("statusCode")?.toInt(),
                        errorSummary = d.getString("errorSummary"),
                        createdAtMillis = d.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                    )
                }
                trySend(logs)
            }
        awaitClose { reg.remove() }
    }

    suspend fun completeForcedPasswordChange(newPassword: String) {
        val user = requireCurrentUser()
        user.updatePassword(newPassword).await()
        db.collection("userDirectory").document(user.uid).update(
            mapOf(
                "mustChangePassword" to false,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        if (verifyCurrentClaims(forceRefresh = false).isAdmin) {
            runCatching {
                writeAuditLog("ADMIN_PASSWORD_CHANGED", user.uid, "Updated initial password securely")
            }
        }
    }

    suspend fun updateUserStatus(target: DirectoryUser, nextStatus: String, reason: String) {
        val actor = requireCurrentUser()
        if (target.uid == actor.uid && nextStatus == "suspended") {
            throw IllegalStateException("You cannot suspend your own administrator account.")
        }
        val status = if (nextStatus == "suspended") "suspended" else "active"
        val cleanReason = if (status == "suspended") {
            reason.trim().ifBlank { "Suspended by administrator" }.take(240)
        } else {
            ""
        }
        db.collection("userDirectory").document(target.uid).update(
            mapOf(
                "accountStatus" to status,
                "suspendedReason" to cleanReason,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        writeAuditLog(
            action = if (status == "suspended") "USER_SUSPEND" else "USER_REACTIVATE",
            target = target.uid,
            summary = "${if (status == "suspended") "Suspended" else "Reactivated"} ${target.email.ifBlank { target.displayName }}"
        )
    }

    suspend fun updateUserRoleNote(target: DirectoryUser, roleNote: String) {
        requireCurrentUser()
        db.collection("userDirectory").document(target.uid).update(
            mapOf(
                "roleNote" to roleNote.trim().take(60),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        writeAuditLog(
            action = "USER_NOTE_UPDATE",
            target = target.uid,
            summary = "Updated admin label for ${target.email.ifBlank { target.uid }}"
        )
    }

    suspend fun deleteDirectoryEntry(target: DirectoryUser) {
        val actor = requireCurrentUser()
        if (target.uid == actor.uid) {
            throw IllegalStateException("You cannot remove your own directory entry.")
        }
        db.collection("userDirectory").document(target.uid).delete().await()
        writeAuditLog(
            action = "USER_DIRECTORY_DELETE",
            target = target.uid,
            summary = "Removed directory metadata for ${target.email.ifBlank { target.uid }}"
        )
    }

    suspend fun sendPasswordResetInstructions(email: String) {
        val cleanEmail = email.trim()
        require(cleanEmail.contains("@")) { "This user does not have a valid email address." }
        auth.sendPasswordResetEmail(cleanEmail).await()
        writeAuditLog(
            action = "PASSWORD_RESET_EMAIL",
            target = cleanEmail,
            summary = "Sent password reset instructions to $cleanEmail"
        )
    }

    suspend fun saveSystemConfig(config: SystemConfigData) {
        val actor = requireCurrentUser()
        val payload = mapOf(
            "maintenanceMode" to config.maintenanceMode,
            "maintenanceMessage" to config.maintenanceMessage.trim().ifBlank { "System operational." }.take(400),
            "allowNewSignups" to config.allowNewSignups,
            "minSupportedVersion" to config.minSupportedVersion.trim().ifBlank { BuildConfig.VERSION_NAME }.take(24),
            "defaultCurrency" to SupportedCurrency.fromCode(config.defaultCurrency).code,
            "featureFlags" to mapOf(
                "smsDetectionEnabled" to config.featureFlags.smsDetectionEnabled,
                "aiAssistantEnabled" to config.featureFlags.aiAssistantEnabled,
                "multiCurrencyEnabled" to config.featureFlags.multiCurrencyEnabled
            ),
            "updatedByUid" to actor.uid,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        val ref = db.collection("systemConfig").document("main")
        if (ref.get().await().exists()) {
            ref.update(payload).await()
        } else {
            ref.set(payload).await()
        }
        writeAuditLog(
            action = "SYSTEM_CONFIG_UPDATE",
            target = "systemConfig/main",
            summary = "maintenance=${config.maintenanceMode}, signups=${config.allowNewSignups}, smsFlag=${config.featureFlags.smsDetectionEnabled}, aiFlag=${config.featureFlags.aiAssistantEnabled}"
        )
    }

    suspend fun saveAnnouncement(announcement: AdminAnnouncement) {
        val actor = requireCurrentUser()
        val title = announcement.title.trim().take(100)
        val body = announcement.body.trim().take(500)
        require(title.isNotBlank() && body.isNotBlank()) { "Announcement title and message are required." }
        val severity = announcement.severity.takeIf { it in listOf("info", "warn", "success") } ?: "info"
        val id = announcement.id.ifBlank { "ann_${UUID.randomUUID().toString().replace("-", "").take(16)}" }
        val ref = db.collection("adminAnnouncements").document(id)
        if (ref.get().await().exists()) {
            ref.update(
                mapOf(
                    "title" to title,
                    "body" to body,
                    "severity" to severity,
                    "active" to announcement.active,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog("ANNOUNCEMENT_UPDATE", id, "Updated announcement: $title (active=${announcement.active})")
        } else {
            ref.set(
                mapOf(
                    "title" to title,
                    "body" to body,
                    "severity" to severity,
                    "active" to announcement.active,
                    "createdByUid" to actor.uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog("ANNOUNCEMENT_CREATE", id, "Created announcement: $title")
        }
    }

    suspend fun deleteAnnouncement(announcement: AdminAnnouncement) {
        db.collection("adminAnnouncements").document(announcement.id).delete().await()
        writeAuditLog("ANNOUNCEMENT_DELETE", announcement.id, "Deleted announcement: ${announcement.title}")
    }

    private suspend fun writeAuditLog(action: String, target: String, summary: String) {
        val actor = requireCurrentUser()
        val id = "log_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val payload = mutableMapOf<String, Any>(
            "actorUid" to actor.uid,
            "action" to action.take(64),
            "target" to target.take(160),
            "summary" to summary.take(400),
            "createdAt" to FieldValue.serverTimestamp()
        )
        actor.email?.trim()?.takeIf { it.isNotBlank() }?.let { payload["actorEmail"] = it.take(160) }
        db.collection("auditLogs").document(id).set(payload).await()
    }

    private fun requireCurrentUser(): FirebaseUser {
        return auth.currentUser ?: throw IllegalStateException("Please sign in first.")
    }

    private fun mapDirectoryUser(d: com.google.firebase.firestore.DocumentSnapshot): DirectoryUser {
        return DirectoryUser(
            uid = d.id,
            displayName = d.getString("displayName").orEmpty().ifBlank { "PrasaTek SpendFlow User" },
            email = d.getString("email").orEmpty(),
            emailVerified = if (d.contains("emailVerified")) d.getBoolean("emailVerified") else null,
            baseCurrency = d.getString("baseCurrency") ?: DEFAULT_BASE_CURRENCY,
            accountStatus = d.getString("accountStatus") ?: "active",
            suspendedReason = d.getString("suspendedReason").orEmpty(),
            roleNote = d.getString("roleNote").orEmpty(),
            mustChangePassword = d.getBoolean("mustChangePassword") ?: false,
            platform = d.getString("platform") ?: "unknown",
            appVersion = d.getString("appVersion").orEmpty(),
            syncHealth = d.getString("syncHealth") ?: "healthy",
            createdAtMillis = d.getTimestamp("createdAt")?.toDate()?.time ?: 0L,
            lastSeenAtMillis = d.getTimestamp("lastSeenAt")?.toDate()?.time ?: 0L
        )
    }
}
