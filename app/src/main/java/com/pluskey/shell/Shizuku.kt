package com.pluskey.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.pluskey.BuildConfig
import com.pluskey.engine.KeyHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuState(val label: String) {
    NOT_RUNNING("Shizuku isn't running"),
    NEEDS_PERMISSION("Shizuku permission needed"),
    CONNECTING("Connecting to Shizuku…"),
    READY("Shizuku connected"),
}

object ShizukuBridge {
    private val _state = MutableStateFlow(ShizukuState.NOT_RUNNING)
    val state: StateFlow<ShizukuState> get() = _state

    @Volatile var service: IShellService? = null
        private set
    private var binding = false

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder == null || !binder.pingBinder()) return
            service = IShellService.Stub.asInterface(binder)
            _state.value = ShizukuState.READY
            KeyHub.startRawMonitor()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            binding = false
            refresh()
        }
    }

    fun init(@Suppress("UNUSED_PARAMETER") ctx: Context) {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { service = null; binding = false; refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
    }

    fun refresh() {
        _state.value = when {
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> ShizukuState.NOT_RUNNING
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuState.NEEDS_PERMISSION
            service != null -> ShizukuState.READY
            else -> { bind(); ShizukuState.CONNECTING }
        }
    }

    fun requestPermission() {
        if (Shizuku.pingBinder()) Shizuku.requestPermission(7)
    }

    private fun bind() {
        if (binding) return
        binding = true
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure { binding = false }
    }

    /** Runs a shell command as the shell user. Returns null if Shizuku isn't connected. */
    suspend fun exec(cmd: String): String? = withContext(Dispatchers.IO) {
        runCatching { service?.exec(cmd) }.getOrNull()
    }

    /** Terminal: a command that may run for a while. Returns null if Shizuku isn't connected. */
    suspend fun execLong(cmd: String, timeoutSec: Int): String? = withContext(Dispatchers.IO) {
        runCatching { service?.execLong(cmd, timeoutSec) }.getOrNull()
    }

    fun cancelLong() {
        val s = service ?: return
        Thread { runCatching { s.cancelLong() } }.start()
    }

    /**
     * Waits for the shell service, e.g. when a Quick Settings tile cold-starts the app process
     * and Shizuku hasn't handed over its binder yet.
     */
    suspend fun awaitReady(timeoutMs: Long = 4000): Boolean {
        refresh()
        if (_state.value == ShizukuState.NEEDS_PERMISSION) return false
        return withTimeoutOrNull(timeoutMs) { state.first { it == ShizukuState.READY } } != null
    }

    suspend fun inputReport(): String = withContext(Dispatchers.IO) {
        runCatching { service?.inputReport() }.getOrNull() ?: "Shizuku not connected"
    }

    fun restartRawMonitor() = KeyHub.startRawMonitor()

    /** Fire-and-forget variant for actions. */
    fun execAsync(cmd: String) {
        val s = service ?: return
        Thread { runCatching { s.exec(cmd) } }.start()
    }
}
