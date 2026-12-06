package sh.hnet.comfychair

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The built-in workflows are listed by hand (R8 and the resource shrinker don't see reflection): the list must match res/raw. */
class BuiltInWorkflowsTest {

    @Test
    fun everyWorkflowInResRaw_isListed_andNothingElse() {
        val files = File("src/main/res/raw").listFiles { file -> file.extension == "json" }.orEmpty().map { it.nameWithoutExtension }.sorted()
        // Reflection is fine here: the test runs on the unshrunk R class
        val ids = files.associateWith { R.raw::class.java.getField(it).getInt(null) }
        // Each name with its own resource: the name gives the workflow's type and ID
        assertEquals(ids, WorkflowManager.BUILT_IN_WORKFLOWS.toMap())
        assertEquals(files.size, WorkflowManager.BUILT_IN_WORKFLOWS.size)
    }
}
