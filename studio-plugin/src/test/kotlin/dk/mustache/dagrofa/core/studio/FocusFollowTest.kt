package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FocusFollowTest {

    private val core = ProjectId("dagrofa-core")
    private val butik = ProjectId("DGFS Butik")

    private val here = "/Users/dev/cmp_projekter/dagrofa-core"
    private val elsewhere = "/Users/dev/dagrofa-s-engros-android"

    @Test
    fun `the first reading after a reload brings the focused window forward`() {
        assertTrue(FocusFollow().accept(core, here, here))
    }

    @Test
    fun `the first reading leaves a window the server is not focused on alone`() {
        assertFalse(FocusFollow().accept(butik, elsewhere, here))
    }

    @Test
    fun `focus moving onto this project brings it forward`() {
        val follow = FocusFollow()
        follow.accept(butik, elsewhere, here)
        assertTrue(follow.accept(core, here, here))
    }

    @Test
    fun `holding focus does not raise the window again`() {
        val follow = FocusFollow()
        assertTrue(follow.accept(core, here, here))
        assertFalse(follow.accept(core, here, here))
        assertFalse(follow.accept(core, here, here))
    }

    @Test
    fun `focus on another project leaves this window alone`() {
        val follow = FocusFollow()
        follow.accept(core, here, here)
        assertFalse(follow.accept(butik, elsewhere, here))
    }

    @Test
    fun `focus coming back after a gap raises the window`() {
        val follow = FocusFollow()
        follow.accept(core, here, here)
        assertFalse(follow.accept(null, null, here))
        assertTrue(follow.accept(core, here, here))
    }

    @Test
    fun `a focused project the server gave no folder never raises a window`() {
        val follow = FocusFollow()
        follow.accept(butik, elsewhere, here)
        assertFalse(follow.accept(core, null, here))
    }

    @Test
    fun `a window with no folder is never raised`() {
        assertFalse(FocusFollow().accept(core, here, null))
    }

    @Test
    fun `the same folder spelled differently still matches`() {
        assertTrue(FocusFollow().accept(core, "$here/", "$here/./"))
    }

    @Test
    fun `focus on this window's folder is this window's to serve`() {
        assertTrue(focusIsHere(core, here, here, localId = null))
    }

    @Test
    fun `focus held on this project stays this window's, reading after reading`() {
        repeat(3) { assertTrue(focusIsHere(core, here, here, localId = core)) }
    }

    @Test
    fun `a project registered after the stream connected is matched on its id`() {
        assertTrue(focusIsHere(core, focusPath = null, basePath = here, localId = core))
    }

    @Test
    fun `focus elsewhere is not this window's, whatever the server knows`() {
        assertFalse(focusIsHere(butik, elsewhere, here, localId = core))
        assertFalse(focusIsHere(butik, focusPath = null, basePath = here, localId = core))
    }

    @Test
    fun `an idle schedule leaves every window alone`() {
        assertFalse(focusIsHere(null, null, here, localId = core))
    }

    @Test
    fun `a window with no folder and no id of its own is never the focused one`() {
        assertFalse(focusIsHere(core, here, basePath = null, localId = null))
    }
}
