package com.kimght.limbusscreentranslator.data.network

import com.kimght.limbusscreentranslator.domain.model.Localization
import com.kimght.limbusscreentranslator.domain.model.PackFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubReadmeTest {
    @Test
    fun cleansReadmeAndKeepsChapterList() {
        val raw = javaClass.classLoader!!.getResource("github/rumtl_readme.md")!!.readText()
        val md = GithubReadme.clean(raw)
        println(md.take(1500))
        assertTrue(md, "- Глава 10" in md)
        assertFalse(md, "<" in md)
        assertFalse(md, "[![" in md)
    }

    @Test
    fun findsRepoFromLinks() {
        val loc = Localization(
            "ru", "1", "RuMTL", "ru", "", "see https://github.com/kimght/LimbusCompanyRuMTL",
            emptyList(), "https://example.org/pack.zip", 0, PackFormat.values().first(),
        )
        assertEquals("kimght" to "LimbusCompanyRuMTL", GithubReadme.repoOf(loc))
    }
}
