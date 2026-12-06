package sh.hnet.comfychair.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Gallery's grid as the pinch's layer sees it (ported from the family's Gallery). */
class GridGeometryTest {
    private val keys = (1..7).map { "k$it" }

    @Test
    fun linesAsTheGridLaysThemOut() {
        val g = GridGeometry.of(keys, columns = 4, width = 400, gap = 0)
        assertEquals(Box(0f, 0f, 100f, 100f), g.box(0))
        assertEquals(Box(300f, 0f, 400f, 100f), g.box(3))
        // The fifth on the next line
        assertEquals(Box(0f, 100f, 100f, 200f), g.box(4))
        assertEquals(200f, g.height)
    }

    @Test
    fun gapsBetweenCellsAndLines_andThePaddingBelow() {
        val g = GridGeometry.of(keys, columns = 4, width = 406, gap = 2, bottom = 30)
        assertEquals(100f, g.cell)
        assertEquals(Box(102f, 0f, 202f, 100f), g.box(1))
        assertEquals(102f, g.box(4).top)
        assertEquals(100f + 2f + 100f + 30f, g.height)
    }

    @Test
    fun wholePixelsAsLazyVerticalGrid() {
        // 1080 px, 7 columns, 3 px gaps: 1062 px of cells, 151 each and the first five 152 (as GridCells.Fixed)
        val g = GridGeometry.of(keys, columns = 7, width = 1080, gap = 3)
        assertEquals(Box(0f, 0f, 152f, 152f), g.box(0))
        assertEquals(Box(155f, 0f, 307f, 152f), g.box(1))
        assertEquals(151f, g.box(6).width)
    }

    @Test
    fun whereTheGridStands() {
        val g = GridGeometry.of(keys, columns = 4, width = 400, gap = 0)
        // 110 px down: 10 px into the second line (any of its tiles puts the line first)
        assertEquals(6 to 10, g.scrollTo(110f))
        assertEquals(3 to 0, g.scrollTo(0f))
        assertEquals(3 to 60, g.scrollTo(60f))
    }

    @Test
    fun tilesInARange() {
        val g = GridGeometry.of(keys, columns = 4, width = 400, gap = 0)
        assertEquals(0..3, g.between(0f, 40f))
        assertEquals(0..6, g.between(60f, 150f))
        assertEquals(4..6, g.between(150f, 1000f))
    }

    @Test
    fun pinchStepsByThresholds() {
        // Below the threshold nothing changes, the zoom goes on counting
        assertEquals(null to 1.2f, PinchSteps.track(GridStep.LARGE, 1.2f))
        // Spread past it: the larger step, counting again from 1; closed past it: the smaller
        assertEquals(GridStep.HUGE to 1f, PinchSteps.track(GridStep.LARGE, 1.3f))
        assertEquals(GridStep.MEDIUM to 1f, PinchSteps.track(GridStep.LARGE, 0.79f))
        // At the ends the zoom doesn't build up where there is no step: the way back starts at once
        assertEquals(null to 1f, PinchSteps.track(GridStep.HUGE, 1.6f))
        assertEquals(null to 1f, PinchSteps.track(GridStep.SMALL, 0.5f))
    }

    @Test
    fun theAnchorTileStaysUnderTheFingers() {
        // A long grid, so neither end holds the layouts back
        val many = (1..200).map { "k$it" }
        val from = GridGeometry.of(many, columns = 3, width = 300, gap = 0)
        val to = GridGeometry.of(many, columns = 4, width = 400, gap = 0)
        val viewport = 800f
        val anchor = "k40"
        for (t in listOf(0f, 1f)) {
            val piece = Morphs.pieces(from, to, anchor, pivotY = 500f, fy = 0.5f, viewport = viewport, t = t).first { it.key == anchor }
            // The fingers at the same place in the tile at both ends of the change
            assertEquals(500f, piece.box.top + piece.box.height / 2f, 0.5f)
        }
    }

    @Test
    fun noGapAboveTheFirstLine() {
        val g = GridGeometry.of(keys, columns = 4, width = 400, gap = 0)
        // Fingers low on the first tile: the layout doesn't move down past its top
        assertEquals(0f, Morphs.offset(g, 0, pivotY = 700f, fy = 0f, viewport = 800f))
        assertTrue(Morphs.pieces(g, g, "k1", 700f, 0f, 800f, 0.5f).all { it.box.top >= 0f })
    }

    @Test
    fun stepsByName_withTheDefaultForAnythingElse() {
        assertEquals(GridStep.SMALL, GridStep.of("SMALL"))
        assertEquals(GridStep.LARGE, GridStep.of("MONTHS"))
        assertEquals(GridStep.LARGE, GridStep.of(null))
    }
}
