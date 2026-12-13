package com.pluskey.shell

/** Shell quoting, the same as q() in flow/Blocks.kt: any value becomes one literal word. */
object Sh {
    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
