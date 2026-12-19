package com.browserscrape.app

import com.browserscrape.app.MenuConfig.Action
import com.browserscrape.app.MenuConfig.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuAndClickerTest {
    @Test fun menusKeepSettingsAndAllowAFunctionInAndOutOfADropdown() {
        val m = MenuConfig.fixUp(MenuConfig.Menus(
            top = listOf(Entry.Single(Action.REFRESH), Entry.Group("Tools", "more", listOf(Action.REFRESH, Action.PICK, Action.PICK))),
            bottom = listOf(Entry.Single(Action.REFRESH), Entry.Single(Action.PICK), Entry.Group("Empty", "star", emptyList())),
        ))
        assertEquals(listOf(Entry.Single(Action.REFRESH), Entry.Group("Tools", "more", listOf(Action.REFRESH, Action.PICK)), Entry.Single(Action.SETTINGS)), m.top)
        assertEquals(listOf<Entry>(Entry.Single(Action.PICK)), m.bottom)
        assertTrue(Action.AUTOCLICK in m.unplaced())
        // Settings only inside a dropdown still counts.
        val g = MenuConfig.fixUp(MenuConfig.Menus(listOf(Entry.Group("G", "more", listOf(Action.SETTINGS))), emptyList()))
        assertEquals(1, g.top.size)
    }

    @Test fun defaultMenusShowEveryOldIconAndTheAutoclicker() {
        val placed = MenuConfig.DEFAULT.placed()
        listOf(Action.REFRESH, Action.ALL_USERS, Action.LINK, Action.PICK, Action.SETTINGS, Action.AUTOSWIPE, Action.AUTOCLICK,
            Action.COLLAPSE, Action.EXPAND, Action.FULLSCREEN).forEach { assertTrue(it.name, it in placed) }
    }

    @Test fun readsAutoclickerTimes() {
        assertEquals(90L, AutoClicker.parseTime("01:30"))
        assertEquals(90L, AutoClicker.parseTime("1:30"))
        assertEquals(45L, AutoClicker.parseTime("45"))
        assertEquals(3723L, AutoClicker.parseTime("1:02:03"))
        assertEquals(0L, AutoClicker.parseTime(" "))
        assertNull(AutoClicker.parseTime("1:xx"))
        assertEquals("01:30", AutoClicker.formatTime(90_000))
        assertEquals("1:02:03", AutoClicker.formatTime(3_723_000))
    }
}
