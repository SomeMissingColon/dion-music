package com.eddyizm.tempus.util

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Empty states of the Download tab and the Home Podcast/Radio tabs, and the default visibility of
 * those two tabs: stock builds keep the upstream look, the dion flavor overrides it with resources.
 */
class EmptyStateResourcesTest {

    private fun parse(file: String): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(file)).documentElement

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.attr(name: String): String? =
        (0 until attributes.length).map { attributes.item(it) }
            .firstOrNull { (it.localName ?: it.nodeName) == name }?.nodeValue

    /** name -> value of every element with [tag] in the given values file. */
    private fun values(file: String, tag: String): Map<String, String> =
        parse(file).children(tag).associate { it.getAttribute("name") to it.textContent.trim() }

    private fun styleParent(file: String, name: String): String? =
        parse(file).children("style").firstOrNull { it.getAttribute("name") == name }?.getAttribute("parent")

    private val emptyStrings = listOf(
        "download_empty_title", "download_empty_subtitle",
        "podcast_empty_title", "podcast_empty_subtitle", "podcast_empty_hide_button",
        "radio_empty_title", "radio_empty_subtitle", "radio_empty_hide_button",
    )

    @Test
    fun stockKeepsIllustrationTextAndVisibleTabs() {
        assertEquals("true", values("src/main/res/values/empty_states.xml", "bool")["empty_state_illustration"])
        val strings = values("src/main/res/values/empty_states.xml", "string")
        // Each new name only points at the existing translated string
        assertEquals("@string/download_info_empty_title", strings["download_empty_title"])
        assertEquals("@string/download_info_empty_subtitle", strings["download_empty_subtitle"])
        assertEquals("@string/podcast_info_empty_title", strings["podcast_empty_title"])
        assertEquals("@string/podcast_info_empty_subtitle", strings["podcast_empty_subtitle"])
        assertEquals("@string/podcast_info_empty_button", strings["podcast_empty_hide_button"])
        assertEquals("@string/radio_station_info_empty_title", strings["radio_empty_title"])
        assertEquals("@string/radio_station_info_empty_subtitle", strings["radio_empty_subtitle"])
        assertEquals("@string/radio_station_info_empty_button", strings["radio_empty_hide_button"])
        assertEquals("LabelMedium", styleParent("src/main/res/values/empty_states.xml", "EmptyStateTitle"))

        val defaults = values("src/main/res/values/theme_defaults.xml", "bool")
        assertEquals("true", defaults["default_podcast_section_visible"])
        assertEquals("true", defaults["default_radio_section_visible"])
    }

    @Test
    fun dionHidesIllustrationAndTabs() {
        assertEquals("false", values("src/dion/res/values/empty_states.xml", "bool")["empty_state_illustration"])
        val strings = values("src/dion/res/values/empty_states.xml", "string")
        emptyStrings.forEach { assertTrue("dion overrides $it", !strings[it].isNullOrBlank() && !strings[it]!!.startsWith("@")) }
        assertEquals("No downloads", strings["download_empty_title"])
        assertEquals("Album menu > Download all", strings["download_empty_subtitle"])
        assertEquals("TitleLarge", styleParent("src/dion/res/values/empty_states.xml", "EmptyStateTitle"))

        val defaults = values("src/dion/res/values/theme_defaults.xml", "bool")
        assertEquals("false", defaults["default_podcast_section_visible"])
        assertEquals("false", defaults["default_radio_section_visible"])
    }

    @Test
    fun downloadHowToUsesTheRealMenuWording() {
        val main = values("src/main/res/values/strings.xml", "string")
        val howTo = values("src/dion/res/values/empty_states.xml", "string").getValue("download_empty_subtitle")
        assertTrue(howTo.endsWith("> " + main.getValue("menu_download_all_button")))
    }

    @Test
    fun settingsSwitchesShowTheFlavorDefault() {
        val prefs = parse("src/main/res/xml/global_preferences.xml").children("SwitchPreference")
            .associate { it.attr("key") to it.attr("defaultValue") }
        assertEquals("@bool/default_podcast_section_visible", prefs["podcast_section_visibility"])
        assertEquals("@bool/default_radio_section_visible", prefs["radio_section_visibility"])
    }

    @Test
    fun layoutsUseTheFlaggedStringsAndTitleStyle() {
        mapOf(
            "fragment_download.xml" to listOf("download_empty_title", "download_empty_subtitle"),
            "fragment_home_tab_podcast.xml" to listOf("podcast_empty_title", "podcast_empty_subtitle", "podcast_empty_hide_button"),
            "fragment_home_tab_radio.xml" to listOf("radio_empty_title", "radio_empty_subtitle", "radio_empty_hide_button"),
        ).forEach { (layout, names) ->
            val text = File("src/main/res/layout/$layout").readText()
            names.forEach { assertTrue("$layout uses $it", text.contains("@string/$it\"")) }
            assertTrue("$layout title style", text.contains("@style/EmptyStateTitle"))
            assertTrue("$layout keeps the illustration view", text.contains("@+id/empty_description_image_view"))
        }
    }

    @Test
    fun dionCopyIsFunctional() {
        // Owner rule: no chatty text, no personification. Checks every default-locale dion string.
        val banned = listOf(
            Regex("!"), Regex("\\byet\\b", RegexOption.IGNORE_CASE), Regex("you'll|you\\\\'ll", RegexOption.IGNORE_CASE),
            Regex("\\bwe\\b", RegexOption.IGNORE_CASE), Regex("\\byour\\b", RegexOption.IGNORE_CASE),
            Regex("click to", RegexOption.IGNORE_CASE),
        )
        val files = File("src/dion/res/values").listFiles { f -> f.extension == "xml" }!!
        val strings = files.flatMap { f -> values(f.path, "string").map { (k, v) -> "${f.name}:$k" to v } }
        assertTrue(strings.isNotEmpty())
        strings.forEach { (name, value) ->
            banned.forEach { assertTrue("$name = \"$value\" matches ${it.pattern}", !it.containsMatchIn(value)) }
        }
    }

    private fun prefs(applied: Boolean): Pair<SharedPreferences, SharedPreferences.Editor> {
        val editor = mock<SharedPreferences.Editor> {
            on { remove(any()) } doReturn it
            on { putBoolean(any(), any()) } doReturn it
        }
        val prefs = mock<SharedPreferences> {
            on { getBoolean("section_visibility_defaults_applied", false) } doReturn applied
            on { edit() } doReturn editor
        }
        return prefs to editor
    }

    @Test
    fun hiddenByDefaultDropsTheStoredSwitchValuesOnce() {
        val (prefs, editor) = prefs(applied = false)
        Preferences.applySectionVisibilityDefaultsOnce(prefs, false, false)
        verify(editor).remove("podcast_section_visibility")
        verify(editor).remove("radio_section_visibility")
        verify(editor).putBoolean("section_visibility_defaults_applied", true)
        verify(editor).apply()
    }

    @Test
    fun afterTheFirstRunAUserChoiceIsKept() {
        val (prefs, editor) = prefs(applied = true)
        Preferences.applySectionVisibilityDefaultsOnce(prefs, false, false)
        verifyNoInteractions(editor)
    }

    @Test
    fun onlyTheTabHiddenByDefaultIsReset() {
        val (prefs, editor) = prefs(applied = false)
        Preferences.applySectionVisibilityDefaultsOnce(prefs, true, false)
        verify(editor, never()).remove("podcast_section_visibility")
        verify(editor).remove("radio_section_visibility")
    }

    @Test
    fun stockDefaultsTouchNothing() {
        val (prefs, editor) = prefs(applied = false)
        Preferences.applySectionVisibilityDefaultsOnce(prefs, true, true)
        verify(prefs, never()).edit()
        verifyNoInteractions(editor)
    }
}
