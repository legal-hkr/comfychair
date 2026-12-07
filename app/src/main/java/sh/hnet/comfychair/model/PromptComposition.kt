package sh.hnet.comfychair.model

import androidx.compose.runtime.Immutable

/**
 * Templates of the prompt library (GH #64), as the "styles" of other Stable Diffusion front ends: a saved prompt with
 * [PLACEHOLDER] in it once wraps the prompt being written, before it, after it, or around it.
 */
object PromptTemplates {
    /** Where a template takes the prompt it wraps; never translated. */
    const val PLACEHOLDER = "{prompt}"

    /** How many times [text] holds the placeholder. */
    fun count(text: CharSequence): Int {
        var count = 0
        var from = 0
        while (true) {
            val at = text.indexOf(PLACEHOLDER, from)
            if (at < 0) return count
            count++
            from = at + PLACEHOLDER.length
        }
    }

    /**
     * Whether [text] is a template: the placeholder exactly once (more is refused when saving), with something around
     * it (the placeholder alone would only give the prompt back).
     */
    fun isTemplate(text: CharSequence): Boolean = count(text) == 1 && text.trim().length > PLACEHOLDER.length
}

/** A template applied around the prompt: the saved prompt it came from, with its text as it was then. */
@Immutable
data class PromptBrick(val presetId: String, val text: String) {
    val before: String get() = text.substringBefore(PromptTemplates.PLACEHOLDER)
    val after: String get() = text.substringAfter(PromptTemplates.PLACEHOLDER, "")
}

/**
 * The prompt as the user's own words ([original]) and the templates applied around them, innermost first. The prompt
 * itself stays plain text, as generated and stored; a composition only explains it, and holds while its [text] is the
 * prompt's: any other change (a plain saved prompt, Clear, Reset, the prompt restored or loaded) leaves it behind
 * without anything to clear. The editor edits only the original, showing the templates' text around it.
 */
@Immutable
data class PromptComposition(val original: String, val bricks: List<PromptBrick> = emptyList()) {
    /** All the templates' text before the original, the outermost first. */
    val before: String = bricks.fold("") { acc, brick -> brick.before + acc }

    /** All the templates' text after the original, the innermost first. */
    val after: String = bricks.fold("") { acc, brick -> acc + brick.after }

    /** The prompt it makes. */
    val text: String = before + original + after

    /** Where the original lies in [text]. */
    val originalStart: Int get() = before.length
    val originalEnd: Int get() = before.length + original.length

    fun applies(presetId: String): Boolean = bricks.any { it.presetId == presetId }

    /** With [brick] as the outermost. */
    fun with(brick: PromptBrick) = copy(bricks = bricks + brick)

    /** Without the template of [presetId], wherever it was: the rest stay in their order. */
    fun without(presetId: String) = copy(bricks = bricks.filterNot { it.presetId == presetId })

    /**
     * With the template of [presetId] made part of the original, and the templates inside it too, as their text is
     * inside its text: the original stays one piece of text the user can edit. The outer templates stay.
     */
    fun merged(presetId: String): PromptComposition {
        val index = bricks.indexOfFirst { it.presetId == presetId }
        if (index < 0) return this
        return PromptComposition(PromptComposition(original, bricks.take(index + 1)).text, bricks.drop(index + 1))
    }

    companion object {
        /** How many compositions a screen keeps: its prompts (two in Image to image, one per server) and Undo. */
        const val KEPT = 8
    }
}

/** The composition among [compositions] that makes [text], with templates applied; the most recent first. */
fun compositionOf(compositions: List<PromptComposition>, text: String): PromptComposition? =
    compositions.firstOrNull { it.bricks.isNotEmpty() && it.text == text }

/** [compositions] with [composition] as the most recent (replacing [replacing]), only those with templates, at most [PromptComposition.KEPT]. */
fun remembered(compositions: List<PromptComposition>, composition: PromptComposition, replacing: PromptComposition? = null): List<PromptComposition> =
    (listOf(composition) + compositions.filter { it != composition && it != replacing })
        .filter { it.bricks.isNotEmpty() }
        .take(PromptComposition.KEPT)
