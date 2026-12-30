package dev.quickcode.mobile

import dev.quickcode.mobile.data.phone.HandoffCategory
import dev.quickcode.mobile.data.phone.SensitivityGuard
import dev.quickcode.mobile.data.phone.UiNodeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensitivityGuardTest {

    private fun node(
        index: Int = 0,
        label: String = "",
        viewId: String = "",
        pkg: String = "com.example.app",
        isPassword: Boolean = false,
    ) = UiNodeSnapshot(
        index = index,
        label = label,
        viewId = viewId,
        className = "android.widget.TextView",
        packageName = pkg,
        bounds = "[0,0][100,100]",
        clickable = true,
        editable = isPassword,
        scrollable = false,
        focused = false,
        isPassword = isPassword,
    )

    @Test
    fun detectsPasswordFieldAndRaisesHandoff() {
        val h = SensitivityGuard.detectScreenHandoff("com.example.app", listOf(node(0, "Email"), node(1, "Password", isPassword = true)))
        assertEquals(HandoffCategory.PASSWORD, h?.category)
    }

    @Test
    fun detectsPaymentCheckoutScreenAndRaisesHandoff() {
        val h = SensitivityGuard.detectScreenHandoff("com.android.vending", listOf(node(0, "Google Play"), node(1, "One-tap buy")))
        assertEquals(HandoffCategory.PAYMENT, h?.category)
    }

    @Test
    fun detectsCaptchaGateAndPermissionDialog() {
        val captcha = SensitivityGuard.detectScreenHandoff("com.android.chrome", listOf(node(0, "I'm not a robot")))
        assertEquals(HandoffCategory.CAPTCHA, captcha?.category)

        val perm = SensitivityGuard.detectScreenHandoff("com.google.android.permissioncontroller", listOf(node(0, "Allow")))
        assertEquals(HandoffCategory.PERMISSION, perm?.category)
    }

    @Test
    fun allowsOrdinaryNonSensitiveScreens() {
        val h = SensitivityGuard.detectScreenHandoff("com.android.settings", listOf(node(0, "Network & internet"), node(1, "Battery")))
        assertNull(h)
    }
}
