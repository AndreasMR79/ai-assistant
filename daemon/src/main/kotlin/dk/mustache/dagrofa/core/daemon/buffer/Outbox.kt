package dk.mustache.dagrofa.core.daemon.buffer

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dk.mustache.dagrofa.core.daemon.db.OutboxDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

class Outbox private constructor(dbPath: Path) {

    private val mutex = Mutex()
    private val db: OutboxDatabase

    init {
        Files.createDirectories(dbPath.parent)
        val driver = JdbcSqliteDriver("jdbc:sqlite:$dbPath")
        OutboxDatabase.Schema.create(driver)
        db = OutboxDatabase(driver)
    }

    suspend fun enqueue(eventJson: String): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            db.outboxQueries.enqueue(eventJson, System.currentTimeMillis())
        }
    }

    suspend fun size(): Int = mutex.withLock {
        withContext(Dispatchers.IO) { db.outboxQueries.count().executeAsOne().toInt() }
    }

    suspend fun drain(send: suspend (String) -> Boolean): Unit = mutex.withLock {
        val rows = withContext(Dispatchers.IO) { db.outboxQueries.all().executeAsList() }
        for (row in rows) {
            if (!send(row.payload)) break
            withContext(Dispatchers.IO) { db.outboxQueries.deleteById(row.id) }
        }
    }

    companion object {
        private val instances = ConcurrentHashMap<String, Outbox>()

        fun open(dbPath: Path): Outbox =
            instances.computeIfAbsent(dbPath.toAbsolutePath().normalize().toString()) { Outbox(dbPath) }
    }
}
