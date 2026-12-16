package dk.mustache.dagrofa.core.daemon

import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

val daemonJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

data class DaemonConfig(
    val serverUrl: String,
    val token: String?,
) {
    companion object {
        private const val DEFAULT_SERVER = "http://localhost:8080"

        val home: Path = Paths.get(System.getProperty("user.home"), ".cadence")

        fun load(): DaemonConfig {
            val fromFile = readConfigToml()
            val server = System.getenv("DAGROFA_AI_SERVER")
                ?: fromFile["server"]
                ?: DEFAULT_SERVER
            val token = System.getenv("DAGROFA_AI_TOKEN") ?: fromFile["token"]
            return DaemonConfig(serverUrl = server.trimEnd('/'), token = token?.takeIf { it.isNotBlank() })
        }

        private fun readConfigToml(): Map<String, String> {
            val file = home.resolve("config.toml")
            if (!Files.isRegularFile(file)) return emptyMap()
            val kv = Regex("""^\s*(\w+)\s*=\s*"([^"]*)"\s*$""")
            return Files.readAllLines(file)
                .mapNotNull { line -> kv.matchEntire(line)?.let { it.groupValues[1] to it.groupValues[2] } }
                .toMap()
        }
    }
}
