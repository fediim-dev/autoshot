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
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Aggregates AGP 9.5+ Compose Screenshot Test Suite results into unified JSON, Markdown,
 * and self-contained HTML reports. Wired via `finalizedBy` so reports are produced even on test failures.
 */
abstract class AutoShotReportTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {

    @get:Internal
    abstract val resultsDir: DirectoryProperty

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val generationReportFile: RegularFileProperty

    @get:Internal
    abstract val projectRootDir: DirectoryProperty

    @get:Input
    abstract val moduleName: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:Input
    abstract val embedImages: Property<String>

    @get:Input
    abstract val autoRecordMissingBaselines: Property<Boolean>

    @get:OutputFile
    abstract val jsonReportFile: RegularFileProperty

    @get:OutputFile
    abstract val markdownReportFile: RegularFileProperty

    @get:OutputFile
    abstract val htmlReportFile: RegularFileProperty

    @get:OutputFile
    @get:Optional
    abstract val baselineReportFile: RegularFileProperty

    @get:Classpath
    abstract val processorClasspath: ConfigurableFileCollection

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun generateReport() {
        val jsonOut = jsonReportFile.get().asFile
        val mdOut = markdownReportFile.get().asFile
        val htmlOut = htmlReportFile.get().asFile

        val argsList = mutableListOf(
            "report",
            "--results-dir",
            resultsDir.get().asFile.absolutePath,
            "--project-root",
            projectRootDir.get().asFile.absolutePath,
            "--json-out",
            jsonOut.absolutePath,
            "--md-out",
            mdOut.absolutePath,
            "--html-out",
            htmlOut.absolutePath,
            "--embed-images",
            embedImages.getOrElse("all"),
            "--module",
            moduleName.getOrElse(""),
            "--variant",
            variantName.getOrElse(""),
            "--format",
            "text",
        )

        val genReport = generationReportFile.orNull?.asFile
        if (genReport != null && genReport.isFile) {
            argsList.add("--generation-report")
            argsList.add(genReport.absolutePath)
        }

        execOperations.javaexec {
            mainClass.set("dev.fediim.autoshot.processor.CliMain")
            classpath = processorClasspath
            args = argsList
        }

        logger.lifecycle("AutoShot JSON report:     ${jsonOut.absolutePath}")
        logger.lifecycle("AutoShot Markdown report: ${mdOut.absolutePath}")
        logger.lifecycle("AutoShot HTML report:     ${htmlOut.absolutePath}")

        if (autoRecordMissingBaselines.getOrElse(false) && jsonOut.isFile) {
            val baselineArgs = mutableListOf(
                "baseline",
                "--report",
                jsonOut.absolutePath,
                "--record-missing",
                "--project-root",
                projectRootDir.get().asFile.absolutePath,
                "--format",
                "text",
            )
            baselineReportFile.orNull?.asFile?.let { outFile ->
                baselineArgs.add("--out")
                baselineArgs.add(outFile.absolutePath)
            }
            execOperations.javaexec {
                mainClass.set("dev.fediim.autoshot.processor.CliMain")
                classpath = processorClasspath
                args = baselineArgs
            }
        }
    }
}
