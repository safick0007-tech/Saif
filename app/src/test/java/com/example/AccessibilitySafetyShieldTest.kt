package com.example

import com.example.core.accessibility.AccessibilitySafetyShield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilitySafetyShieldTest {

    @Test
    fun hardcodedFinancialAndUpiAppsAreBlocked() {
        val blockedPackages = listOf(
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "com.sbi.lotusintouch",
            "com.sbi.yono.lite",
            "com.snapwork.hdfc",
            "com.csam.icici.bank.imobile",
            "com.axis.mobile",
            "com.example.mybank.app",
            "com.secure.wallet.pro",
            "com.company.authenticator",
            "com.safe.passwordmanager"
        )
        blockedPackages.forEach { pkg ->
            val res = AccessibilitySafetyShield.evaluatePackage(pkg)
            assertTrue("Expected $pkg to be blocked", res.isBlocked)
            assertEquals(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS, res.reason)
        }
    }

    @Test
    fun whatsappRegularChatAllowedButPaymentsScreenBlocked() {
        val chatResult = AccessibilitySafetyShield.evaluatePackage(
            packageName = "com.whatsapp",
            className = "com.whatsapp.Conversation"
        )
        assertFalse(chatResult.isBlocked)

        val payResult = AccessibilitySafetyShield.evaluatePackage(
            packageName = "com.whatsapp",
            className = "com.whatsapp.payments.ui.IndiaUpiSendPaymentActivity"
        )
        assertTrue(payResult.isBlocked)
        assertEquals(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS, payResult.reason)
        assertTrue(AccessibilitySafetyShield.isWhatsAppPaymentText("Enter UPI PIN"))
    }

    @Test
    fun customUserExcludedPackagesAreBlocked() {
        val userExcluded = setOf("com.custom.privateapp")
        val res = AccessibilitySafetyShield.evaluatePackage(
            packageName = "com.custom.privateapp",
            userExcludedPackages = userExcluded
        )
        assertTrue(res.isBlocked)
        assertEquals(AccessibilitySafetyShield.USER_SHIELD_STATUS, res.reason)
    }

    @Test
    fun sensitiveClickKeywordsRequireConfirmation() {
        listOf("Send", "Delete item", "Confirm Order", "Submit", "Remove", "Uninstall").forEach { label ->
            assertTrue("Expected confirmation for '$label'", AccessibilitySafetyShield.requiresConfirmation(label))
        }
        assertFalse(AccessibilitySafetyShield.requiresConfirmation("Search"))
        assertFalse(AccessibilitySafetyShield.requiresConfirmation("Play Video"))
    }
}
