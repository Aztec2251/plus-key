package com.pluskey.apps

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.pluskey.battery.AppUsage
import com.pluskey.shell.Sh
import com.pluskey.shell.ShizukuBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Uninstall, disable and freeze apps for the current user, through Shizuku. */
object AppManager {
    enum class State(val label: String) {
        ENABLED("Enabled"), DISABLED("Disabled"), FROZEN("Frozen"), UNINSTALLED("Uninstalled"),
    }

    enum class Op(val label: String, val done: String) {
        UNINSTALL("Uninstall", "Uninstall"),
        DISABLE("Disable", "Disable"),
        FREEZE("Freeze", "Freeze"),
        ENABLE("Enable", "Enable"),
        UNFREEZE("Unfreeze", "Unfreeze"),
        REINSTALL("Reinstall", "Reinstall"),
        FORCE_STOP("Force stop", "Force stop"),
        ;

        /** Takes something away; Expert and Unsafe apps need the stronger warning for these. */
        val destructive get() = this == UNINSTALL || this == DISABLE || this == FREEZE
    }

    data class App(
        val pkg: String,
        val label: String,
        val system: Boolean,
        val state: State,
        val lastUsed: Long,
        val foregroundMs: Long,
        /**
         * Installed from the store but with nothing to open: parts of Android that Google Play puts on the phone by
         * itself (SafetyCore, Key Verifier…). Listed with the system apps, though uninstalling still removes them fully.
         */
        val service: Boolean = false,
    ) {
        /** Belongs under "System": built in, or a background part of Android. */
        val systemLike get() = system || service
    }

    // ---------- pure parts (unit tested) ----------

    /** "package:com.foo" lines from `pm list packages`. */
    internal fun parsePmList(out: String): Set<String> = out.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("package:") }
        .map { it.removePrefix("package:").trim().substringBefore(' ') }
        .filter { it.isNotEmpty() }
        .toSet()

    /** Uninstalled for this user wins, then disabled, then frozen. */
    internal fun stateOf(pkg: String, installed: Set<String>, disabled: Set<String>, suspended: Set<String>) = when {
        pkg !in installed -> State.UNINSTALLED
        pkg in disabled -> State.DISABLED
        pkg in suspended -> State.FROZEN
        else -> State.ENABLED
    }

    /**
     * Never touched, whatever anyone picks: PlusKey itself, and Shizuku (which PlusKey needs to undo
     * anything). Any package with "shizuku" in its name counts, so forks and the manager app are safe too.
     */
    fun isLocked(pkg: String, own: String = "com.pluskey") =
        pkg == own || pkg == "com.pluskey" || pkg.startsWith("moe.shizuku.") || pkg.contains("shizuku", ignoreCase = true)

    /** What can be done to an app in this state (nothing for a locked one). */
    fun opsFor(pkg: String, state: State, own: String = "com.pluskey"): List<Op> = if (isLocked(pkg, own)) emptyList() else when (state) {
        State.ENABLED -> listOf(Op.FORCE_STOP, Op.FREEZE, Op.DISABLE, Op.UNINSTALL)
        State.DISABLED -> listOf(Op.ENABLE, Op.UNINSTALL)
        State.FROZEN -> listOf(Op.UNFREEZE, Op.DISABLE, Op.UNINSTALL)
        State.UNINSTALLED -> listOf(Op.REINSTALL)
    }

    /** The shell command for one change. The package is always quoted. */
    internal fun command(op: Op, pkg: String): String {
        val p = Sh.q(pkg)
        return when (op) {
            Op.UNINSTALL -> "pm uninstall --user 0 $p"
            Op.DISABLE -> "pm disable-user --user 0 $p"
            Op.FREEZE -> "pm suspend --user 0 $p"
            Op.ENABLE -> "pm enable --user 0 $p"
            Op.UNFREEZE -> "pm unsuspend --user 0 $p"
            Op.REINSTALL -> "cmd package install-existing --user 0 $p"
            Op.FORCE_STOP -> "am force-stop --user 0 $p"
        }
    }

    /** pm sometimes exits 0 and still prints a failure, so look at both (ignoring the package's own name). */
    internal fun succeeded(exitOk: Boolean, output: String, pkg: String = ""): Boolean {
        if (!exitOk) return false
        val o = (if (pkg.isEmpty()) output else output.replace(pkg, "")).lowercase()
        return listOf("failure", "error", "exception", "not installed", "unknown package", "is not", "denied")
            .none { it in o }
    }

    /** Least used first: least screen time, then longest since last use, then name. */
    enum class Sort(val label: String) { LEAST_USED("Least used"), MOST_USED("Most used"), LAST_USED("Last used"), NAME("Name") }

    internal fun sort(apps: List<App>, by: Sort): List<App> = when (by) {
        Sort.LEAST_USED -> apps.sortedWith(compareBy<App>({ it.foregroundMs }, { it.lastUsed }, { it.label.lowercase() }))
        Sort.MOST_USED -> apps.sortedWith(compareByDescending<App> { it.foregroundMs }.thenByDescending { it.lastUsed }.thenBy { it.label.lowercase() })
        Sort.LAST_USED -> apps.sortedWith(compareByDescending<App> { it.lastUsed }.thenBy { it.label.lowercase() })
        Sort.NAME -> apps.sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
    }

    // ---------- the phone ----------

    @Volatile var cache: List<App> = emptyList()
        private set

    private const val SEP = "__pk_sep__"

    /**
     * Every package on the phone for user 0, including ones uninstalled for the user (their APK is still there).
     * Uses `pm list packages` through Shizuku; without it, falls back to what PackageManager says.
     */
    suspend fun load(ctx: Context): List<App> = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val shell = if (ShizukuBridge.service != null) ShizukuBridge.exec(
            "pm list packages -u --user 0; echo $SEP; pm list packages --user 0; echo $SEP; pm list packages -d --user 0",
        ) else null
        val parts = shell?.split(SEP)
        @Suppress("DEPRECATION")
        val infos = runCatching {
            pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS)
        }.getOrDefault(emptyList()).associateBy { it.packageName }

        val all: Set<String>; val installed: Set<String>; val disabled: Set<String>
        if (parts != null && parts.size == 3 && parsePmList(parts[0]).isNotEmpty()) {
            all = parsePmList(parts[0]); installed = parsePmList(parts[1]); disabled = parsePmList(parts[2])
        } else {
            all = infos.keys
            installed = infos.values.filter { it.flags and ApplicationInfo.FLAG_INSTALLED != 0 }.map { it.packageName }.toSet()
            disabled = infos.values.filter { !it.enabled }.map { it.packageName }.toSet()
        }
        val suspended = infos.values.filter { it.flags and ApplicationInfo.FLAG_SUSPENDED != 0 }.map { it.packageName }.toSet()
        val use = AppUsage.usage(ctx)
        @Suppress("DEPRECATION")
        val launchable = runCatching {
            pm.queryIntentActivities(
                android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER),
                PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES,
            ).map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
        val apps = all.map { pkg ->
            val info = infos[pkg]
            val state = stateOf(pkg, installed, disabled, suspended)
            App(
                pkg = pkg,
                label = info?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() }?.takeIf { it.isNotBlank() } ?: pkg,
                system = info?.let { it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 } ?: true,
                state = state,
                lastUsed = use[pkg]?.lastUsed ?: 0,
                foregroundMs = use[pkg]?.foregroundMs ?: 0,
                // Only judged for apps that are on and working: a disabled or frozen app can hide its icon too.
                service = state == State.ENABLED && launchable.isNotEmpty() && pkg !in launchable,
            )
        }
        cache = apps
        apps
    }

    /** Runs one change. Locked packages are refused here as well as in the screen. */
    suspend fun run(ctx: Context, op: Op, pkg: String): Pair<Boolean, String> {
        if (isLocked(pkg, ctx.packageName)) return false to "PlusKey never changes this app"
        val r = com.pluskey.toggles.Toggles.exec(command(op, pkg))
        val ok = succeeded(r.ok, r.output, pkg)
        return ok to r.output.ifBlank { if (ok) "Done" else "Failed" }
    }

    /** Frozen app: unfreeze it, then open it. */
    suspend fun launch(ctx: Context, pkg: String): String? {
        if (isLocked(pkg, ctx.packageName)) return null
        val (ok, out) = run(ctx, Op.UNFREEZE, pkg)
        if (!ok) return out
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return "Unfrozen, but it has nothing to open"
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i); null }.getOrElse { "Unfrozen, but it couldn't be opened" }
    }
}
