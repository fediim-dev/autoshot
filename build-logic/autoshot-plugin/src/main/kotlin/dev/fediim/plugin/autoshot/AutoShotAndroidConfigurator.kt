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

import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.ScreenshotTestSuite
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.HasTestSuites
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.android.build.api.variant.TestSuiteSourceSet
import com.android.build.api.variant.Variant
import com.android.build.api.variant.VariantBuilder
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.Dependency
import org.gradle.api.artifacts.dsl.DependencyCollector
import org.gradle.api.artifacts.dsl.DependencyHandler
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.findByType
import org.gradle.kotlin.dsl.register
import java.util.Locale

/**
 * Isolates Android Gradle Plugin API references so [AutoShotConventionPlugin] can be decorated and
 * instantiated cleanly even before AGP classes are loaded.
 */
internal object AutoShotAndroidConfigurator {

    fun configureApplication(
        project: Project,
        extension: AutoShotExtension,
        autoshotProcessorConf: Configuration,
        bom: Any,
        annotationLib: Any,
        processorLib: Any,
        screenshotValidationApiLib: Any,
        defaultSuiteName: String,
        defaultEngineVersion: String,
    ) {
        val components = project.extensions.findByType<ApplicationAndroidComponentsExtension>() ?: return
        configureAndroidModuleDependencies(project, bom, annotationLib)
        configureAndroidComponents(
            project = project,
            components = components,
            extension = extension,
            autoshotProcessorConf = autoshotProcessorConf,
            bom = bom,
            processorLib = processorLib,
            screenshotValidationApiLib = screenshotValidationApiLib,
            defaultSuiteName = defaultSuiteName,
            defaultEngineVersion = defaultEngineVersion,
        )
    }

    fun configureLibrary(
        project: Project,
        extension: AutoShotExtension,
        autoshotProcessorConf: Configuration,
        bom: Any,
        annotationLib: Any,
        processorLib: Any,
        screenshotValidationApiLib: Any,
        defaultSuiteName: String,
        defaultEngineVersion: String,
    ) {
        val components = project.extensions.findByType<LibraryAndroidComponentsExtension>() ?: return
        configureAndroidModuleDependencies(project, bom, annotationLib)
        configureAndroidComponents(
            project = project,
            components = components,
            extension = extension,
            autoshotProcessorConf = autoshotProcessorConf,
            bom = bom,
            processorLib = processorLib,
            screenshotValidationApiLib = screenshotValidationApiLib,
            defaultSuiteName = defaultSuiteName,
            defaultEngineVersion = defaultEngineVersion,
        )
    }

    private fun configureAndroidModuleDependencies(
        project: Project,
        bom: Any,
        annotationLib: Any,
    ) {
        project.dependencies {
            add("implementation", platform(bom))
            add("implementation", annotationLib)
            add("implementation", "androidx.compose.ui:ui-tooling-preview")
            add("debugImplementation", "androidx.compose.ui:ui-tooling")
        }
    }

    @Suppress("UnstableApiUsage")
    private fun <DslT : CommonExtension, BuilderT : VariantBuilder, VariantT : Variant> configureAndroidComponents(
        project: Project,
        components: AndroidComponentsExtension<DslT, BuilderT, VariantT>,
        extension: AutoShotExtension,
        autoshotProcessorConf: Configuration,
        bom: Any,
        processorLib: Any,
        screenshotValidationApiLib: Any,
        defaultSuiteName: String,
        defaultEngineVersion: String,
    ) {
        val dependencyHandler = project.dependencies

        components.finalizeDsl { commonExt ->
            val disableKsp = project.providers.gradleProperty("autoshot.disableKsp")
                .map { it.toBoolean() }
                .getOrElse(false)
            val useKsp = extension.useKsp.getOrElse(true) &&
                project.pluginManager.hasPlugin("com.google.devtools.ksp") &&
                !disableKsp

            // Attach autoshot-processor to the `ksp` configuration ONLY when AutoShot KSP mode is active,
            // leaving unrelated KSP processors (Room, Hilt, etc.) completely untouched when `useKsp = false`.
            if (useKsp && project.configurations.findByName("ksp") != null) {
                project.dependencies.add("ksp", processorLib)
            }

            // AGP 9.5+ ComposePreviewRunfiles task realization validates unitTests.isIncludeAndroidResources
            commonExt.testOptions.unitTests.isIncludeAndroidResources = true
            val suiteName = extension.suiteName.getOrElse(defaultSuiteName)
            val resolvedEngineVersion = extension.engineVersion.getOrElse(defaultEngineVersion)
            val threshold = extension.imageDifferenceThreshold.orNull
            val requestedVariants = extension.targetVariants.getOrElse(emptyList())

            val suites = commonExt.testOptions.screenshotTests
            val configureSuite: ScreenshotTestSuite.() -> Unit = {
                if (engineVersion.isNullOrBlank()) {
                    engineVersion = resolvedEngineVersion
                }
                if (imageDifferenceThreshold == null && threshold != null) {
                    imageDifferenceThreshold = threshold
                }
                if (targetVariants.isEmpty()) {
                    if (requestedVariants.isNotEmpty()) {
                        targetVariants.addAll(requestedVariants)
                    } else {
                        val defaultVariants = computeDefaultTargetVariants(commonExt)
                        if (defaultVariants.isNotEmpty()) {
                            targetVariants.addAll(defaultVariants)
                        }
                    }
                }
                dependencies {
                    addDependency(implementation, dependencyHandler.platform(bom), dependencyHandler)
                    implementation.add("androidx.compose.ui:ui-tooling")
                    addDependency(implementation, screenshotValidationApiLib, dependencyHandler)
                }
            }

            if (suites.findByName(suiteName) != null) {
                suites.named(suiteName, configureSuite)
            } else {
                suites.create(suiteName, configureSuite)
            }
        }

        components.onVariants(components.selector().all()) { variant ->
            configureVariant(
                project = project,
                variant = variant,
                extension = extension,
                autoshotProcessorConf = autoshotProcessorConf,
                defaultSuiteName = defaultSuiteName,
            )
        }
    }

    @Suppress("UnstableApiUsage")
    private fun configureVariant(
        project: Project,
        variant: Variant,
        extension: AutoShotExtension,
        autoshotProcessorConf: Configuration,
        defaultSuiteName: String,
    ) {
        val variantName = variant.name
        val capitalizedVariantName = variantName.capitalizeName()
        val suiteName = extension.suiteName.getOrElse(defaultSuiteName)
        val capitalizedSuiteName = suiteName.capitalizeName()

        val disableKsp = project.providers.gradleProperty("autoshot.disableKsp")
            .map { it.toBoolean() }
            .getOrElse(false)
        val useKsp = extension.useKsp.getOrElse(true) &&
            project.pluginManager.hasPlugin("com.google.devtools.ksp") &&
            !disableKsp

        val writeToSourceSet = extension.writeToSourceSet.getOrElse(false)

        val generateTask = project.tasks.register<AutoShotGenerateTask>("generate${capitalizedVariantName}ScreenshotWrappers") {
            group = "autoshot"
            description = "Generates screenshot test wrappers and generation_report.json for $variantName."

            useKspMode.set(useKsp)
            outputDir.set(project.layout.buildDirectory.dir("generated/autoshot/$variantName/kotlin"))
            customAnnotations.set(extension.customAnnotations)
            strict.set(extension.strict)
            failOnPrivatePreviews.set(extension.failOnPrivatePreviews)
            visibilityReport.set(project.layout.buildDirectory.file("generated/autoshot/visibility_report.txt"))
            reportFile.set(extension.reportOutputDir.map { it.file("$variantName/generation_report.json") })
            legacySourceSetDir.set(project.layout.projectDirectory.dir("src/$suiteName/kotlin"))
            this.writeToSourceSet.set(writeToSourceSet)
            processorClasspath.from(autoshotProcessorConf)

            if (useKsp) {
                metadataFile.set(project.layout.buildDirectory.file("generated/ksp/$variantName/resources/autoshot_metadata.txt"))
                dependsOn("ksp${capitalizedVariantName}Kotlin")
            } else {
                val kotlinSources = variant.sources.kotlin?.all
                val javaSources = variant.sources.java?.all
                if (kotlinSources != null) {
                    sources.from(kotlinSources)
                }
                if (javaSources != null) {
                    sources.from(javaSources)
                }
                if (kotlinSources == null && javaSources == null) {
                    sources.from(
                        project.files(
                            "src/$variantName/java",
                            "src/$variantName/kotlin",
                            "src/main/java",
                            "src/main/kotlin",
                        ),
                    )
                }
            }
        }

        val syncTask = project.tasks.register<AutoShotSyncWrappersTask>("copy${capitalizedVariantName}ScreenshotTests") {
            group = "autoshot"
            description = "Syncs AutoShot-generated wrappers into src/$suiteName/kotlin and removes stale generated files."
            generatedDir.set(generateTask.flatMap { it.outputDir })
            targetSourceDir.set(project.layout.projectDirectory.dir("src/$suiteName/kotlin"))
            syncManifestFile.set(project.layout.buildDirectory.file("generated/autoshot/$variantName/sync_manifest.txt"))
        }

        val screenshotSuite = (variant as? HasTestSuites)?.suites?.get(suiteName)
        val hostJarSources = screenshotSuite?.sources
            ?.filterIsInstance<TestSuiteSourceSet.HostJar>()
            .orEmpty()

        if (!writeToSourceSet && hostJarSources.isNotEmpty()) {
            hostJarSources.forEach { hostJar ->
                hostJar.kotlin?.addGeneratedSourceDirectory(generateTask, AutoShotGenerateTask::outputDir)
            }
        } else if (writeToSourceSet) {
            val kotlinCompileTask = "compile${capitalizedVariantName}${capitalizedSuiteName}Kotlin"
            val javaCompileTask = "compile${capitalizedVariantName}${capitalizedSuiteName}JavaWithJavac"
            val kspSuiteTask = "ksp${capitalizedVariantName}${capitalizedSuiteName}Kotlin"

            project.tasks.configureEach {
                if (name == kotlinCompileTask || name == javaCompileTask || name == kspSuiteTask) {
                    dependsOn(syncTask)
                }
            }
        }

        screenshotSuite?.withTestTaskProviders { context ->
            val testTaskProvider = this
            if (!context.isUpdateTask) {
                val targetName = context.targetName
                val targetCap = targetName.capitalizeName()
                val reportTaskName = "report${capitalizedVariantName}${capitalizedSuiteName}${targetCap}TestSuite"
                val resultsSubDir = "intermediates/$variantName/${testTaskProvider.name}/results"
                val reportBaseDir = extension.reportOutputDir.map { it.dir("$variantName/$targetName") }

                val reportTask = project.tasks.register<AutoShotReportTask>(reportTaskName) {
                    group = "autoshot"
                    description = "Aggregates AGP screenshot test results into JSON, Markdown, and HTML reports for $variantName ($targetName)."
                    resultsDir.set(project.layout.buildDirectory.dir(resultsSubDir))
                    generationReportFile.set(generateTask.flatMap { it.reportFile })
                    projectRootDir.set(project.rootProject.layout.projectDirectory)
                    moduleName.set(project.path)
                    this.variantName.set(variantName)
                    embedImages.set(extension.embedHtmlImages)
                    autoRecordMissingBaselines.set(extension.autoRecordMissingBaselines)
                    jsonReportFile.set(reportBaseDir.map { it.file("report.json") })
                    markdownReportFile.set(reportBaseDir.map { it.file("report.md") })
                    htmlReportFile.set(reportBaseDir.map { it.file("report.html") })
                    baselineReportFile.set(reportBaseDir.map { it.file("baseline_report.json") })
                    processorClasspath.from(autoshotProcessorConf)
                }

                testTaskProvider.configure {
                    finalizedBy(reportTask)
                }

                val recordMissingTaskName = "recordMissing${capitalizedVariantName}${capitalizedSuiteName}${targetCap}Baselines"
                project.tasks.register<AutoShotRecordMissingBaselinesTask>(recordMissingTaskName) {
                    group = "autoshot"
                    description = "Safely records ONLY missing baselines from the latest AutoShot report for $variantName ($targetName)."
                    reportFile.set(reportTask.flatMap { it.jsonReportFile })
                    projectRootDir.set(project.rootProject.layout.projectDirectory)
                    dryRun.set(project.providers.gradleProperty("autoshot.dryRun").map { it.toBoolean() }.orElse(false))
                    baselineReportFile.set(reportBaseDir.map { it.file("baseline_report.json") })
                    processorClasspath.from(autoshotProcessorConf)
                }
            }
        }
    }

    private fun computeDefaultTargetVariants(commonExt: CommonExtension): List<String> {
        val defaultBuildType = if ("debug" in commonExt.buildTypes.names) {
            "debug"
        } else {
            commonExt.buildTypes.names.firstOrNull()
        } ?: return emptyList()

        val flavors = commonExt.productFlavors.toList()
        if (flavors.isEmpty()) {
            return listOf(defaultBuildType)
        }

        val dimensionOrder = commonExt.flavorDimensions.ifEmpty {
            flavors.mapNotNull { it.dimension }.distinct()
        }
        val flavorsByDimension = if (dimensionOrder.isEmpty()) {
            listOf(flavors.map { it.name })
        } else {
            dimensionOrder.map { dim ->
                flavors.filter { it.dimension == dim }.map { it.name }
            }.filter { it.isNotEmpty() }
        }

        if (flavorsByDimension.isEmpty()) {
            return listOf(defaultBuildType)
        }

        var combinations = listOf("")
        for (dimFlavors in flavorsByDimension) {
            combinations = combinations.flatMap { prefix ->
                dimFlavors.map { flavor ->
                    if (prefix.isEmpty()) flavor else "$prefix${flavor.capitalizeName()}"
                }
            }
        }
        return combinations.map { flavorPrefix -> "$flavorPrefix${defaultBuildType.capitalizeName()}" }
    }

    private fun addDependency(
        collector: DependencyCollector,
        dependency: Any,
        dependencyHandler: DependencyHandler,
    ) {
        when (dependency) {
            is Dependency -> collector.add(dependency)
            is CharSequence -> collector.add(dependency)
            else -> collector.add(dependencyHandler.create(dependency))
        }
    }

    private fun String.capitalizeName(): String = replaceFirstChar {
        if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
    }
}
