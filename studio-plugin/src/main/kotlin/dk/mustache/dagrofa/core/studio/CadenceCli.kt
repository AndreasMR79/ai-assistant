package dk.mustache.dagrofa.core.studio

import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.Paths

internal const val CLI_NAME = "dagrofa-ai"

internal const val CLI_PATH_ENV = "DAGROFA_AI_CLI"

internal object CadenceCli {

    private const val MAIN_CLASS = "dk.mustache.dagrofa.core.daemon.MainKt"

    private const val REPO_LAUNCHER = "daemon/build/install/$CLI_NAME/bin/$CLI_NAME"

    private val FALLBACK_BIN_DIRS = listOf("/usr/local/bin", "/opt/homebrew/bin")

    fun resolve(projectBasePath: String?): String? = resolve(
        projectBasePath = projectBasePath,
        env = { name -> EnvironmentUtil.getValue(name) ?: System.getenv(name) },
        isExecutable = { path -> Files.isExecutable(Paths.get(path)) },
    )

    fun resolve(
        projectBasePath: String?,
        env: (String) -> String?,
        isExecutable: (String) -> Boolean,
    ): String? = candidates(projectBasePath, env).firstOrNull(isExecutable)

    fun candidates(projectBasePath: String?, env: (String) -> String?): List<String> {
        val home = env("HOME") ?: System.getProperty("user.home")
        val pathDirs = env("PATH").orEmpty().split(':').filter { it.isNotBlank() }
        val userDirs = listOfNotNull(home?.let { "$it/.local/bin" }, home?.let { "$it/bin" })
        val dirs = (pathDirs + userDirs + FALLBACK_BIN_DIRS).distinct()
        return buildList {
            env(CLI_PATH_ENV)?.takeIf { it.isNotBlank() }?.let(::add)
            dirs.forEach { add("${it.trimEnd('/')}/$CLI_NAME") }
            projectBasePath?.takeIf { it.isNotBlank() }?.let { add("${it.trimEnd('/')}/$REPO_LAUNCHER") }
        }.distinct()
    }

    fun superviseCommand(cli: String, projectSlug: String, agentCommand: String): String {
        val agent = agentCommand.split(' ', '\t')
            .filter { it.isNotBlank() }
            .ifEmpty { listOf(DEFAULT_AGENT_COMMAND) }
        return buildString {
            append(quote(cli))
            append(" run --kind=agent --project=")
            append(quote(projectSlug))
            append(" --")
            agent.forEach {
                append(' ')
                append(quote(it))
            }
        }
    }

    fun isSupervisorProcess(command: String, arguments: List<String>): Boolean {
        if ("run" !in arguments) return false
        return (listOf(command) + arguments).any { token ->
            token.substringAfterLast('/') == CLI_NAME || token == MAIN_CLASS
        }
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
