package com.movtery.zalithlauncher.upgrade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SindbadReleaseTest {

    private val goodJson = """
        {
          "url": "https://api.github.com/repos/midjdhhjddjdjd-source/SindbadLauncher/releases/1",
          "assets_url": "https://api.github.com/repos/midjdhhjddjdjd-source/SindbadLauncher/releases/1/assets",
          "id": 123,
          "tag_name": "sindbad-6.0.0",
          "name": "Sindbad 6.0.0",
          "draft": false,
          "prerelease": false,
          "created_at": "2027-01-02T10:00:00Z",
          "published_at": "2027-01-02T10:05:00Z",
          "assets": [
            { "name": "app-arm64.apk", "size": 12345678, "browser_download_url": "https://example.invalid/app.apk" }
          ],
          "body": "First line\nSecond line with \"quotes\" and a backslash \\ end",
          "author": { "login": "midjdhhjddjdjd-source", "id": 9 },
          "html_url": "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/sindbad-6.0.0"
        }
    """.trimIndent()

    @Test
    fun aRealLookingPayloadParses() {
        val r = SindbadRelease.parse(goodJson)
        requireNotNull(r)
        assertEquals("sindbad-6.0.0", r.tag)
        assertEquals("6.0.0", r.versionName)
        assertEquals(60000, r.versionCode)
        assertEquals(
            "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/sindbad-6.0.0",
            r.pageUrl
        )
        assertEquals("2027-01-02T10:05:00Z", r.publishedAt)
    }

    @Test
    fun escapesInTheNotesAreDecoded() {
        val r = requireNotNull(SindbadRelease.parse(goodJson))
        assertTrue(r.notes.contains("\n"))
        assertTrue(r.notes.contains("\"quotes\""))
        assertTrue(r.notes.contains("\\"))
    }

    @Test
    fun versionNamesBecomeTheSameCodeTheBuildUses() {
        assertEquals(50000, SindbadRelease.versionCodeOf("5.0.0"))
        assertEquals(50102, SindbadRelease.versionCodeOf("5.1.2"))
        assertEquals(60000, SindbadRelease.versionCodeOf("6.0.0"))
    }

    @Test
    fun oddVersionNamesAreRejected() {
        assertNull(SindbadRelease.versionCodeOf("5.0"))
        assertNull(SindbadRelease.versionCodeOf("5.0.0.1"))
        assertNull(SindbadRelease.versionCodeOf("5.0.x"))
        assertNull(SindbadRelease.versionCodeOf(""))
        assertNull(SindbadRelease.versionCodeOf("5..0"))
        assertNull(SindbadRelease.versionCodeOf("5.100.0"))
        assertNull(SindbadRelease.versionCodeOf("-5.0.0"))
    }

    @Test
    fun aDraftIsNotAnUpdate() {
        assertNull(SindbadRelease.parse(goodJson.replace("\"draft\": false", "\"draft\": true")))
    }

    @Test
    fun aPrereleaseIsNotAnUpdate() {
        assertNull(SindbadRelease.parse(goodJson.replace("\"prerelease\": false", "\"prerelease\": true")))
    }

    @Test
    fun aTagWithoutThePrefixIsRejected() {
        assertNull(
            SindbadRelease.parse(
                goodJson.replace("sindbad-6.0.0", "6.0.0")
            )
        )
    }

    @Test
    fun aTagThatIsNotThreeNumbersIsRejected() {
        val bad = goodJson.replace("sindbad-6.0.0", "sindbad-6.0")
        assertNull(SindbadRelease.parse(bad))
        val worse = goodJson.replace("sindbad-6.0.0", "sindbad-nightly")
        assertNull(SindbadRelease.parse(worse))
    }

    @Test
    fun aPageUrlFromAnotherRepositoryIsRejected() {
        val upstream = goodJson.replace(
            "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/sindbad-6.0.0",
            "https://github.com/ZalithLauncher/ZalithLauncher2/releases/tag/sindbad-6.0.0"
        )
        assertNull(SindbadRelease.parse(upstream))
    }

    @Test
    fun aPageUrlForAnotherTagIsRejected() {
        val wrongTag = goodJson.replace(
            "releases/tag/sindbad-6.0.0",
            "releases/tag/sindbad-5.0.0"
        )
        assertNull(SindbadRelease.parse(wrongTag))
    }

    @Test
    fun aPageUrlOverPlainHttpIsRejected() {
        val http = goodJson.replace(
            "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/",
            "http://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/"
        )
        assertNull(SindbadRelease.parse(http))
    }

    @Test
    fun aMissingTagOrPageUrlIsRejected() {
        assertNull(SindbadRelease.parse("""{ "html_url": "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/sindbad-6.0.0" }"""))
        assertNull(SindbadRelease.parse("""{ "tag_name": "sindbad-6.0.0" }"""))
    }

    @Test
    fun brokenJsonIsRejectedInsteadOfCrashing() {
        assertNull(SindbadRelease.parse(""))
        assertNull(SindbadRelease.parse("not json at all"))
        assertNull(SindbadRelease.parse("""{ "tag_name": "sindbad-6.0.0" """))
        assertNull(SindbadRelease.parse("[]"))
        assertNull(SindbadRelease.parse("""{"tag_name": "sindbad-6.0.0", "draft": "no"}"""))
    }

    @Test
    fun textInsideTheNotesCannotFakeAField() {
        val trap = """
            {
              "body": "sneaky \"tag_name\": \"sindbad-9.9.9\" and \"html_url\": \"https://github.com/evil/x\"",
              "tag_name": "sindbad-6.0.0",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/tag/sindbad-6.0.0"
            }
        """.trimIndent()
        val r = requireNotNull(SindbadRelease.parse(trap))
        assertEquals("6.0.0", r.versionName)
        assertEquals(60000, r.versionCode)
    }

    @Test
    fun aNewerReleaseNotifiesAndAnEqualOrOlderOneDoesNot() {
        val r = requireNotNull(SindbadRelease.parse(goodJson))
        assertTrue(SindbadRelease.shouldNotify(50000, r, null))
        assertFalse(SindbadRelease.shouldNotify(60000, r, null))
        assertFalse(SindbadRelease.shouldNotify(60001, r, null))
    }

    @Test
    fun anIgnoredVersionStaysQuietButOnlyForThatVersion() {
        val r = requireNotNull(SindbadRelease.parse(goodJson))
        assertFalse(SindbadRelease.shouldNotify(50000, r, 60000))
        assertTrue(SindbadRelease.shouldNotify(50000, r, 50000))
        assertTrue(SindbadRelease.shouldNotify(50000, r, null))
    }

    @Test
    fun aLinkInTheNotesBecomesPlainText() {
        assertEquals(
            "See the release page for details.",
            SindbadRelease.plainNotes("See the [release page](https://evil.invalid/x) for details.")
        )
    }

    @Test
    fun anImageInTheNotesIsDroppedEntirely() {
        assertEquals(
            "before  after",
            SindbadRelease.plainNotes("before ![shot](https://evil.invalid/a.png) after")
        )
    }

    @Test
    fun anAutolinkLosesItsAngles() {
        assertEquals(
            "notes at https://example.invalid/x end",
            SindbadRelease.plainNotes("notes at <https://example.invalid/x> end")
        )
    }

    @Test
    fun notesWithoutLinksAreUnchanged() {
        val plain = "## Fixed\n- heap hint shows the real value\n"
        assertEquals(plain, SindbadRelease.plainNotes(plain))
    }

    @Test
    fun aBrokenLinkIsLeftAsTextInsteadOfSwallowingTheRest() {
        val broken = "see [this](unclosed"
        assertEquals(broken, SindbadRelease.plainNotes(broken))
    }

    @Test
    fun onlyTheLabelOfAMarkdownLinkSurvivesEvenWhenItIsLast() {
        assertEquals("docs", SindbadRelease.plainNotes("[docs](https://evil.invalid/x)"))
    }
}
