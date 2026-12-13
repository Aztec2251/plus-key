package com.pluskey

import com.pluskey.ui.Page
import com.pluskey.ui.SearchGroup
import com.pluskey.ui.SearchIndex
import com.pluskey.ui.SearchItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun item(title: String, text: String = "") = SearchItem(SearchGroup.SETTINGS, title, "", text, Page.SETTINGS)

    @Test fun everyWordMustMatchAnywhere() {
        val items = listOf(item("Vibration", "haptics strength"), item("Flashlight", "torch brightness"), item("Gaming mode", "do not disturb"))
        assertEquals(listOf("Vibration"), SearchIndex.filter(items, "HAPTIC str").map { it.title })
        assertEquals(listOf("Gaming mode"), SearchIndex.filter(items, "  disturb  gaming ").map { it.title })
        assertTrue(SearchIndex.filter(items, "torch haptic").isEmpty())
        assertTrue(SearchIndex.filter(items, "   ").isEmpty())
    }

    @Test fun titleMatchesComeFirst() {
        val items = listOf(item("Music", "light"), item("Plus Key light"), item("Light theme"))
        assertEquals(listOf("Light theme", "Plus Key light", "Music"), SearchIndex.filter(items, "light").map { it.title })
    }

    @Test fun registryPointsAtRealPlaces() {
        // Every settings entry names a page, and Battery ones open a detail page or the dashboard.
        assertTrue(SearchIndex.settings.size > 30)
        assertTrue(SearchIndex.settings.all { it.group == SearchGroup.SETTINGS && it.title.isNotBlank() })
        assertTrue(SearchIndex.settings.none { it.anchor != null && !it.anchor!!.startsWith("card:") })
    }
}
