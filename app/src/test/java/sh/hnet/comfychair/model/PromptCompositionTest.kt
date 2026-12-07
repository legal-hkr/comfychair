package sh.hnet.comfychair.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Templates applied around the prompt (GH #64). */
class PromptCompositionTest {
    private val film = PromptBrick("film", "cinematic photo of {prompt}, 35mm, film grain")
    private val golden = PromptBrick("golden", "{prompt}, golden hour, soft rim light")
    private val prefix = PromptBrick("still", "film still, {prompt}")

    @Test
    fun templatesHoldThePlaceholderOnce() {
        assertTrue(PromptTemplates.isTemplate("{prompt}, golden hour"))
        assertFalse(PromptTemplates.isTemplate("a cat on a roof"))
        assertFalse(PromptTemplates.isTemplate("{prompt} and {prompt}"))
        assertEquals(2, PromptTemplates.count("{prompt} and {prompt}"))
        assertEquals(0, PromptTemplates.count("{Prompt} {promp}"))
        // The placeholder alone would only give the prompt back
        assertFalse(PromptTemplates.isTemplate(" {prompt} "))
    }

    @Test
    fun aTemplateWrapsThePrompt_beforeAfterOrAround() {
        val cat = PromptComposition("a cat on a roof")
        assertEquals("a cat on a roof, golden hour, soft rim light", cat.with(golden).text)
        assertEquals("film still, a cat on a roof", cat.with(prefix).text)
        assertEquals("cinematic photo of a cat on a roof, 35mm, film grain", cat.with(film).text)
    }

    @Test
    fun theNewestTemplateWrapsEverything() {
        val c = PromptComposition("a cat").with(film).with(golden)
        assertEquals("cinematic photo of a cat, 35mm, film grain, golden hour, soft rim light", c.text)
        assertEquals("cinematic photo of ", c.before)
        assertEquals(c.text.indexOf("a cat"), c.originalStart)
        assertEquals(c.originalStart + "a cat".length, c.originalEnd)
    }

    @Test
    fun removingAnInnerTemplateKeepsTheOthersInOrder() {
        val c = PromptComposition("a cat").with(film).with(golden).with(prefix)
        val without = c.without("film")
        assertEquals("film still, a cat, golden hour, soft rim light", without.text)
        assertEquals(listOf("golden", "still"), without.bricks.map { it.presetId })
        assertFalse(without.applies("film"))
        assertTrue(without.applies("still"))
    }

    @Test
    fun anEmptyPromptLeavesTheTemplateAsItIs() {
        val c = PromptComposition("").with(film)
        assertEquals("cinematic photo of , 35mm, film grain", c.text)
        // The cursor goes where the prompt belongs
        assertEquals("cinematic photo of ".length, c.originalStart)
    }

    @Test
    fun mergingATemplateMakesItsTextTheUsersOwn_withTheTemplatesInsideIt() {
        val c = PromptComposition("a cat").with(film).with(golden).with(prefix)
        // The innermost: its text joins the original, the rest stay around it
        val inner = c.merged("film")
        assertEquals("cinematic photo of a cat, 35mm, film grain", inner.original)
        assertEquals(listOf("golden", "still"), inner.bricks.map { it.presetId })
        assertEquals(c.text, inner.text)
        // A middle one takes the inner ones along: the original stays one piece
        val middle = c.merged("golden")
        assertEquals("cinematic photo of a cat, 35mm, film grain, golden hour, soft rim light", middle.original)
        assertEquals(listOf("still"), middle.bricks.map { it.presetId })
        assertEquals(c.text, middle.text)
        // The outermost leaves plain text
        val all = c.merged("still")
        assertEquals(c.text, all.original)
        assertTrue(all.bricks.isEmpty())
        // One not applied changes nothing
        assertEquals(c, c.merged("other"))
    }

    @Test
    fun theCompositionOfAPrompt_onlyWithTemplates() {
        val plain = PromptComposition("a cat")
        val wrapped = plain.with(golden)
        val list = remembered(remembered(emptyList(), plain), wrapped)
        // One without templates isn't kept
        assertEquals(listOf(wrapped), list)
        assertEquals(wrapped, compositionOf(list, wrapped.text))
        assertNull(compositionOf(list, "a cat"))
    }

    @Test
    fun rememberedKeepsTheNewestFirst_replacingTheEdited_andAtMostEight() {
        val a = PromptComposition("a").with(golden)
        val b = PromptComposition("b").with(golden)
        val edited = a.copy(original = "ab")
        assertEquals(listOf(edited, b), remembered(listOf(a, b), edited, replacing = a))
        val many = (1..12).fold(emptyList<PromptComposition>()) { acc, i -> remembered(acc, PromptComposition("p$i").with(golden)) }
        assertEquals(PromptComposition.KEPT, many.size)
        assertEquals("p12", many.first().original)
    }
}
