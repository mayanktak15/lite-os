package com.litetv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSourceHelperTest {

    @Test
    fun `resolvePresetSlots aligns labels and urls for reordered and renamed sources`() {
        val remoteSources = listOf(
            "https://example.com/world.m3u" to "World Custom Label",
            "https://example.com/india.m3u" to "India Custom Label"
        )

        val slots = SettingsSourceHelper.resolvePresetSlots(remoteSources, maxSlots = 3)

        assertEquals(3, slots.size)
        assertEquals("https://example.com/world.m3u" to "World Custom Label", slots[0])
        assertEquals("https://example.com/india.m3u" to "India Custom Label", slots[1])
        assertNull(slots[2])
    }

    @Test
    fun `resolvePresetSlots caps additional sources to maxSlots`() {
        val remoteSources = listOf(
            "https://example.com/1.m3u" to "One",
            "https://example.com/2.m3u" to "Two",
            "https://example.com/3.m3u" to "Three",
            "https://example.com/4.m3u" to "Four"
        )

        val slots = SettingsSourceHelper.resolvePresetSlots(remoteSources, maxSlots = 3)

        assertEquals(3, slots.size)
        assertEquals("One", slots[0]?.second)
        assertEquals("Two", slots[1]?.second)
        assertEquals("Three", slots[2]?.second)
    }

    @Test
    fun `isCustomSourceActive returns true only when active url is not in presets`() {
        val presets = listOf(
            "https://example.com/1.m3u" to "One",
            "https://example.com/2.m3u" to "Two",
            null
        )

        assertFalse(SettingsSourceHelper.isCustomSourceActive("https://example.com/1.m3u", presets))
        assertTrue(SettingsSourceHelper.isCustomSourceActive("https://custom.example.com/list.m3u", presets))
        assertFalse(SettingsSourceHelper.isCustomSourceActive("", presets))
    }

    @Test
    fun `formatChannelCountStatus distinguishes uninitialized cache from loaded catalogue`() {
        assertEquals(
            "Channels: Not loaded yet",
            SettingsSourceHelper.formatChannelCountStatus(0, 0L, "0 channels")
        )
        assertEquals(
            "5000 channels",
            SettingsSourceHelper.formatChannelCountStatus(5000, 123456L, "5000 channels")
        )
    }
}
