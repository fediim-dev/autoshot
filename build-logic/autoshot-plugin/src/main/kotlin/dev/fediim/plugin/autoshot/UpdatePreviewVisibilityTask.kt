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
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Safely converts reported private `@Preview` functions to `internal` using AutoShot's
 * token-aware `fix-visibility` processor command. Supports dry-run via `-Pautoshot.dryRun=true`.
 */
abstract class UpdatePreviewVisibilityTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {

    @get:Internal
    abstract val reportFile: RegularFileProperty

    @get:Input
    abstract val dryRun: Property<Boolean>

    @get:OutputFile
    abstract val fixReportFile: RegularFileProperty

    @get:Classpath
    abstract val processorClasspath: ConfigurableFileCollection

    @TaskAction
    fun fixVisibility() {
        val file = reportFile.orNull?.asFile
        val outFile = fixReportFile.get().asFile
        outFile.parentFile?.mkdirs()

        if (file == null || !file.exists() || file.readText().isBlank()) {
            outFile.writeText(
                """
                {
                  "schemaVersion": "1.0",
                  "dryRun": ${dryRun.getOrElse(false)},
                  "fixedCount": 0,
                  "alreadyVisibleCount": 0,
                  "notFoundCount": 0,
                  "skippedCount": 0,
                  "modifiedFiles": [],
                  "actions": []
                }
                """.trimIndent(),
            )
            logger.lifecycle("AutoShot: No private previews detected.")
            return
        }

        val argsList = mutableListOf(
            "fix-visibility",
            "--report",
            file.absolutePath,
            "--out",
            outFile.absolutePath,
            "--format",
            "text",
        )
        if (dryRun.getOrElse(false)) {
            argsList.add("--dry-run")
        }

        execOperations.javaexec {
            mainClass.set("dev.fediim.autoshot.processor.CliMain")
            classpath = processorClasspath
            args = argsList
        }
        logger.lifecycle("AutoShot visibility fix report: ${outFile.absolutePath}")
    }
}
