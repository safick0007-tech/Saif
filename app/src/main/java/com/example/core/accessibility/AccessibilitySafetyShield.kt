package com.example.core.accessibility

import java.util.Locale

data class SafetyCheckResult(
    val isBlocked: Boolean,
    val reason: String = ""
)

object AccessibilitySafetyShield {

    const val FINANCIAL_SHIELD_STATUS = "Safety Shield Active (Financial App Excluded)"
    const val USER_SHIELD_STATUS = "Safety Shield Active (User Excluded App)"
    const val PASSWORD_SHIELD_STATUS = "Safety Shield Active (Sensitive Field Protected)"

    /**
     * Hardcoded, non-removable blocklist of Indian & global banking, UPI, wallet,
     * and password manager apps. Always enforced before any node inspection or click.
     */
    val HARDCODED_BLOCKED_PACKAGES: Set<String> = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay (GPay)
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "in.org.npci.upiapp",                     // BHIM UPI
        "com.snapwork.hdfc",                      // HDFC Bank
        "com.csam.icici.bank.imobile",            // ICICI iMobile
        "com.axis.mobile",                        // Axis Mobile
        "com.sbi.lotusintouch",                   // YONO SBI
        "com.sbi.SBIFreedomPlus",                 // YONO Lite SBI
        "com.dreamplug.androidapp",               // CRED
        "com.mobikwik_new",                       // MobiKwik
        "com.freecharge.android",                 // Freecharge
        "com.paypal.android.p2pmobile",           // PayPal
        "com.venmo",                              // Venmo
        "com.squareup.cash",                      // Cash App
        "com.bKash.customerapp",                  // bKash
        "com.konasl.nagad",                       // Nagad
        "com.google.android.apps.authenticator2", // Google Authenticator
        "com.azure.authenticator",                // Microsoft Authenticator
        "com.authy.authy",                        // Authy
        "com.onepassword.android",                // 1Password
        "com.bitwarden.mobile",                   // Bitwarden
        "com.lastpass.lpandroid",                 // LastPass
        "com.dashlane"                            // Dashlane
    )

    val HARDCODED_BLOCKED_PREFIXES: List<String> = listOf(
        "com.sbi.",
        "com.hdfc.",
        "com.hdfcbank.",
        "com.icicibank.",
        "com.axisbank.",
        "com.kotak.",
        "com.bob.",
        "com.canarabank.",
        "com.pnb.",
        "com.unionbank.",
        "com.chase.",
        "com.wellsfargo.",
        "com.bankofamerica.",
        "com.citi."
    )

    val BLOCKED_PACKAGE_KEYWORDS: List<String> = listOf(
        "bank",
        "pay",
        "upi",
        "wallet",
        "authenticator",
        "password",
        "passkey",
        "netbanking",
        "mobilebanking",
        "creditcard",
        "trading",
        "demat",
        "crypto",
        "binance",
        "coinbase"
    )

    val WHATSAPP_PACKAGES: Set<String> = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b"
    )

    private val WHATSAPP_PAYMENT_HINTS: List<String> = listOf(
        "payment",
        "payments",
        "upi",
        "send money",
        "enter upi pin",
        "upi pin",
        "indiaupi",
        "novi",
        "pay_",
        "paymentactivity",
        "paymenttransaction"
    )

    /**
     * Keywords for irreversible or sensitive UI elements that ALWAYS require
     * explicit user confirmation before clicking.
     */
    val SENSITIVE_CLICK_KEYWORDS: List<String> = listOf(
        "send",
        "delete",
        "confirm",
        "submit",
        "remove",
        "uninstall",
        "erase",
        "clear all",
        "reset",
        "pay",
        "transfer",
        "purchase",
        "buy now",
        "checkout",
        "approve",
        "allow all",
        "grant",
        "deactivate",
        "close account",
        "পাঠাও",
        "মুছুন",
        "নিশ্চিত",
        "আনইনস্টল"
    )

    fun evaluatePackage(
        packageName: String?,
        className: String? = null,
        userExcludedPackages: Set<String> = emptySet()
    ): SafetyCheckResult {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return SafetyCheckResult(false)
        val pkgLower = pkg.lowercase(Locale.ROOT)
        val clsLower = className?.trim()?.lowercase(Locale.ROOT).orEmpty()

        // 1. Exact hardcoded financial / password-manager packages
        if (HARDCODED_BLOCKED_PACKAGES.any { it.equals(pkg, ignoreCase = true) }) {
            return SafetyCheckResult(true, FINANCIAL_SHIELD_STATUS)
        }

        // 2. Hardcoded financial package prefixes (e.g., com.sbi.*)
        if (HARDCODED_BLOCKED_PREFIXES.any { pkgLower.startsWith(it) }) {
            return SafetyCheckResult(true, FINANCIAL_SHIELD_STATUS)
        }

        // 3. Keyword-based financial / authenticator / password heuristic
        if (BLOCKED_PACKAGE_KEYWORDS.any { kw -> pkgLower.contains(kw) }) {
            return SafetyCheckResult(true, FINANCIAL_SHIELD_STATUS)
        }

        // 4. WhatsApp Payments screen check via Activity/Window class name
        if (pkgLower in WHATSAPP_PACKAGES && clsLower.isNotEmpty()) {
            if (WHATSAPP_PAYMENT_HINTS.any { hint -> clsLower.contains(hint) }) {
                return SafetyCheckResult(true, FINANCIAL_SHIELD_STATUS)
            }
        }

        // 5. User-customized excluded apps list
        if (userExcludedPackages.any { it.equals(pkg, ignoreCase = true) }) {
            return SafetyCheckResult(true, USER_SHIELD_STATUS)
        }

        return SafetyCheckResult(false)
    }

    fun isWhatsAppPaymentText(visibleText: String?): Boolean {
        val lower = visibleText?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (lower.isEmpty()) return false
        return WHATSAPP_PAYMENT_HINTS.any { hint -> lower.contains(hint) }
    }

    fun requiresConfirmation(targetQuery: String, matchedNodeLabel: String? = null): Boolean {
        val combined = "$targetQuery ${matchedNodeLabel.orEmpty()}".lowercase(Locale.ROOT)
        return SENSITIVE_CLICK_KEYWORDS.any { kw ->
            val escaped = Regex.escape(kw)
            Regex("(^|\\W)$escaped($|\\W)").containsMatchIn(combined) || combined.contains(kw)
        }
    }

    fun displaySummaryForHardcodedShield(): List<Pair<String, String>> = listOf(
        "Google Pay (GPay)" to "com.google.android.apps.nbu.paisa.user",
        "PhonePe" to "com.phonepe.app",
        "Paytm" to "net.one97.paytm",
        "BHIM UPI" to "in.org.npci.upiapp",
        "SBI Banking Suite" to "com.sbi.*",
        "HDFC Bank" to "com.snapwork.hdfc",
        "ICICI iMobile" to "com.csam.icici.bank.imobile",
        "Axis Mobile" to "com.axis.mobile",
        "WhatsApp Payments" to "com.whatsapp (Payments / UPI Screens)",
        "Keyword Guard" to "bank, pay, upi, wallet, authenticator, password"
    )
}
