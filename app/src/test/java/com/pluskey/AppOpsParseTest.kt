package com.pluskey

import com.pluskey.shell.AppOps
import com.pluskey.shell.AppOps.Op
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppOpsParseTest {
    @Test fun parsesPackageAndUidModes() {
        val raw = """
  Uid u0a101:
      WAKE_LOCK: mode=ignore
    Package com.a:
      WAKE_LOCK (allow):
      RUN_ANY_IN_BACKGROUND (ignore):
  Uid u0a102:
    Package com.b:
      RUN_IN_BACKGROUND (allow / switch RUN_ANY_IN_BACKGROUND=allow):
      WAKE_LOCK (ignore):
""".trimIndent().prependIndent("  ")
        val m = AppOps.parse(raw)
        assertEquals("ignore", m["com.a"]?.get(Op.WAKE_LOCK)) // uid mode wins
        assertEquals("ignore", m["com.a"]?.get(Op.RUN_ANY_IN_BACKGROUND))
        assertEquals("allow", m["com.b"]?.get(Op.RUN_IN_BACKGROUND))
        assertEquals("ignore", m["com.b"]?.get(Op.WAKE_LOCK))
        assertNull(m["com.b"]?.get(Op.RUN_ANY_IN_BACKGROUND))
    }
}
