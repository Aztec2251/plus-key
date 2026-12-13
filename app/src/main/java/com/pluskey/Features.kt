package com.pluskey

/**
 * Switches for the bigger features. Everything is free for now; when some become paid, these read the
 * purchase instead of returning true, and each screen already hides or locks itself behind its flag.
 */
object Features {
    /** One place to flip once billing exists. */
    @Volatile var proUnlocked = true

    /** Search box in the top bar. */
    val globalSearch get() = proUnlocked

    /** "Create from a phone setting" on the Toggles page. */
    val findSetting get() = proUnlocked

    /** App management page (uninstall, disable, freeze). */
    val appManagement get() = proUnlocked
}
