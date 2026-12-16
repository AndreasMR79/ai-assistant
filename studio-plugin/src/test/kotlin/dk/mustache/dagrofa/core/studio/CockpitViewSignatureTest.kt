package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.api.CockpitSnapshot
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import dk.mustache.dagrofa.core.calendar.FocusSnapshot
import dk.mustache.dagrofa.core.calendar.Recurrence
import dk.mustache.dagrofa.core.calendar.WorkSlot
import dk.mustache.dagrofa.core.calendar.WorkSlotId
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.seconds

class CockpitViewSignatureTest {

    private val now = Instant.parse("2026-09-18T11:08:22Z")

    private fun slot(end: LocalTime = LocalTime(15, 0)) = WorkSlot(
        id = WorkSlotId("f94360a6"),
        start = LocalTime(10, 0),
        end = end,
        projects = listOf(ProjectId("dagrofa-core")),
        recurrence = Recurrence(date = LocalDate(2026, 9, 18)),
    )

    private val core = ProjectId("dagrofa-core")
    private val daemon = ProjectId("daemon")

    private fun focus(
        now: Instant,
        focus: ProjectId? = core,
        remainingSec: Int = 3_600,
        pausedFocus: ProjectId? = null,
        slotIsLive: Boolean = true,
    ) = FocusSnapshot(
        now = now,
        slotIsLive = slotIsLive,
        focus = focus,
        remainingSec = remainingSec,
        queue = listOf(core, daemon),
        pausedFocus = pausedFocus,
    )

    private fun view(
        now: Instant,
        end: LocalTime = LocalTime(15, 0),
        momentum: Int = 50,
        focus: FocusSnapshot? = null,
    ) = CockpitView(
        snapshot = CockpitSnapshot(now = now, momentumScore = momentum),
        slots = listOf(slot(end)),
        focus = focus ?: focus(now),
    )

    @Test
    fun `the server clock ticking is not a repaint`() {
        val first = view(now)
        val second = view(now + 1.seconds)
        assertNotEquals(first, second)
        assertEquals(first.signature, second.signature)
    }

    @Test
    fun `the focus clock ticking is not a repaint`() {
        val first = view(now)
        val second = view(now, focus = focus(now + 1.seconds, remainingSec = 3_599))
        assertNotEquals(first, second)
        assertEquals(first.heroSignature, second.heroSignature)
    }

    @Test
    fun `pausing repaints the hero`() {
        val running = view(now)
        val paused = view(now, focus = focus(now, pausedFocus = core))
        assertNotEquals(running.heroSignature, paused.heroSignature)
    }

    @Test
    fun `a rotation step repaints the hero`() {
        assertNotEquals(view(now).heroSignature, view(now, focus = focus(now, focus = daemon)).heroSignature)
        assertNotEquals(view(now).heroSignature, view(now, focus = focus(now, slotIsLive = false)).heroSignature)
    }

    @Test
    fun `the rotation never rebuilds the lists`() {
        val running = view(now)
        assertEquals(running.signature, view(now, focus = focus(now, focus = daemon)).signature)
        assertEquals(running.signature, view(now, focus = focus(now, pausedFocus = core)).signature)
    }

    @Test
    fun `a changed slot repaints`() {
        assertNotEquals(view(now).signature, view(now, end = LocalTime(14, 0)).signature)
    }

    @Test
    fun `real changes still repaint`() {
        assertNotEquals(view(now).signature, view(now, momentum = 80).signature)
        assertNotEquals(view(now).signature, CockpitView(error = "no cockpit").signature)
    }
}
