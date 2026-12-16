package dk.mustache.dagrofa.core.daemon.pty

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemTerminalRevealerTest {
    private val selfPid = ProcessHandle.current().pid()

    @Test
    fun ancestry_starts_at_the_process_and_walks_upward() {
        val chain = SystemTerminalRevealer.ancestry(selfPid)
        assertTrue(chain.isNotEmpty(), "ancestry must include the process itself")
        assertEquals(selfPid, chain.first(), "the process itself comes first")
        assertEquals(chain.distinct(), chain, "a pid must not repeat in the chain")
        assertTrue(chain.size <= 12, "the walk is capped, got ${chain.size}")
    }

    @Test
    fun ancestry_of_an_unknown_pid_is_empty() {
        assertEquals(emptyList(), SystemTerminalRevealer.ancestry(Long.MAX_VALUE))
    }

    @Test
    fun candidate_ttys_are_distinct_and_app_end_first() {
        val chain = SystemTerminalRevealer.ancestry(selfPid)
        val ttys = SystemTerminalRevealer.candidateTtys(selfPid)
        assertEquals(ttys.distinct(), ttys, "candidates must be de-duplicated")

        val ownTty = SystemTerminalRevealer.ttyOf(selfPid)
        if (ownTty != null && ttys.size > 1) {
            assertEquals(ownTty, ttys.last(), "the process's own tty is tried last")
        }
        val walked = chain.mapNotNull { SystemTerminalRevealer.ttyOf(it) }.distinct().reversed()
        assertEquals(walked, ttys)
    }

    @Test
    fun tty_of_a_process_without_a_controlling_terminal_is_null() {
        assertEquals(null, SystemTerminalRevealer.ttyOf(1L))
    }

    @Test
    fun activating_an_ide_never_hands_it_a_folder() {
        assertEquals(
            "open '/Applications/Android Studio.app'",
            SystemTerminalRevealer.activateCommand("/Applications/Android Studio.app"),
        )
    }

    @Test
    fun the_bundle_of_a_process_is_the_app_its_binary_lives_in() {
        assertEquals(
            "/Applications/Android Studio.app",
            SystemTerminalRevealer.bundleOfCommand("/Applications/Android Studio.app/Contents/MacOS/studio"),
        )
        assertNull(SystemTerminalRevealer.bundleOfCommand("/usr/bin/java"))
    }
}
