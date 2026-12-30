package dev.quickcode.mobile

import android.app.Application
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.data.phone.PhoneEngine
import dev.quickcode.mobile.data.studio.WorkspaceShellEngine
import dev.quickcode.mobile.data.voice.QuickCodeVoiceEngine

class QuickCodeApp : Application() {
    val gateway: QuickCodeGateway by lazy {
        QuickCodeGateway(
            voice = QuickCodeVoiceEngine(this),
            phone = PhoneEngine(this),
            studio = WorkspaceShellEngine(this),
        )
    }
}
