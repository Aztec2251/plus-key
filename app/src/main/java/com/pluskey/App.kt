package com.pluskey

import android.app.Application
import com.pluskey.engine.KeyHub
import com.pluskey.model.Store
import com.pluskey.shell.ShizukuBridge
import com.pluskey.toggles.Toggles

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        KeyHub.init(this)
        ShizukuBridge.init(this)
        Toggles.init(this)
        com.pluskey.flow.FlowEngine.init(this)
        com.pluskey.toggles.AlarmCharge.schedule(this)
        com.pluskey.toggles.StatusIcon.refreshAll(this)
    }
}
