package dk.mustache.dagrofa.core.daemon.buffer

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OutboxTest {

    @Test
    fun concurrent_opens_of_the_same_database_do_not_fail() {
        val dir = Files.createTempDirectory("outbox-concurrent")
        val dbPath = dir.resolve("outbox-run-1.db")
        val threads = 8
        val start = CountDownLatch(1)
        val failures = CopyOnWriteArrayList<Throwable>()
        val opened = CopyOnWriteArrayList<Outbox>()

        val workers = (1..threads).map {
            Thread {
                start.await()
                try {
                    opened += Outbox.open(dbPath)
                } catch (e: Throwable) {
                    failures += e
                }
            }
        }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join(10_000) }

        assertTrue(failures.isEmpty(), "opening the outbox concurrently failed: ${failures.map { it.message }}")
        assertEquals(threads, opened.size)
        opened.forEach { assertSame(opened.first(), it, "every opener must share one outbox per database file") }
    }

    @Test
    fun reopening_an_existing_database_keeps_its_rows() {
        val dir = Files.createTempDirectory("outbox-reopen")
        val dbPath = dir.resolve("outbox-run-2.db")

        runBlocking {
            Outbox.open(dbPath).enqueue("""{"id":"e1"}""")
            assertEquals(1, Outbox.open(dbPath).size())
        }
    }
}
