package com.browserscrape.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun parsesResolutionMinimums() {
        assertEquals(480_000L, Project.parsePixels("800x600"))
        assertEquals(480_000L, Project.parsePixels("800 × 600"))
        assertEquals(480_000L, Project.parsePixels(" 480000 "))
        assertEquals(0L, Project.parsePixels(""))
        assertNull(Project.parsePixels("big"))
        assertNull(Project.parsePixels("800x"))
    }

    @Test fun parsesFilterWords() {
        assertEquals(listOf("sidebar", "object-cover size-full", "ad*"), Project.parseWords("sidebar, object-cover   size-full\nad*, sidebar"))
    }

    @Test fun makesSafeFolderNames() {
        assertEquals("My Album_ Part 2", Project.safeFolder("  My  Album: Part 2 "))
        assertEquals("a_b_c", Project.safeFolder("a/b\\c"))
        assertEquals("x", Project.safeFolder("..x.."))
    }

    @Test fun comparesVersions() {
        assertTrue(Updater.isNewer("0.6.0", "0.5.0"))
        assertTrue(Updater.isNewer("0.10.0", "0.9.9"))
        assertTrue(Updater.isNewer("1.0", "0.9.9"))
        assertFalse(Updater.isNewer("0.5.0", "0.5.0"))
        assertFalse(Updater.isNewer("0.4.9", "0.5.0"))
    }

    @Test fun normalizesAddressBarText() {
        assertEquals("https://example.com/a", CurrentPage.normalize("example.com/a"))
        assertNull(CurrentPage.normalize("cheap flights"))
        assertEquals("http://x.org", CurrentPage.normalize("http://x.org"))
    }

    @Test
    fun videoNameFilter() {
        assertEquals("clip_720p.mp4", Project.fileNameOf("https://x.com/v/clip_720p.mp4?token=a_240p#t"))
        assertTrue(Project.videoNameMatches("clip_240P.mp4", "_240p"))
        assertFalse(Project.videoNameMatches("clip_source.mp4", "_240p"))
        assertTrue(Project.videoNameMatches("preview_clip.mp4", "preview*"))
        assertTrue(Project.videoNameMatches("clip_1080p.mp4", "_*0p"))
        assertFalse(Project.videoNameMatches("clip.mp4", "a.b"))
    }

    @Test
    fun xVideoQuality() {
        val v = XVideo("7_1", "nasa", "111", 1, "", "", 1280, 720, 15000, false, listOf(
            XVideo.Variant("a", 256000, 480, 270),
            XVideo.Variant("b", 2176000, 1280, 720),
            XVideo.Variant("c", 832000, 640, 360),
            XVideo.Variant("d", 10368000, 1920, 1080),
        ))
        assertEquals("d", v.pick(XVideo.Quality.BEST).url)
        assertEquals("b", v.pick(XVideo.Quality.P720).url)
        assertEquals("c", v.pick(XVideo.Quality.P480).url)
        assertEquals("a", v.pick(XVideo.Quality.SMALLEST).url)
        assertEquals("nasa_111_1_720p.mp4", v.fileName(v.pick(XVideo.Quality.P720)))
    }

    @Test
    fun instagramProject() {
        assertTrue(Project.isInstagramUrl("instagram.com"))
        assertTrue(Project.isInstagramUrl("https://www.instagram.com/alice/"))
        assertFalse(Project.isInstagramUrl("https://x.com"))
        assertFalse(Project.isInstagramUrl("notinstagram.com"))
        assertFalse(Project.isInstagramUrl(""))
    }
}
