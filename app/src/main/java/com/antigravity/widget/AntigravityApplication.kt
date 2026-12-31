package com.antigravity.widget

import android.app.Application
import com.antigravity.widget.data.WidgetRepository
import com.antigravity.widget.network.BridgeClient
import com.antigravity.widget.worker.WidgetWorkScheduler

class AntigravityApplication : Application() {

    lateinit var bridgeClient: BridgeClient
        private set

    lateinit var repository: WidgetRepository
        private set

    override fun onCreate() {
        super.onCreate()
        bridgeClient = BridgeClient()
        repository = WidgetRepository(applicationContext, bridgeClient)
        WidgetWorkScheduler.ensurePeriodicRefresh(applicationContext)
    }
}
