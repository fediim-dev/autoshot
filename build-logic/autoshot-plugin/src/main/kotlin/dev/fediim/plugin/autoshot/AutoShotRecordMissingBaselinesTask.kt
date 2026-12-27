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
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Safely promotes ONLY `MISSING_BASELINE` rendered screenshots from the latest AutoShot
 * `report.json` into reference baseline paths without overwriting any existing baselines.
 * Supports dry-run via `-Pautoshot.dryRun=true`.
 */
abstract class AutoShotRecordMissingBaselinesTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {

    @get:Internal
    abstract val reportFile: RegularFileProperty

    @get:Internal
    abstract val projectRootDir: DirectoryProperty

    @get:Input
    abstract val dryRun: Property<Boolean>

    @get:OutputFile
    abstract val baselineReportFile: RegularFileProperty

    @get:Classpath
    abstract val processorClasspath: ConfigurableFileCollection

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun recordMissing() {
        val report = reportFile.orNull?.asFile
        if (report == null || !report.isFile) {
            throw GradleException(
                "AutoShot report.json not found at '${report?.absolutePath ?: "<unset>"}'. " +
                    "Run the screenshot test suite task first to generate the report.",
            )
        }

        val outFile = baselineReportFile.get().asFile
        val argsList = mutableListOf(
            "baseline",
            "--report",
            report.absolutePath,
            "--record-missing",
            "--project-root",
            projectRootDir.get().asFile.absolutePath,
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
        logger.lifecycle("AutoShot baseline report: ${outFile.absolutePath}")
    }
}
