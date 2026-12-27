/*
 * Copyright 2026 The Fediim Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.fediim.plugin.autoshot

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/**
 * A Gradle task that executes the AutoShot CLI processor to generate screenshot test wrappers
 * and a structured `generation_report.json`.
 */
@CacheableTask
abstract class AutoShotGenerateTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:Optional
    abstract val sources: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:Optional
    abstract val metadataFile: RegularFileProperty

    @get:Input
    abstract val useKspMode: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Input
    abstract val customAnnotations: ListProperty<String>

    @get:Input
    abstract val strict: Property<Boolean>

    @get:Input
    abstract val failOnPrivatePreviews: Property<Boolean>

    @get:OutputFile
    abstract val visibilityReport: RegularFileProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @get:Internal
    abstract val legacySourceSetDir: DirectoryProperty

    @get:Input
    abstract val writeToSourceSet: Property<Boolean>

    @get:Classpath
    abstract val processorClasspath: ConfigurableFileCollection

    @TaskAction
    fun generate() {
        val outDir = outputDir.get().asFile
        outDir.mkdirs()

        val reportOutFile = reportFile.get().asFile
        reportOutFile.parentFile?.mkdirs()

        val visReportFile = visibilityReport.get().asFile
        visReportFile.parentFile?.mkdirs()

        if (!writeToSourceSet.getOrElse(false)) {
            warnAboutLegacyGeneratedFiles()
        }

        val argsList = mutableListOf(
            "generate",
            "--output",
            outDir.absolutePath,
            "--clean",
            "--report",
            reportOutFile.absolutePath,
            "--visibility-report",
            visReportFile.absolutePath,
            "--format",
            "text",
        )

        if (useKspMode.getOrElse(false)) {
            val metadata = metadataFile.orNull?.asFile
            if (metadata == null || !metadata.exists()) {
                throw GradleException(
                    "AutoShot KSP metadata file was not found at '${metadata?.absolutePath ?: "<unset>"}'. " +
                        "Ensure KSP ran for this variant or set 'autoshot { useKsp.set(false) }'.",
                )
            }
            argsList.add("--metadata")
            argsList.add(metadata.absolutePath)
        } else {
            val sourcePaths = sources.files.filter { it.exists() }.map { it.absolutePath }
            if (sourcePaths.isEmpty()) {
                cleanExistingAutoShotFiles(outDir)
                visReportFile.writeText("")
                reportOutFile.writeText(
                    """
                    {
                      "schemaVersion": "1.0",
                      "toolVersion": "gradle",
                      "mode": "standalone",
                      "status": "success",
                      "exitCode": 0,
                      "outputDir": "${outDir.absolutePath.replace("\\", "\\\\")}",
                      "counts": {
                        "scannedFiles": 0,
                        "discoveredPreviews": 0,
                        "generatedWrappers": 0,
                        "generatedFiles": 0,
                        "staleFilesRemoved": 0,
                        "ignoredPreviews": 0,
                        "privateViolations": 0,
                        "errorDiagnostics": 0,
                        "warningDiagnostics": 0
                      },
                      "generatedFiles": [],
                      "staleFilesRemoved": [],
                      "ignoredPreviews": [],
                      "privateViolations": [],
                      "diagnostics": []
                    }
                    """.trimIndent(),
                )
                return
            }
            argsList.add("--sources")
            argsList.add(sourcePaths.joinToString(","))

            val annotations = customAnnotations.getOrElse(emptyList())
            if (annotations.isNotEmpty()) {
                argsList.add("--custom-annotations")
                argsList.add(annotations.joinToString(","))
            }
        }

        if (strict.getOrElse(false)) {
            argsList.add("--strict")
        } else if (failOnPrivatePreviews.getOrElse(false)) {
            argsList.add("--fail-on-private-previews")
        }

        execOperations.javaexec {
            mainClass.set("dev.fediim.autoshot.processor.CliMain")
            classpath = processorClasspath
            args = argsList
        }
    }

    private fun warnAboutLegacyGeneratedFiles() {
        val legacyDir = legacySourceSetDir.orNull?.asFile ?: return
        if (!legacyDir.isDirectory) return
        val legacyFiles = legacyDir.walkTopDown()
            .filter { file ->
                file.isFile &&
                    file.name.endsWith("ScreenshotTest.kt") &&
                    isAutoShotFile(file)
            }
            .toList()
        if (legacyFiles.isNotEmpty()) {
            logger.warn(
                "AutoShot: Found ${legacyFiles.size} AutoShot-generated *ScreenshotTest.kt file(s) in " +
                    "'${legacyDir.absolutePath}' while writeToSourceSet=false. Remove them to avoid duplicate " +
                    "declarations with build/generated/autoshot, or set 'autoshot { writeToSourceSet.set(true) }'.",
            )
        }
    }

    private fun cleanExistingAutoShotFiles(dir: File) {
        if (!dir.isDirectory) return
        dir.walkBottomUp().forEach { file ->
            if (file.isFile && file.name.endsWith("ScreenshotTest.kt") && isAutoShotFile(file)) {
                file.delete()
            }
        }
    }

    private fun isAutoShotFile(file: File): Boolean = try {
        file.useLines { lines ->
            lines.take(30).any { it.trim() == GENERATED_MARKER }
        }
    } catch (_: Exception) {
        false
    }

    private companion object {
        const val GENERATED_MARKER = "// Generated by AutoShot. Do not edit manually."
    }
}
