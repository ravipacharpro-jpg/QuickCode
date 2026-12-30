package dev.quickcode.mobile

import android.app.Application
import dev.quickcode.mobile.data.gateway.QuickCodeGateway

class QuickCodeApp : Application() {
    internal val gateway: QuickCodeGateway by lazy { QuickCodeGateway(this) }
}
