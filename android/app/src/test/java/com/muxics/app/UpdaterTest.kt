package com.muxics.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterTest {
    private val apk = """{"name":"Flixisx.apk","browser_download_url":"https://example.org/app.apk","size":123}"""

    @Test fun selectsNewestAndroidVersionEvenWhenDesktopWasPublishedLast() {
        val releases = """[
            {"tag_name":"desktop-4.0.0","assets":[{"name":"setup.exe"}]},
            {"tag_name":"android-2.9.0","assets":[$apk]},
            {"tag_name":"android-2.10.0","body":" Notes ","assets":[{"name":"notes.txt"},$apk]},
            {"tag_name":"v2.8.1","assets":[$apk]}
        ]"""
        assertEquals(UpdateInfo("2.10.0", "Notes", "https://example.org/app.apk", 123),
            Updater.selectUpdate(releases, "2.8.0"))
        assertNull(Updater.selectUpdate(releases, "2.10.0"))
    }

    @Test fun ignoresUnpublishedAndUnrelatedReleases() {
        val releases = """[
            {"tag_name":"desktop-v5.0.0","assets":[$apk]},
            {"tag_name":"android-4.0.0","draft":true,"assets":[$apk]},
            {"tag_name":"android-3.0.0","prerelease":true,"assets":[$apk]},
            {"tag_name":"android-2.25.0","assets":[]}
        ]"""
        assertNull(Updater.selectUpdate(releases, "2.24.0"))
    }

    @Test fun acceptsLegacyAndPrefixedVersionTags() {
        for (tag in listOf("v2.24.1", "android-v2.24.1", "android-2.24.1")) {
            val releases = """[{"tag_name":"$tag","assets":[$apk]}]"""
            assertEquals("2.24.1", Updater.selectUpdate(releases, "2.24.0")?.version)
        }
    }
}
