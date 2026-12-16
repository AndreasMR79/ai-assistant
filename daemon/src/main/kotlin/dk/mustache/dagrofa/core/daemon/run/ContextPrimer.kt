package dk.mustache.dagrofa.core.daemon.run

import dk.mustache.dagrofa.core.daemon.DaemonConfig
import dk.mustache.dagrofa.core.engram.EngramConfig
import dk.mustache.dagrofa.core.engram.EngramResult
import dk.mustache.dagrofa.core.engram.HandoffResumeResult
import dk.mustache.dagrofa.core.engram.HandoffSection
import dk.mustache.dagrofa.core.engram.engramClient
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.Path

const val CONTEXT_FILE_ENV = "DAGROFA_AI_CONTEXT_FILE"

private const val CONTEXT_TIMEOUT_MS = 2_500L

private const val MAX_SECTIONS = 8
private const val MEMORY_LIMIT = 5

private const val DEFAULT_BRANCH = "_default"

internal data class PrimedContext(
    val file: Path,
    val found: Boolean,
    val notice: String?,
)

internal suspend fun primeAgentContext(config: DaemonConfig, project: String): PrimedContext? {
    val client = engramClient(EngramConfig(baseUrl = config.serverUrl, bearerToken = config.token))
    return try {
        withTimeoutOrNull(CONTEXT_TIMEOUT_MS) {
            val resume = (
                client.resumeHandoff(
                    project = project,
                    branch = DEFAULT_BRANCH,
                    maxSections = MAX_SECTIONS,
                ) as? EngramResult.Ok
                )?.value
            val memoryHits = (
                client.memoryContext(
                    project = project,
                    context = contextQuery(project),
                    limit = MEMORY_LIMIT,
                ) as? EngramResult.Ok
                )?.value?.count ?: 0

            val file = contextFilePath(project)
            Files.createDirectories(file.parent)
            Files.writeString(file, renderContextMarkdown(project, resume, memoryHits))

            val found = resume?.latestHandoffId != null || memoryHits > 0
            val notice = if (found) {
                val blockers = resume.sectionItems(HandoffSection.BLOCKERS).size
                val steps = resume.sectionItems(HandoffSection.NEXT_STEPS).size
                "[cadence] resumed context for '$project' — $memoryHits memories, " +
                    "$blockers blocker(s), $steps next step(s); primer at $file"
            } else {
                null
            }
            PrimedContext(file, found, notice)
        }
    } catch (e: Exception) {
        null
    } finally {
        client.close()
    }
}

internal fun contextFilePath(project: String): Path =
    DaemonConfig.home.resolve("context").resolve("${slugify(project)}.md")

internal fun contextQuery(project: String): String =
    "Resuming work on project '$project'. Recent decisions, open blockers, and the next steps to take."

private fun renderContextMarkdown(
    project: String,
    resume: HandoffResumeResult?,
    memoryHits: Int,
): String {
    val summary = resume.sectionText(HandoffSection.SUMMARY)
    val nextSteps = resume.sectionItems(HandoffSection.NEXT_STEPS)
    val blockers = resume.sectionItems(HandoffSection.BLOCKERS)
    val mentalModel = resume.sectionText(HandoffSection.MENTAL_MODEL)

    return buildString {
        appendLine("# Resumed context — $project")
        appendLine()
        appendLine("_dagrofa-ai loaded this from Engram when your focus block started._")
        appendLine()
        if (summary != null) {
            appendLine("## Where we left off")
            appendLine(summary)
            appendLine()
        }
        if (mentalModel != null) {
            appendLine("## Mental model")
            appendLine(mentalModel)
            appendLine()
        }
        if (nextSteps.isNotEmpty()) {
            appendLine("## Next steps")
            nextSteps.forEach { appendLine("- $it") }
            appendLine()
        }
        if (blockers.isNotEmpty()) {
            appendLine("## Open blockers")
            blockers.forEach { appendLine("- $it") }
            appendLine()
        }
        appendLine("## Relevant memories")
        if (memoryHits > 0) {
            appendLine("$memoryHits memory(ies) matched this context — query Engram for detail.")
        } else {
            appendLine("None matched yet.")
        }
        if (summary == null && nextSteps.isEmpty() && blockers.isEmpty() && memoryHits == 0) {
            appendLine()
            appendLine("_No prior context — this is a cold start._")
        }
    }
}

private fun HandoffResumeResult?.sectionItems(name: String): List<String> =
    this?.topSections?.firstOrNull { it.sectionName == name }?.items ?: emptyList()

private fun HandoffResumeResult?.sectionText(name: String): String? =
    this?.topSections?.firstOrNull { it.sectionName == name }?.sectionText?.takeIf { it.isNotBlank() }

private fun slugify(s: String): String {
    if (s.isEmpty()) return "project"
    val out = StringBuilder(s.length)
    var lastDash = false
    for (c in s.lowercase()) {
        if (c.isLetterOrDigit()) {
            out.append(c)
            lastDash = false
        } else if (!lastDash) {
            out.append('-')
            lastDash = true
        }
    }
    return out.toString().trim('-').ifEmpty { "project" }
}
