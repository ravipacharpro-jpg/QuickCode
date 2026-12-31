package dev.quickcode.mobile.data.phone

internal data class UiNodeSnapshot(
    val index: Int,
    val label: String,
    val viewId: String,
    val className: String,
    val packageName: String,
    val bounds: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val isPassword: Boolean,
)

internal enum class HandoffCategory(val title: String) {
    PASSWORD("Password / Credential Entry"),
    PAYMENT("Payment / Checkout Confirmation"),
    CAPTCHA("CAPTCHA / Anti-Bot Verification"),
    PERMISSION("Android System Permission Dialog"),
}

internal data class HandoffCheckResult(
    val category: HandoffCategory,
    val reason: String,
)

/**
 * Pure JVM-testable sensitivity detector so autonomous Find->Act->Prove refuses
 * automated interaction and raises a clear user hand-over prompt instead.
 */
internal object SensitivityGuard {
    private val paymentKeywords = listOf(
        "pay now", "confirm payment", "complete purchase", "google pay", "gpay",
        "upi pin", "enter pin", "cvv", "card number", "checkout", "subscribe for",
        "one-tap buy", "authorize payment",
    )
    private val captchaKeywords = listOf(
        "i'm not a robot", "i am not a robot", "recaptcha", "hcaptcha",
        "verify you are human", "security check", "turnstile", "captcha",
    )
    private val passwordKeywords = listOf(
        "enter password", "current password", "new password", "passcode",
        "2-step verification", "authenticator code",
    )
    private val otpWordRegex = Regex("""\b(?:otp|one-time password|verification code)\b""")
    private val permissionPackages = setOf(
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.oplus.securitypermission",
        "com.coloros.securitypermission",
    )

    fun detectScreenHandoff(foregroundPkg: String, nodes: List<UiNodeSnapshot>): HandoffCheckResult? {
        if (foregroundPkg in permissionPackages) {
            return HandoffCheckResult(
                category = HandoffCategory.PERMISSION,
                reason = "System permission dialog ($foregroundPkg) requires manual user confirmation.",
            )
        }
        val combinedText = nodes.joinToString(" | ") { "${it.label} ${it.viewId}" }.lowercase()

        for (kw in captchaKeywords) {
            if (combinedText.contains(kw)) {
                return HandoffCheckResult(
                    category = HandoffCategory.CAPTCHA,
                    reason = "CAPTCHA / human verification detected (\"$kw\"); handed over to user.",
                )
            }
        }
        for (kw in paymentKeywords) {
            if (combinedText.contains(kw)) {
                return HandoffCheckResult(
                    category = HandoffCategory.PAYMENT,
                    reason = "Payment / checkout screen detected (\"$kw\"); handed over to user.",
                )
            }
        }
        if (nodes.any { it.isPassword }) {
            return HandoffCheckResult(
                category = HandoffCategory.PASSWORD,
                reason = "Password input field detected on screen; handed over to user.",
            )
        }
        for (kw in passwordKeywords) {
            if (combinedText.contains(kw)) {
                return HandoffCheckResult(
                    category = HandoffCategory.PASSWORD,
                    reason = "Credential screen detected (\"$kw\"); handed over to user.",
                )
            }
        }
        if (otpWordRegex.containsMatchIn(combinedText)) {
            return HandoffCheckResult(
                category = HandoffCategory.PASSWORD,
                reason = "OTP verification screen detected; handed over to user.",
            )
        }
        return null
    }

    fun isTargetSensitive(node: UiNodeSnapshot): HandoffCheckResult? {
        if (node.isPassword) {
            return HandoffCheckResult(
                category = HandoffCategory.PASSWORD,
                reason = "Target node #${node.index} is a password field; requires manual entry.",
            )
        }
        val hay = "${node.label} ${node.viewId}".lowercase()
        paymentKeywords.firstOrNull { hay.contains(it) }?.let { kw ->
            return HandoffCheckResult(
                category = HandoffCategory.PAYMENT,
                reason = "Target node #${node.index} triggers payment action (\"$kw\"); handed over to user.",
            )
        }
        captchaKeywords.firstOrNull { hay.contains(it) }?.let { kw ->
            return HandoffCheckResult(
                category = HandoffCategory.CAPTCHA,
                reason = "Target node #${node.index} is a CAPTCHA gate (\"$kw\"); handed over to user.",
            )
        }
        return null
    }
}
