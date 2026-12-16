package dk.mustache.dagrofa.core.daemon.scan

import java.nio.file.Files
import java.nio.file.Paths

object ProjectScanner {

    private val markers = listOf(
        ".git", "build.gradle.kts", "build.gradle", "settings.gradle.kts",
        "package.json", "Cargo.toml", "go.mod", "pom.xml", "pyproject.toml",
    )

    private val roots = listOf("Projects", "code", "Developer", "dev", "src", "cmp_projekter")

    data class ProjectCandidate(
        val name: String,
        val path: String,
        val marker: String,
    )

    fun scan(): List<ProjectCandidate> {
        val home = Paths.get(System.getProperty("user.home"))
        val candidates = mutableListOf<ProjectCandidate>()
        for (root in roots) {
            val dir = home.resolve(root)
            if (!Files.isDirectory(dir)) continue
            runCatching {
                Files.newDirectoryStream(dir).use { stream ->
                    for (entry in stream) {
                        if (!Files.isDirectory(entry)) continue
                        val marker = markers.firstOrNull { Files.exists(entry.resolve(it)) }
                            ?: continue
                        candidates.add(
                            ProjectCandidate(
                                name = entry.fileName.toString(),
                                path = entry.toString(),
                                marker = marker,
                            ),
                        )
                    }
                }
            }
        }
        return candidates
    }
}
