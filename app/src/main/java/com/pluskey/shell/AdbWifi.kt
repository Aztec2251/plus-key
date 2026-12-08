package com.pluskey.shell

import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** Optionally switches wireless debugging off as soon as Shizuku is up (Shizuku keeps running). */
object AdbWifi {
    fun init() {
        FlowEngine.scope.launch {
            ShizukuBridge.state.filter { it == ShizukuState.READY }.collect { check() }
        }
    }

    fun check() {
        if (!Store.current.adbWifiOff) return
        FlowEngine.scope.launch {
            if (ShizukuBridge.state.value != ShizukuState.READY) return@launch
            val on = ShizukuBridge.exec("settings get global adb_wifi_enabled")?.trim()
            if (on == "1") {
                ShizukuBridge.exec("settings put global adb_wifi_enabled 0")
                FlowEngine.log("Shizuku", "wireless debugging turned off")
            }
        }
    }
}
