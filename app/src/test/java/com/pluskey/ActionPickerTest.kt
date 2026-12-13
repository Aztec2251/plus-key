package com.pluskey

import com.pluskey.model.ActionType
import com.pluskey.ui.actionGroups
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionPickerTest {
    @Test fun everyActionIsInExactlyOneGroup() {
        val all = actionGroups.flatMap { it.second }
        assertEquals(ActionType.entries.toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
    }
}
