package sh.hnet.comfychair.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reference image slots of Editing workflows (GH #65 follow-up: more than two). */
class ReferenceImagesTest {
    @Test
    fun slotsComeFromBothPlaceholderNames_inOrder_withinTheLimit() {
        val placeholders = setOf("reference_image_10", "positive_prompt", "reference_image_2", "reference_1", "reference_image_17")
        assertEquals(listOf(1, 2, 10), ReferenceImages.slots(placeholders))
        assertTrue(ReferenceImages.slots(setOf("image_filename", "reference_image")).isEmpty())
    }

    @Test
    fun aValueNamesItsSlot() {
        assertEquals(3, ReferenceImages.slotOf("{{reference_image_3}}"))
        assertEquals(12, ReferenceImages.slotOf("{{reference_12}}"))
        assertEquals(2, ReferenceImages.slotOf("reference_image_2.png [input]"))
        assertNull(ReferenceImages.slotOf("uploaded_image.png [input]"))
        assertNull(ReferenceImages.slotOf("my_reference_image_2.png"))
    }

    @Test
    fun fillingASlotLeavesTheSlotsSharingItsDigits() {
        val json = """{"a": "{{reference_image_1}}", "b": "{{reference_image_11}}", "c": "reference_image_1.png [input]"}"""
        val filled = ReferenceImages.fill(json, 1, "ref.png [input]")
        assertEquals("""{"a": "ref.png [input]", "b": "{{reference_image_11}}", "c": "ref.png [input]"}""", filled)
    }

    @Test
    fun onlyTheMarkerCountsAsOne() {
        assertTrue(ReferenceImages.isMarker("reference_image_7.png [input]"))
        assertFalse(ReferenceImages.isMarker("reference_image_7.png"))
        assertTrue(TemplateKeyRegistry.isAppManagedValue("reference_image_14.png [input]"))
    }
}
