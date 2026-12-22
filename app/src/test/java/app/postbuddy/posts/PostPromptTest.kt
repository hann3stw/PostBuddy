package app.postbuddy.posts

import app.postbuddy.ai.AiParseException
import app.postbuddy.ai.CaptionLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostPromptTest {

    @Test
    fun `parses all fields and cleans hashtags`() {
        val raw = """```json
            {"caption_short":"Sommer am See 🌊","caption_story":"Sommer am See.\nEin Tag voller Sonne.",
             "caption_funny":"Wer braucht schon Urlaub?","hashtags":["#Starnberg","photooftheday","sommer am see","starnberg","fyp","seeblick","goldenhour"],
             "music":"ruhig, Lo-Fi"}```"""
        val t = PostPrompt.parse(raw)
        assertEquals("Sommer am See 🌊", t.short)
        assertEquals(listOf("Starnberg", "sommer", "am", "see", "seeblick"), t.hashtags)
        assertTrue(t.hashtags.size <= PostRules.INSTAGRAM_MAX_HASHTAGS)
        assertEquals("ruhig, Lo-Fi", t.music)
    }

    @Test
    fun `missing variant is filled from another`() {
        val t = PostPrompt.parse("""{"caption_story":"Nur diese","hashtags":"a b c"}""")
        assertEquals("Nur diese", t.short)
        assertEquals("Nur diese", t.funny)
    }

    @Test(expected = AiParseException::class)
    fun `no caption at all is an error`() {
        PostPrompt.parse("""{"hashtags":["x"]}""")
    }

    @Test
    fun `prompt contains time and place only when known`() {
        val photos = listOf(PostPhotoInfo("Steg", emptyList(), "Zwei Kinder springen ins Wasser.", "evening"))
        val p = PostPrompt.user("Urlaub", photos, CaptionLanguage.DE, moment = "When: Saturday, 15 August 2026\nWhere: Lissabon, Portugal")
        assertTrue(p.contains("\n1. Steg [evening] – Zwei Kinder springen ins Wasser.\n\nWhen: Saturday"))
        assertTrue(p.contains("\nWhere: Lissabon, Portugal\n"))
        assertTrue("Einrückung entfernt", p.lines().none { it.startsWith(" ") })
        val without = PostPrompt.user("Urlaub", photos, CaptionLanguage.DE)
        assertTrue(!without.contains("When:") && !without.contains("photo files"))
    }

    @Test
    fun `notes of long posts are shortened`() {
        val note = "Ein sehr ausführlicher Satz über das Bild. ".repeat(10)
        val list = PostPrompt.photoList((1..20).map { PostPhotoInfo("Motiv $it", listOf("tag"), note) })
        assertTrue(list.length < 20 * 130)
        assertTrue(list.lines().all { it.endsWith("…") })
        assertTrue(!list.contains("(tag)"))
    }

    @Test
    fun `prompt lists photos in order and names language`() {
        val p = PostPrompt.user(
            "Lisas Geburtstag",
            listOf(PostPhotoInfo("Torte mit Kerzen", listOf("cake"), "Happy!"), PostPhotoInfo("Gruppe lacht", emptyList(), "")),
            CaptionLanguage.DE,
        )
        assertTrue(p.contains("\"Lisas Geburtstag\""))
        assertTrue(p.contains("1. Torte mit Kerzen (cake) – Happy!"))
        assertTrue(p.contains("2. Gruppe lacht"))
        assertTrue(p.contains("in German"))
    }
}
