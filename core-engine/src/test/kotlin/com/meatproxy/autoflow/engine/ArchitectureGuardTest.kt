package com.meatproxy.autoflow.engine

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Automated architectural guardrail tests ensuring:
 * 1. `:core-engine/src/main` stays 100% pure Kotlin/JVM (zero `import android.*`).
 * 2. `:triggers/src/main` and `:constraints/src/main` contain ZERO polling loops.
 */
class ArchitectureGuardTest {

    private val repoRoot: File = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").exists() }
        ?: error("Could not locate repository root containing settings.gradle.kts")

    @Test
    fun `core-engine main sources contain zero android imports`() {
        val coreEngineSrc = File(repoRoot, "core-engine/src/main")
        val violations = mutableListOf<String>()
        coreEngineSrc.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            file.readLines().forEachIndexed { idx, line ->
                if (line.trimStart().startsWith("import android.")) {
                    violations.add("${file.relativeTo(repoRoot)}:${idx + 1}: $line")
                }
            }
        }
        assertTrue(violations.isEmpty(), "Forbidden android.* imports in :core-engine:\n${violations.joinToString("\n")}")
    }

    @Test
    fun `triggers and constraints contain zero polling anti-patterns`() {
        val bannedPatterns = listOf(
            Regex("""while\s*\(\s*true\s*\)"""),
            Regex("""Thread\.sleep\s*\("""),
            Regex("""java\.util\.Timer"""),
            Regex("""ScheduledExecutorService""")
        )
        val targets = listOf(
            File(repoRoot, "triggers/src/main"),
            File(repoRoot, "constraints/src/main")
        )
        val violations = mutableListOf<String>()
        for (dir in targets) {
            if (!dir.exists()) continue
            dir.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trimStart()
                    if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                    for (pattern in bannedPatterns) {
                        if (pattern.containsMatchIn(line)) {
                            violations.add("${file.relativeTo(repoRoot)}:${idx + 1}: matched ${pattern.pattern} -> $line")
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "Forbidden polling patterns detected:\n${violations.joinToString("\n")}")
    }
}
