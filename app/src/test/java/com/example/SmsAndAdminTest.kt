package com.example

import com.example.data.local.SmsSenderMappingEntity
import com.example.data.model.TransactionType
import com.example.data.remote.AdminClaimEvaluator
import com.example.notifications.reader.ConfidenceLevel
import com.example.notifications.reader.SmsSenderMatcher
import com.example.ui.auth.EmailCooldownTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsAndAdminTest {

    private val sampleMappings = listOf(
        SmsSenderMappingEntity(
            id = "map_combank",
            userId = "user_1",
            senderName = "COMBANK",
            linkedAccountId = "acc_combank",
            enabled = true
        ),
        SmsSenderMappingEntity(
            id = "map_boc",
            userId = "user_1",
            senderName = "BOC",
            linkedAccountId = "acc_boc",
            enabled = true
        ),
        SmsSenderMappingEntity(
            id = "map_hnb",
            userId = "user_1",
            senderName = "HNB",
            linkedAccountId = "acc_hnb",
            enabled = true
        ),
        SmsSenderMappingEntity(
            id = "map_sampath_disabled",
            userId = "user_1",
            senderName = "SAMPATH",
            linkedAccountId = "acc_sampath",
            enabled = false
        )
    )

    @Test
    fun combank_matchesExactNormalizedAndTelecomPrefixSuffix() {
        val exact = SmsSenderMatcher.findMatchingMapping("combank", sampleMappings)
        assertNotNull(exact)
        assertEquals("acc_combank", exact?.linkedAccountId)

        val prefixed = SmsSenderMatcher.findMatchingMapping("LK-COMBANK", sampleMappings)
        assertNotNull(prefixed)
        assertEquals("acc_combank", prefixed?.linkedAccountId)

        val suffixed = SmsSenderMatcher.findMatchingMapping("COMBANK-LK", sampleMappings)
        assertNotNull(suffixed)
        assertEquals("acc_combank", suffixed?.linkedAccountId)
    }

    @Test
    fun boc_matchesAndRoutesToDistinctAccount() {
        val boc = SmsSenderMatcher.findMatchingMapping("  BOC  ", sampleMappings)
        assertNotNull(boc)
        assertEquals("acc_boc", boc?.linkedAccountId)

        val bocPrefixed = SmsSenderMatcher.findMatchingMapping("AD-BOC", sampleMappings)
        assertNotNull(bocPrefixed)
        assertEquals("acc_boc", bocPrefixed?.linkedAccountId)
    }

    @Test
    fun multipleSenders_mapToDistinctFinancialAccounts() {
        val resolved = listOf("COMBANK", "BOC", "HNB").map { sender ->
            SmsSenderMatcher.findMatchingMapping(sender, sampleMappings)?.linkedAccountId
        }
        assertEquals(listOf("acc_combank", "acc_boc", "acc_hnb"), resolved)
        assertEquals(3, resolved.toSet().size)
    }

    @Test
    fun disabledAndUnconfiguredSenders_areIgnored() {
        assertNull(SmsSenderMatcher.findMatchingMapping("SAMPATH", sampleMappings))
        assertNull(SmsSenderMatcher.findMatchingMapping("UNKNOWNBANK", sampleMappings))
        assertNull(SmsSenderMatcher.findMatchingMapping("   ", sampleMappings))
        assertNull(SmsSenderMatcher.findMatchingMapping("DIALOG", sampleMappings))
    }

    @Test
    fun duplicateSmsDedupKey_isDeterministicAndDiffersForDistinctMessages() {
        val baseTime = 1_735_300_020_000L
        val body = "LKR 2,500.00 debited from your card ending 4421 at Keells Super. Ref: 10023"
        val key1 = SmsSenderMatcher.buildSmsDedupKey("COMBANK", body, baseTime)
        val key2 = SmsSenderMatcher.buildSmsDedupKey(" combank ", "  $body  ", baseTime + 15_000L)
        assertEquals(key1, key2)
        assertTrue(key1.startsWith("sms_"))
        assertFalse(key1.contains("4421"))
        assertFalse(key1.contains("Keells"))

        val differentRef = SmsSenderMatcher.buildSmsDedupKey(
            "COMBANK",
            "LKR 2,500.00 debited from your card ending 4421 at Keells Super. Ref: 10024",
            baseTime
        )
        assertNotEquals(key1, differentRef)

        val differentSender = SmsSenderMatcher.buildSmsDedupKey("BOC", body, baseTime)
        assertNotEquals(key1, differentSender)
    }

    @Test
    fun nonTransactionalMessages_otpsAlertsAndAdsAreFilteredOut() {
        val combank = sampleMappings.first { it.senderName == "COMBANK" }
        val nonTxMessages = listOf(
            "Your OTP for online banking login is 482913. Do not share this code.",
            "Security alert: New login detected on your Commercial Bank account from Colombo.",
            "Special Offer! Get 25% discount at selected restaurants with your ComBank Credit Card this weekend.",
            "One time password (OTP) 993812 valid for 3 minutes for transaction of LKR 5,000.00.",
            "Your password has been changed successfully. If this was not you, call our hotline."
        )
        nonTxMessages.forEach { msg ->
            val result = SmsSenderMatcher.parseConfiguredSms(mapping = combank, body = msg)
            assertFalse("Expected non-transaction to be ignored: $msg", result.isTransaction)
        }
    }

    @Test
    fun validBankSms_parsesAmountCurrencyAndType() {
        val combank = sampleMappings.first { it.senderName == "COMBANK" }
        val debit = SmsSenderMatcher.parseConfiguredSms(
            mapping = combank,
            body = "LKR 3,450.00 spent on your card ending 1234 at Cargills Food City."
        )
        assertTrue(debit.isTransaction)
        assertEquals(TransactionType.EXPENSE, debit.type)
        assertEquals("LKR", debit.currency)
        assertEquals(3450.0, debit.amount, 0.01)
        assertTrue(debit.sanitizedSummary.startsWith("SMS (COMBANK):"))

        val boc = sampleMappings.first { it.senderName == "BOC" }
        val credit = SmsSenderMatcher.parseConfiguredSms(
            mapping = boc,
            body = "LKR 125,000.00 credited to your account as salary deposit."
        )
        assertTrue(credit.isTransaction)
        assertEquals(TransactionType.INCOME, credit.type)
        assertEquals("LKR", credit.currency)
        assertEquals(125000.0, credit.amount, 0.01)
    }

    @Test
    fun ambiguousWithdrawalOrTransfer_lowersConfidenceForReviewQueue() {
        val hnb = sampleMappings.first { it.senderName == "HNB" }
        val atm = SmsSenderMatcher.parseConfiguredSms(
            mapping = hnb,
            body = "LKR 10,000.00 debited via ATM withdrawal at Colombo 03."
        )
        assertTrue(atm.isTransaction)
        assertEquals("Cash", atm.paymentMethod)
        assertNotEquals(ConfidenceLevel.HIGH, atm.confidenceLevel)

        val transfer = SmsSenderMatcher.parseConfiguredSms(
            mapping = hnb,
            body = "LKR 15,000.00 debited for fund transfer to account XXXX7890."
        )
        assertTrue(transfer.isTransaction)
        assertEquals("Bank Transfer", transfer.paymentMethod)
        assertNotEquals(ConfidenceLevel.HIGH, transfer.confidenceLevel)
    }

    @Test
    fun validateMapping_rejectsInvalidInputs() {
        assertNotNull(SmsSenderMatcher.validateMapping("", "acc_1"))
        assertNotNull(SmsSenderMatcher.validateMapping("A", "acc_1"))
        assertNotNull(SmsSenderMatcher.validateMapping("COMBANK", ""))
        assertNull(SmsSenderMatcher.validateMapping("COMBANK", "acc_combank"))
    }

    @Test
    fun adminClaimEvaluator_acceptsOnlyVerifiedServerClaims() {
        assertTrue(AdminClaimEvaluator.isAdminClaims(mapOf("admin" to true)))
        assertTrue(AdminClaimEvaluator.isAdminClaims(mapOf("superAdmin" to true)))
        assertTrue(AdminClaimEvaluator.isAdminClaims(mapOf("role" to "super_admin")))
        assertTrue(AdminClaimEvaluator.isAdminClaims(mapOf("role" to "SUPER_ADMIN")))

        assertFalse(AdminClaimEvaluator.isAdminClaims(null))
        assertFalse(AdminClaimEvaluator.isAdminClaims(emptyMap()))
        assertFalse(AdminClaimEvaluator.isAdminClaims(mapOf("role" to "admin")))
        assertFalse(AdminClaimEvaluator.isAdminClaims(mapOf("role" to "user")))
        assertFalse(AdminClaimEvaluator.isAdminClaims(mapOf("admin" to "true")))
        assertFalse(AdminClaimEvaluator.isAdminClaims(mapOf("superAdmin" to "true")))
        assertFalse(
            AdminClaimEvaluator.isAdminClaims(
                mapOf("email" to "admin@prasatek.lk", "role" to "user")
            )
        )
    }

    @Test
    fun adminClaimEvaluator_tracksMustChangePasswordAndBuildsClaimInfo() {
        assertTrue(AdminClaimEvaluator.isMustChangePassword(mapOf("mustChangePassword" to true)))
        assertFalse(AdminClaimEvaluator.isMustChangePassword(mapOf("mustChangePassword" to false)))
        assertFalse(AdminClaimEvaluator.isMustChangePassword(emptyMap()))
        assertFalse(AdminClaimEvaluator.isMustChangePassword(null))

        val info = AdminClaimEvaluator.toClaimInfo(
            claims = mapOf(
                "admin" to true,
                "superAdmin" to true,
                "role" to "super_admin",
                "mustChangePassword" to true
            ),
            signInProvider = "password",
            issuedAtMillis = 1000L,
            expiresAtMillis = 2000L
        )
        assertTrue(info.isAdmin)
        assertTrue(info.claimAdmin)
        assertFalse(info.userDocAdmin)
        assertEquals("custom_claim", info.authorizationSource)
        assertTrue(info.adminFlag)
        assertTrue(info.superAdminFlag)
        assertTrue(info.mustChangePassword)
        assertEquals("super_admin", info.role)
        assertEquals("password", info.signInProvider)
    }

    @Test
    fun adminClaimEvaluator_acceptsSuperadminNoUnderscoreAndProtectedUserDoc() {
        assertTrue(AdminClaimEvaluator.isAdminClaims(mapOf("role" to "superadmin")))
        assertTrue(AdminClaimEvaluator.isAdminClaims(mapOf("role" to "SUPERADMIN")))

        // Protected Firestore users/{uid} document evaluation
        assertTrue(AdminClaimEvaluator.isAdminUserDoc(mapOf("admin" to true, "role" to "superadmin")))
        assertTrue(AdminClaimEvaluator.isAdminUserDoc(mapOf("admin" to true, "role" to "super_admin")))
        assertTrue(AdminClaimEvaluator.isAdminUserDoc(mapOf("admin" to true, "role" to "SUPERADMIN")))

        assertFalse(AdminClaimEvaluator.isAdminUserDoc(null))
        assertFalse(AdminClaimEvaluator.isAdminUserDoc(emptyMap()))
        assertFalse(AdminClaimEvaluator.isAdminUserDoc(mapOf("admin" to true, "role" to "user")))
        assertFalse(AdminClaimEvaluator.isAdminUserDoc(mapOf("admin" to false, "role" to "superadmin")))
        assertFalse(AdminClaimEvaluator.isAdminUserDoc(mapOf("admin" to "true", "role" to "superadmin")))
        assertFalse(AdminClaimEvaluator.isAdminUserDoc(mapOf("role" to "superadmin")))
        assertFalse(AdminClaimEvaluator.isAdminUserDoc(mapOf("email" to "admin@prasatek.lk")))

        // Doc-only admin (matches current Firestore setup)
        val docOnly = AdminClaimEvaluator.toClaimInfo(
            claims = mapOf("email" to "admin@prasatek.lk"),
            userDocData = mapOf("admin" to true, "role" to "superadmin"),
            userDocFound = true
        )
        assertTrue(docOnly.isAdmin)
        assertFalse(docOnly.claimAdmin)
        assertTrue(docOnly.userDocAdmin)
        assertEquals("firestore_user_doc", docOnly.authorizationSource)
        assertEquals("superadmin", docOnly.role)
        assertTrue(docOnly.verified)
        assertFalse(docOnly.isVerifying)

        // Both claim and doc
        val both = AdminClaimEvaluator.toClaimInfo(
            claims = mapOf("admin" to true, "role" to "superadmin"),
            userDocData = mapOf("admin" to true, "role" to "superadmin"),
            userDocFound = true
        )
        assertTrue(both.isAdmin)
        assertEquals("both", both.authorizationSource)

        // Email-only user is strictly denied
        val emailOnly = AdminClaimEvaluator.toClaimInfo(
            claims = mapOf("email" to "admin@prasatek.lk"),
            userDocData = mapOf("admin" to false, "role" to "user"),
            userDocFound = true
        )
        assertFalse(emailOnly.isAdmin)
        assertEquals("none", emailOnly.authorizationSource)
    }

    @Test
    fun emailCooldownTracker_enforces60SecondWindowAndKeyIsolation() {
        EmailCooldownTracker.resetForTest()
        val startMs = 1_735_300_000_000L

        assertEquals(0, EmailCooldownTracker.remainingSeconds("verify_userA", nowMs = startMs))

        EmailCooldownTracker.recordSent("verify_userA", nowMs = startMs)
        assertEquals(60, EmailCooldownTracker.remainingSeconds("verify_userA", nowMs = startMs))
        assertEquals(45, EmailCooldownTracker.remainingSeconds("verify_userA", nowMs = startMs + 15_000L))
        assertEquals(1, EmailCooldownTracker.remainingSeconds("verify_userA", nowMs = startMs + 59_500L))
        assertEquals(0, EmailCooldownTracker.remainingSeconds("verify_userA", nowMs = startMs + 60_000L))
        assertEquals(0, EmailCooldownTracker.remainingSeconds("verify_userA", nowMs = startMs + 90_000L))

        // Different user key is unaffected
        assertEquals(0, EmailCooldownTracker.remainingSeconds("verify_userB", nowMs = startMs + 5_000L))

        // Rate-limit backoff applies 300s (5 minutes)
        EmailCooldownTracker.recordRateLimited("verify_userB", nowMs = startMs)
        assertEquals(300, EmailCooldownTracker.remainingSeconds("verify_userB", nowMs = startMs))
        assertEquals(240, EmailCooldownTracker.remainingSeconds("verify_userB", nowMs = startMs + 60_000L))
        assertEquals(0, EmailCooldownTracker.remainingSeconds("verify_userB", nowMs = startMs + 300_000L))

        // Formatted countdown strings
        assertEquals("5m", EmailCooldownTracker.formatRemaining(300))
        assertEquals("4m 15s", EmailCooldownTracker.formatRemaining(255))
        assertEquals("45s", EmailCooldownTracker.formatRemaining(45))
        assertEquals("0s", EmailCooldownTracker.formatRemaining(-3))

        // In-flight duplicate lock prevents concurrent requests for the same user
        assertTrue(EmailCooldownTracker.tryBeginRequest("verify_userA"))
        assertTrue(EmailCooldownTracker.isInFlight("verify_userA"))
        assertFalse(EmailCooldownTracker.tryBeginRequest("verify_userA"))
        assertTrue(EmailCooldownTracker.tryBeginRequest("verify_userB"))
        EmailCooldownTracker.finishRequest("verify_userA")
        assertFalse(EmailCooldownTracker.isInFlight("verify_userA"))
        assertTrue(EmailCooldownTracker.tryBeginRequest("verify_userA"))

        EmailCooldownTracker.resetForTest()
    }
}


