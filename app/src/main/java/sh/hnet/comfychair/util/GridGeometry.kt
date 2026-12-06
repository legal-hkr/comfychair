package sh.hnet.comfychair.util

/**
 * The Gallery's steps, as the family's Gallery (without its month view, which needs dates): columns on a phone; tablets
 * get more at every step.
 */
enum class GridStep(val columns: Int) {
    HUGE(2),
    LARGE(3),
    MEDIUM(4),
    SMALL(5);

    companion object {
        val DEFAULT = LARGE

        fun of(name: String?): GridStep = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** A rectangle in pixels. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun shifted(dy: Float) = Box(left, top + dy, right, bottom + dy)
}

/**
 * Where every tile of the grid lies (the pinch's morph, as the family's Gallery): square tiles in lines, `gap` apart,
 * as `LazyVerticalGrid` with fixed columns lays them out, so the pinch can move each tile between its place at one step
 * and at the next.
 */
class GridGeometry private constructor(
    val keys: List<String>,
    private val tops: FloatArray,
    private val lefts: FloatArray,
    private val sizes: FloatArray,
    val height: Float,
    val cell: Float,
) {
    private val indexOf: Map<String, Int> = keys.withIndex().associate { (i, key) -> key to i }

    fun index(key: String): Int? = indexOf[key]

    fun box(index: Int) = Box(lefts[index], tops[index], lefts[index] + sizes[index], tops[index] + sizes[index])

    /** The tiles any part of which lies between [from] and [to] (content pixels), in order. */
    fun between(from: Float, to: Float): IntRange {
        if (keys.isEmpty()) return IntRange.EMPTY
        // The first tile ending below [from], then on while tiles start above [to]
        var low = 0
        var high = keys.lastIndex
        while (low < high) {
            val mid = (low + high) / 2
            if (tops[mid] + sizes[mid] < from) low = mid + 1 else high = mid
        }
        var last = low
        while (last + 1 <= keys.lastIndex && tops[last + 1] <= to) last++
        return low..last
    }

    /**
     * Where the grid stands when the content's [y] (pixels from its very top) is at the top of the screen: the grid's
     * index of the tile there and how far into it, never negative.
     */
    fun scrollTo(y: Float): Pair<Int, Int> {
        val start = tops.firstOrNull() ?: 0f
        if (y < start || keys.isEmpty()) return 0 to Math.round(y.coerceAtLeast(0f))
        // The last tile starting at or above y: its line is the first on screen
        var low = 0
        var high = keys.lastIndex
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (tops[mid] <= y) low = mid else high = mid - 1
        }
        return low to Math.round(y - tops[low])
    }

    companion object {
        /**
         * The layout of the tiles [keys] in [columns] columns across [width] pixels, [gap] between cells and lines,
         * [bottom] pixels of padding under the last line. In whole pixels as `LazyVerticalGrid` lays them out
         * (`GridCells.Fixed`): the cells share the width less the gaps, the first ones a pixel wider for what doesn't
         * divide, and a line is as high as its widest cell (fractions drifted from the real grid line by line, and the
         * grid jumped when it took over from the pinch's layer, the family's Gallery).
         */
        fun of(keys: List<String>, columns: Int, width: Int, gap: Int, bottom: Int = 0): GridGeometry {
            val inner = width - gap * (columns - 1)
            val slot = inner / columns
            val wider = inner % columns
            val cellWidths = IntArray(columns) { slot + if (it < wider) 1 else 0 }
            val cellLefts = IntArray(columns).also { for (c in 1 until columns) it[c] = it[c - 1] + cellWidths[c - 1] + gap }
            val n = keys.size
            val tops = FloatArray(n)
            val lefts = FloatArray(n)
            val sizes = FloatArray(n)
            // Every line is as high as its widest cell, the first
            val line = cellWidths[0]
            for (i in 0 until n) {
                val column = i % columns
                tops[i] = ((i / columns) * (line + gap)).toFloat()
                lefts[i] = cellLefts[column].toFloat()
                sizes[i] = cellWidths[column].toFloat()
            }
            val lines = (n + columns - 1) / columns
            val height = if (lines == 0) 0 else lines * line + (lines - 1) * gap + bottom
            return GridGeometry(keys, tops, lefts, sizes, height.toFloat(), slot.toFloat())
        }
    }
}

/** Between two numbers by [t]. */
fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/** Between two boxes by [t]. */
fun lerp(a: Box, b: Box, t: Float) = Box(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))

/**
 * The pinch between the grid's steps by thresholds (as the family's Gallery and ComfyChair's workflow canvas): the
 * fingers don't move the tiles; spreading them [THRESHOLD] times apart (or closing them as much) since the last change
 * switches to the neighboring step at once, and the change then runs through by itself. The zoom counts again from 1
 * after each change, so going back needs the same way back: a pinch near a threshold doesn't flicker between two steps.
 */
object PinchSteps {
    const val THRESHOLD = 1.25f

    /**
     * Where the pinch stands after the fingers' [zoom] (since the last change) at [step]: the step it changes to, or
     * null, and the zoom to count on with. At the first or last step the zoom doesn't build up beyond 1 in the
     * direction there is no step, so the way back starts at once.
     */
    fun track(step: GridStep, zoom: Float): Pair<GridStep?, Float> {
        val steps = GridStep.entries
        val i = steps.indexOf(step)
        return when {
            // Spread: fewer, larger tiles
            zoom >= THRESHOLD && i > 0 -> steps[i - 1] to 1f
            zoom <= 1f / THRESHOLD && i < steps.lastIndex -> steps[i + 1] to 1f
            i == 0 -> null to zoom.coerceAtMost(1f)
            i == steps.lastIndex -> null to zoom.coerceAtLeast(1f)
            else -> null to zoom
        }
    }
}

/** One tile of the pinch's layer, by its key: where it is drawn now. */
data class MorphPiece(val key: String, val box: Box)

object Morphs {
    /**
     * Where a layout lies on screen during a pinch: the anchor tile with the fingers ([pivotY]) at the same place in it
     * ([fy], 0–1 down the tile), kept from leaving a gap above the first tile or below the last.
     */
    fun offset(geo: GridGeometry, anchor: Int, pivotY: Float, fy: Float, viewport: Float): Float {
        val box = geo.box(anchor)
        val wanted = pivotY - fy * box.height - box.top
        val lowest = if (geo.height > viewport) viewport - geo.height else 0f
        return wanted.coerceIn(lowest, 0f)
    }

    /**
     * The pinch's layer between [from] and [to] at [t]: every tile visible (with a margin) in either, between its two
     * places (both layouts hold the same tiles: one seen only in one of them flies in or out of the screen).
     */
    fun pieces(from: GridGeometry, to: GridGeometry, anchor: String, pivotY: Float, fy: Float, viewport: Float, t: Float): List<MorphPiece> {
        val fromAnchor = from.index(anchor) ?: return emptyList()
        val toAnchor = to.index(anchor) ?: return emptyList()
        val fromOffset = offset(from, fromAnchor, pivotY, fy, viewport)
        val toOffset = offset(to, toAnchor, pivotY, fy, viewport)
        val margin = viewport / 4f
        val keys = LinkedHashSet<String>()
        for (i in from.between(-fromOffset - margin, -fromOffset + viewport + margin)) keys.add(from.keys[i])
        for (i in to.between(-toOffset - margin, -toOffset + viewport + margin)) keys.add(to.keys[i])
        val pieces = ArrayList<MorphPiece>(keys.size)
        for (key in keys) {
            val a = from.index(key) ?: continue
            val b = to.index(key) ?: continue
            val box = lerp(from.box(a).shifted(fromOffset), to.box(b).shifted(toOffset), t)
            if (box.bottom >= 0f && box.top <= viewport) pieces.add(MorphPiece(key, box))
        }
        return pieces
    }
}
