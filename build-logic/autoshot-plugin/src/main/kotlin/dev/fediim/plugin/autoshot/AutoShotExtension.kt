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

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property

/**
 * Configuration options for the AutoShot Gradle plugin.
 */
interface AutoShotExtension {
    /**
     * Whether to use Kotlin Symbol Processing (KSP) for generating screenshot test wrappers.
     * If set to false, AutoShot runs in Standalone mode via a JVM task on raw source files
     * without interfering with other KSP processors in the module.
     * Default is true when KSP is available on the build classpath.
     */
    val useKsp: Property<Boolean>

    /**
     * A list of fully qualified names of custom preview annotations to recognize in Standalone mode.
     */
    val customAnnotations: ListProperty<String>

    /**
     * Name of the AGP screenshot test suite to register or configure under
     * `android.testOptions.screenshotTests`. Defaults to `"screenshotTest"`.
     */
    val suiteName: Property<String>

    /**
     * Version of the AGP screenshot test engine (`com.android.tools.screenshot:screenshot-validation-junit-engine`).
     * Defaults to the `screenshot` version from the `libs` version catalog when present, otherwise `"0.0.1-alpha18"`.
     */
    val engineVersion: Property<String>

    /**
     * Build variant names targeted by the screenshot test suite. When left empty, defaults to
     * debug-type variants (including flavor combinations when product flavors are configured).
     */
    val targetVariants: ListProperty<String>

    /**
     * Maximum allowed pixel difference threshold (`0.0f` to `1.0f`) before a screenshot comparison fails.
     * Optional; left unset when not configured.
     */
    val imageDifferenceThreshold: Property<Float>

    /**
     * Enables strict generation checks (fails on parse/generation errors and private preview violations).
     * Defaults to `false`.
     */
    val strict: Property<Boolean>

    /**
     * Fails wrapper generation (exit code 4) when any private `@Preview` function is discovered.
     * Defaults to `false`.
     */
    val failOnPrivatePreviews: Property<Boolean>

    /**
     * Whether to sync generated wrappers into `src/<suiteName>/kotlin` instead of wiring them
     * solely through AGP's generated source directory (`build/generated/autoshot/<variant>/kotlin`).
     * Defaults to `false`.
     */
    val writeToSourceSet: Property<Boolean>

    /**
     * When `true`, the finalized report task automatically copies rendered previews into reference
     * baseline locations ONLY for `MISSING_BASELINE` entries (never overwriting `VISUAL_DIFF` baselines).
     * Defaults to `false`.
     */
    val autoRecordMissingBaselines: Property<Boolean>

    /**
     * Controls base64 PNG embedding in the standalone HTML report: `"all"`, `"failures"`, or `"none"`.
     * Defaults to `"all"`.
     */
    val embedHtmlImages: Property<String>

    /**
     * Base output directory for AutoShot JSON, Markdown, and HTML reports.
     * Defaults to `<buildDir>/reports/autoshot`.
     */
    val reportOutputDir: DirectoryProperty
}
