package com.starlr.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnstilePageTest {

    @Test
    fun siteKeyWhitelist() {
        assertTrue(TurnstilePage.isValidSiteKey("0x4AAAAAAFOSQFHmv_Mdvjrg"))
        assertTrue(TurnstilePage.isValidSiteKey("test-key_123"))
        assertFalse(TurnstilePage.isValidSiteKey(null))
        assertFalse(TurnstilePage.isValidSiteKey(""))
        assertFalse(TurnstilePage.isValidSiteKey("short"))
        assertFalse(TurnstilePage.isValidSiteKey("bad key"))
        assertFalse(TurnstilePage.isValidSiteKey("<script>"))
        assertFalse(TurnstilePage.isValidSiteKey("a".repeat(129)))
    }

    @Test
    fun originNormalization() {
        assertEquals("https://starlr.tech", TurnstilePage.normalizeOrigin("https://starlr.tech"))
        assertEquals("https://starlr.tech", TurnstilePage.normalizeOrigin(" https://starlr.tech/ "))
        assertEquals("https://starlr.tech", TurnstilePage.normalizeOrigin("https://starlr.tech/login?x=1"))
        assertEquals("http://10.0.2.2:8787", TurnstilePage.normalizeOrigin("http://10.0.2.2:8787/"))
        assertNull(TurnstilePage.normalizeOrigin(null))
        assertNull(TurnstilePage.normalizeOrigin(""))
        assertNull(TurnstilePage.normalizeOrigin("javascript:alert(1)"))
        assertNull(TurnstilePage.normalizeOrigin("file:///data/local/tmp/x.html"))
        assertNull(TurnstilePage.normalizeOrigin("https://user:pass@example.com"))
        assertNull(TurnstilePage.normalizeOrigin("not a url"))
    }

    @Test
    fun renderInjectsEscapedSiteKey() {
        val html = TurnstilePage.render("<script>var SITE_KEY = \"__SITE_KEY__\";</script>", "abcDEF_123-456")
        assertTrue(html.contains("abcDEF_123-456"))
        assertFalse(html.contains("__SITE_KEY__"))
    }

    @Test
    fun renderRejectsInvalidSiteKey() {
        var threw = false
        try {
            TurnstilePage.render("__SITE_KEY__", "bad key")
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun tokenValidation() {
        assertTrue(TurnstilePage.isValidToken("0.abcDEF_-123.xyz"))
        assertFalse(TurnstilePage.isValidToken(null))
        assertFalse(TurnstilePage.isValidToken(""))
        assertFalse(TurnstilePage.isValidToken("has space"))
        assertFalse(TurnstilePage.isValidToken("a".repeat(4097)))
    }
}
