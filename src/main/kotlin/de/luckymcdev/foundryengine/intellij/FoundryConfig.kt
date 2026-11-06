package de.luckymcdev.foundryengine.intellij

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/**
 * Per-project settings, shared with the Gradle plugin through
 * `<project>/.foundryengine/instance.properties`.
 *
 * @property modsPath absolute path of the mods folder whose jars go on the classpath
 * @property foundryDir the main FoundryEngine folder; sub-folders like `bundles` and `.cache/libraries`
 *                      are derived from here. Blank means the Gradle default (run/FoundryEngine).
 * @property modJars selected jar file names inside [modsPath]
 * @property libraryJars selected library jar paths relative to the library cache folder
 * @property prismExe optional path to the Prism Launcher executable (blank = auto-detect)
 */
class FoundryConfig(
    var modsPath: String = "",
    var foundryDir: String = "",
    var modJars: List<String> = emptyList(),
    var libraryJars: List<String> = emptyList(),
    var prismExe: String = "",
) {

    @Throws(IOException::class)
    fun save(projectDir: Path) {
        val file = file(projectDir)
        Files.createDirectories(file.parent)

        val props = Properties()
        props.setProperty("modsPath", modsPath.replace('\\', '/'))
        if (foundryDir.isNotBlank()) {
            props.setProperty("foundryDir", foundryDir.replace('\\', '/'))
        }
        props.setProperty("modJars", modJars.joinToString(","))
        props.setProperty("libraryJars", libraryJars.joinToString(","))
        if (prismExe.isNotBlank()) {
            props.setProperty("prismExe", prismExe.replace('\\', '/'))
        }

        Files.newOutputStream(file).use {
            props.store(it, "Managed by the FoundryEngine IntelliJ plugin. Do not commit.")
        }
    }

    companion object {
        private const val FILE = ".foundryengine/instance.properties"

        fun file(projectDir: Path): Path = projectDir.resolve(FILE)

        fun load(projectDir: Path): FoundryConfig {
            val file = file(projectDir)
            if (!Files.isRegularFile(file)) return FoundryConfig()

            val props = Properties()
            try {
                Files.newInputStream(file).use { props.load(it) }
            } catch (e: IOException) {
                return FoundryConfig()
            }

            var foundryDir = props.getProperty("foundryDir", "")
            if (foundryDir.isBlank()) {
                val oldBundles = props.getProperty("bundlesDir", "").trim()
                if (oldBundles.isNotEmpty()) {
                    val name = try { Path.of(oldBundles).fileName?.toString() } catch (e: Exception) { null }
                    foundryDir = if (name == "bundles") {
                        Path.of(oldBundles).parent?.toString() ?: ""
                    } else {
                        oldBundles
                    }
                }
            }

            return FoundryConfig(
                modsPath = props.getProperty("modsPath", ""),
                foundryDir = foundryDir,
                modJars = props.getProperty("modJars", "")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() },
                libraryJars = props.getProperty("libraryJars", "")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() },
                prismExe = props.getProperty("prismExe", ""),
            )
        }

        @Throws(IOException::class)
        fun delete(projectDir: Path) {
            Files.deleteIfExists(file(projectDir))
        }
    }
}