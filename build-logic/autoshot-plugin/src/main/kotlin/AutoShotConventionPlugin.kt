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

import dev.fediim.plugin.autoshot.AutoShotAndroidConfigurator
import dev.fediim.plugin.autoshot.AutoShotExtension
import dev.fediim.plugin.autoshot.UpdatePreviewVisibilityTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.findByType
import org.gradle.kotlin.dsl.register

/**
 * A Gradle plugin that configures an Android application or library module for Compose screenshot testing
 * using AGP's native screenshot test suites (`android.testOptions.screenshotTests`), AutoShot's
 * KSP/standalone wrapper generator, and unified JSON/Markdown/HTML reporting.
 */
class AutoShotConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            val isKspAvailable = try {
                Class.forName("com.google.devtools.ksp.gradle.KspGradleSubplugin")
                true
            } catch (_: ClassNotFoundException) {
                false
            }

            val disableKspApp = providers.gradleProperty("autoshot.disableKsp")
                .map { it.toBoolean() }
                .getOrElse(false)

            val libs = extensions.findByType<VersionCatalogsExtension>()?.find("libs")?.orElse(null)
            val bom = libs?.findLibrary("androidx-compose-bom")?.map { it.get() }?.orElse(null)
                ?: DEFAULT_COMPOSE_BOM
            val annotationLib = libs?.findLibrary("autoshot-annotation")?.map { it.get() }?.orElse(null)
                ?: DEFAULT_ANNOTATION
            val processorLib = libs?.findLibrary("autoshot-processor")?.map { it.get() }?.orElse(null)
                ?: DEFAULT_PROCESSOR
            val screenshotValidationApiLib = libs?.findLibrary("screenshot-validation-api")?.map { it.get() }?.orElse(null)
                ?: DEFAULT_VALIDATION_API
            val defaultEngineVersion = libs?.findVersion("screenshot")?.map { it.requiredVersion }?.orElse(null)
                ?: DEFAULT_ENGINE_VERSION

            val extension = extensions.create("autoshot", AutoShotExtension::class.java)
            extension.useKsp.convention(isKspAvailable && !disableKspApp)
            extension.suiteName.convention(DEFAULT_SUITE_NAME)
            extension.engineVersion.convention(defaultEngineVersion)
            extension.targetVariants.convention(emptyList())
            extension.strict.convention(false)
            extension.failOnPrivatePreviews.convention(false)
            extension.writeToSourceSet.convention(false)
            extension.autoRecordMissingBaselines.convention(false)
            extension.embedHtmlImages.convention("all")
            extension.reportOutputDir.convention(layout.buildDirectory.dir("reports/autoshot"))

            val autoshotProcessorConf = configurations.create("autoshotProcessor") {
                isCanBeConsumed = false
                isCanBeResolved = true
            }

            dependencies {
                add(autoshotProcessorConf.name, processorLib)
            }

            if (isKspAvailable && !disableKspApp) {
                pluginManager.apply("com.google.devtools.ksp")
            }

            pluginManager.withPlugin("com.android.application") {
                AutoShotAndroidConfigurator.configureApplication(
                    project = target,
                    extension = extension,
                    autoshotProcessorConf = autoshotProcessorConf,
                    bom = bom,
                    annotationLib = annotationLib,
                    processorLib = processorLib,
                    screenshotValidationApiLib = screenshotValidationApiLib,
                    defaultSuiteName = DEFAULT_SUITE_NAME,
                    defaultEngineVersion = DEFAULT_ENGINE_VERSION,
                )
            }

            pluginManager.withPlugin("com.android.library") {
                AutoShotAndroidConfigurator.configureLibrary(
                    project = target,
                    extension = extension,
                    autoshotProcessorConf = autoshotProcessorConf,
                    bom = bom,
                    annotationLib = annotationLib,
                    processorLib = processorLib,
                    screenshotValidationApiLib = screenshotValidationApiLib,
                    defaultSuiteName = DEFAULT_SUITE_NAME,
                    defaultEngineVersion = DEFAULT_ENGINE_VERSION,
                )
            }

            tasks.register<UpdatePreviewVisibilityTask>("updatePreviewVisibility") {
                group = "autoshot"
                description = "Reads visibility report and safely changes private @Preview functions to internal."
                reportFile.set(layout.buildDirectory.file("generated/autoshot/visibility_report.txt"))
                dryRun.set(providers.gradleProperty("autoshot.dryRun").map { it.toBoolean() }.orElse(false))
                fixReportFile.set(extension.reportOutputDir.map { it.file("visibility_fix_report.json") })
                processorClasspath.from(autoshotProcessorConf)
            }
        }
    }

    private companion object {
        const val DEFAULT_SUITE_NAME = "screenshotTest"
        const val DEFAULT_ENGINE_VERSION = "0.0.1-alpha18"
        const val DEFAULT_COMPOSE_BOM = "androidx.compose:compose-bom:2026.06.01"
        const val DEFAULT_PROCESSOR = "dev.fediim:autoshot-processor:1.0.0-alpha02"
        const val DEFAULT_ANNOTATION = "dev.fediim:autoshot-annotation:1.0.0-alpha02"
        const val DEFAULT_VALIDATION_API = "com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha18"
    }
}
