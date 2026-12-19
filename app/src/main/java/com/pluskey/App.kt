package com.pluskey

import android.app.Application
import com.pluskey.engine.KeyHub
import com.pluskey.model.Store
import com.pluskey.shell.ShizukuBridge
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Store.init(this)
        KeyHub.init(this)
        ShizukuBridge.init(this)
        Toggles.init(this)
        com.pluskey.shell.Terminal.init(this)
        com.pluskey.flow.FlowEngine.init(this)
        com.pluskey.toggles.AlarmCharge.schedule(this)
        com.pluskey.toggles.BypassCharge.init(this)
        com.pluskey.toggles.PacedCharge.init(this)
        com.pluskey.shell.AdbWifi.init()
        com.pluskey.toggles.VideoRate.init(this)
        com.pluskey.toggles.StatusBarIcons.init(this)
        // Keep toggle states live: re-watch when toggles change, re-check others on screen on.
        com.pluskey.flow.FlowEngine.scope.launch {
            Store.config.map { it.toggles }.distinctUntilChanged().collect { Toggles.watch(this@App) }
        }
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                val on = i.action == android.content.Intent.ACTION_SCREEN_ON
                com.pluskey.toggles.IdleSaver.onScreen(this@App, on)
                com.pluskey.toggles.EcoMode.onScreen(this@App, on)
                if (on) com.pluskey.flow.FlowEngine.scope.launch { Toggles.refreshUnwatched() }
                if (on) com.pluskey.toggles.StatusBarIcons.onScreenOn()
            }
        }, android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
        })
        com.pluskey.toggles.StatusIcon.refreshAll(this)
        com.pluskey.toggles.Watchdog.init(this)
        com.pluskey.service.ButtonService.sync(this)
        com.pluskey.toggles.RefreshRate.init(this)
        com.pluskey.battery.BatteryTracker.init(this)
        // Keep the home screen widget in step with toggle states and its chosen buttons.
        com.pluskey.flow.FlowEngine.scope.launch {
            kotlinx.coroutines.flow.combine(Toggles.on, Toggles.value,
                Store.config.map { Triple(it.widgetItems, it.toggles, it.look.accent) }.distinctUntilChanged()) { _, _, _ -> }
                .collect { com.pluskey.ui.PlusWidget.updateAll(this@App) }
        }
    }
}
