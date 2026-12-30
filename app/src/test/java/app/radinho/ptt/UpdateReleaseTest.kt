package app.radinho.ptt

import app.radinho.ptt.protocol.UpdateReleaseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleaseTest {
    @Test
    fun parsesLatestReleaseWithApkAsset() {
        val json = """
            {
              "tag_name": "v1.4.0",
              "body": "Novidades",
              "assets": [
                {"name": "notas.txt", "browser_download_url": "https://example.com/notas.txt"},
                {"name": "Radinho-1.4.0.apk", "browser_download_url": "https://github.com/elizaelcezar/radinho/releases/download/v1.4.0/Radinho-1.4.0.apk"}
              ]
            }
        """.trimIndent()
        val release = UpdateReleaseParser.parse(json)!!
        assertEquals("1.4.0", release.version)
        assertEquals(
            "https://github.com/elizaelcezar/radinho/releases/download/v1.4.0/Radinho-1.4.0.apk",
            release.apkUrl,
        )
        assertEquals("Novidades", release.notes)
    }

    @Test
    fun rejectsReleaseWithoutHttpsApkOrValidVersion() {
        assertNull(UpdateReleaseParser.parse("{}"))
        assertNull(UpdateReleaseParser.parse("não é json"))
        assertNull(
            UpdateReleaseParser.parse(
                """{"tag_name":"v1.4.0","assets":[{"name":"Radinho.apk","browser_download_url":"http://inseguro/apk"}]}"""
            )
        )
        assertNull(
            UpdateReleaseParser.parse(
                """{"tag_name":"versão-ruim","assets":[{"name":"Radinho.apk","browser_download_url":"https://ok/apk"}]}"""
            )
        )
    }

    @Test
    fun fallbackReleaseFromLatestRedirectTag() {
        val loc = "https://github.com/elizaelcezar/radinho/releases/tag/v1.4.9"
        val tag = UpdateReleaseParser.tagFromReleaseLocation(loc)
        val release = UpdateReleaseParser.releaseFromTag(tag)!!
        assertEquals("1.4.9", release.version)
        assertEquals(
            "https://github.com/elizaelcezar/radinho/releases/download/v1.4.9/Radinho-1.4.9.apk",
            release.apkUrl,
        )
        assertNull(UpdateReleaseParser.releaseFromTag("v?x=1"))
        assertNull(UpdateReleaseParser.tagFromReleaseLocation("https://github.com/foo"))
    }

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateReleaseParser.isNewer("1.3.0", "1.2.0"))
        assertTrue(UpdateReleaseParser.isNewer("1.10.0", "1.9.9"))
        assertTrue(UpdateReleaseParser.isNewer("2.0", "1.9.9"))
        assertTrue(UpdateReleaseParser.isNewer("v1.3.1", "1.3.0-debug"))
        assertFalse(UpdateReleaseParser.isNewer("1.2.0", "1.2.0"))
        assertFalse(UpdateReleaseParser.isNewer("1.2.0", "1.2.1"))
        assertFalse(UpdateReleaseParser.isNewer("1.2.0", "1.2.0-debug"))
        assertFalse(UpdateReleaseParser.isNewer("abc", "1.0.0"))
    }
}
