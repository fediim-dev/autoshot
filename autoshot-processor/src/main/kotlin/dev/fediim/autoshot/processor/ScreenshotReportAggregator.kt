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

package dev.fediim.autoshot.processor

import org.w3c.dom.Element
import java.io.File
import java.time.Instant
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

enum class ScreenshotTestStatus {
    PASS,
    VISUAL_DIFF,
    MISSING_BASELINE,
    RENDER_ERROR,
    INVALID_IMAGE,
    OTHER_FAILURE,
    SKIPPED,
}

enum class EmbedImagesMode {
    ALL,
    FAILURES,
    NONE,
}

data class ScreenshotTestCaseReport(
    val id: String,
    val suiteName: String,
    val className: String,
    val testName: String,
    val methodName: String?,
    val previewName: String?,
    val status: ScreenshotTestStatus,
    val durationSeconds: Double,
    val diffPercent: Double?,
    val refImagePath: String?,
    val newImagePath: String?,
    val diffImagePath: String?,
    val failureType: String?,
    val errorMessage: String?,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "id" to id,
        "suiteName" to suiteName,
        "className" to className,
        "testName" to testName,
        "methodName" to methodName,
        "previewName" to previewName,
        "status" to status.name,
        "durationSeconds" to durationSeconds,
        "diffPercent" to diffPercent,
        "refImagePath" to refImagePath,
        "newImagePath" to newImagePath,
        "diffImagePath" to diffImagePath,
        "failureType" to failureType,
        "errorMessage" to errorMessage,
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): ScreenshotTestCaseReport = ScreenshotTestCaseReport(
            id = map["id"]?.toString().orEmpty(),
            suiteName = map["suiteName"]?.toString().orEmpty(),
            className = map["className"]?.toString().orEmpty(),
            testName = map["testName"]?.toString().orEmpty(),
            methodName = map["methodName"]?.toString(),
            previewName = map["previewName"]?.toString(),
            status = runCatching {
                ScreenshotTestStatus.valueOf(map["status"]?.toString() ?: "OTHER_FAILURE")
            }.getOrDefault(ScreenshotTestStatus.OTHER_FAILURE),
            durationSeconds = (map["durationSeconds"] as? Number)?.toDouble() ?: 0.0,
            diffPercent = (map["diffPercent"] as? Number)?.toDouble(),
            refImagePath = map["refImagePath"]?.toString(),
            newImagePath = map["newImagePath"]?.toString(),
            diffImagePath = map["diffImagePath"]?.toString(),
            failureType = map["failureType"]?.toString(),
            errorMessage = map["errorMessage"]?.toString(),
        )
    }
}

data class ScreenshotReportSummary(
    val totalTests: Int,
    val passed: Int,
    val visualDiffs: Int,
    val missingBaselines: Int,
    val renderErrors: Int,
    val invalidImages: Int,
    val otherFailures: Int,
    val skipped: Int,
    val totalDurationSeconds: Double,
) {
    val failedTotal: Int
        get() = visualDiffs + missingBaselines + renderErrors + invalidImages + otherFailures

    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "totalTests" to totalTests,
        "passed" to passed,
        "failedTotal" to failedTotal,
        "visualDiffs" to visualDiffs,
        "missingBaselines" to missingBaselines,
        "renderErrors" to renderErrors,
        "invalidImages" to invalidImages,
        "otherFailures" to otherFailures,
        "skipped" to skipped,
        "totalDurationSeconds" to totalDurationSeconds,
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): ScreenshotReportSummary = ScreenshotReportSummary(
            totalTests = (map["totalTests"] as? Number)?.toInt() ?: 0,
            passed = (map["passed"] as? Number)?.toInt() ?: 0,
            visualDiffs = (map["visualDiffs"] as? Number)?.toInt() ?: 0,
            missingBaselines = (map["missingBaselines"] as? Number)?.toInt() ?: 0,
            renderErrors = (map["renderErrors"] as? Number)?.toInt() ?: 0,
            invalidImages = (map["invalidImages"] as? Number)?.toInt() ?: 0,
            otherFailures = (map["otherFailures"] as? Number)?.toInt() ?: 0,
            skipped = (map["skipped"] as? Number)?.toInt() ?: 0,
            totalDurationSeconds = (map["totalDurationSeconds"] as? Number)?.toDouble() ?: 0.0,
        )
    }
}

data class ScreenshotRunReport(
    val schemaVersion: String = SCHEMA_VERSION,
    val toolVersion: String = VersionInfo.version,
    val generatedAt: String = Instant.now().toString(),
    val module: String,
    val variant: String,
    val overallStatus: String,
    val recommendedAction: String,
    val summary: ScreenshotReportSummary,
    val tests: List<ScreenshotTestCaseReport>,
    val generation: GenerationReport? = null,
) {
    fun toJson(pretty: Boolean = true): String = JsonCodec.stringify(
        linkedMapOf(
            "schemaVersion" to schemaVersion,
            "toolVersion" to toolVersion,
            "generatedAt" to generatedAt,
            "module" to module,
            "variant" to variant,
            "overallStatus" to overallStatus,
            "recommendedAction" to recommendedAction,
            "summary" to summary.toJsonMap(),
            "tests" to tests.map { it.toJsonMap() },
            "generation" to generation?.toJsonMap(),
        ),
        pretty,
    )

    companion object {
        const val SCHEMA_VERSION: String = "1.0"

        @Suppress("UNCHECKED_CAST")
        fun fromJsonFile(file: File): ScreenshotRunReport {
            val root = JsonCodec.parseObject(file.readText())
            val summaryMap = root["summary"] as? Map<String, Any?> ?: emptyMap()
            val testsList = (root["tests"] as? List<*>)
                ?.mapNotNull { it as? Map<String, Any?> }
                ?.map { ScreenshotTestCaseReport.fromJsonMap(it) }
                ?: emptyList()
            return ScreenshotRunReport(
                schemaVersion = root["schemaVersion"]?.toString() ?: SCHEMA_VERSION,
                toolVersion = root["toolVersion"]?.toString() ?: VersionInfo.FALLBACK_VERSION,
                generatedAt = root["generatedAt"]?.toString().orEmpty(),
                module = root["module"]?.toString().orEmpty(),
                variant = root["variant"]?.toString().orEmpty(),
                overallStatus = root["overallStatus"]?.toString().orEmpty(),
                recommendedAction = root["recommendedAction"]?.toString().orEmpty(),
                summary = ScreenshotReportSummary.fromJsonMap(summaryMap),
                tests = testsList,
                generation = null,
            )
        }
    }
}

/**
 * Aggregates AGP 9.5+ Compose Screenshot Test Suite JUnit XML outputs and optional AutoShot
 * generation reports into unified JSON, Markdown, and standalone HTML reports.
 */
object ScreenshotReportAggregator {

    fun aggregate(
        resultsDir: File,
        projectRoot: File? = null,
        generationReportFile: File? = null,
        moduleName: String = "",
        variantName: String = "",
    ): ScreenshotRunReport {
        val generationReport = if (generationReportFile != null && generationReportFile.isFile) {
            GenerationReport.fromJsonFile(generationReportFile)
        } else {
            null
        }

        val xmlFiles = if (resultsDir.isDirectory) {
            resultsDir.walkTopDown()
                .filter { it.isFile && it.name.startsWith("TEST-") && it.name.endsWith(".xml") }
                .sortedBy { it.absolutePath }
                .toList()
        } else {
            emptyList()
        }

        val tests = mutableListOf<ScreenshotTestCaseReport>()
        for (xmlFile in xmlFiles) {
            tests.addAll(parseJUnitXml(xmlFile, projectRoot))
        }

        val sortedTests = tests.sortedWith(
            compareBy<ScreenshotTestCaseReport>(
                { statusSortPriority(it.status) },
                { it.className },
                { it.testName },
            ),
        )

        val summary = ScreenshotReportSummary(
            totalTests = sortedTests.size,
            passed = sortedTests.count { it.status == ScreenshotTestStatus.PASS },
            visualDiffs = sortedTests.count { it.status == ScreenshotTestStatus.VISUAL_DIFF },
            missingBaselines = sortedTests.count { it.status == ScreenshotTestStatus.MISSING_BASELINE },
            renderErrors = sortedTests.count { it.status == ScreenshotTestStatus.RENDER_ERROR },
            invalidImages = sortedTests.count { it.status == ScreenshotTestStatus.INVALID_IMAGE },
            otherFailures = sortedTests.count { it.status == ScreenshotTestStatus.OTHER_FAILURE },
            skipped = sortedTests.count { it.status == ScreenshotTestStatus.SKIPPED },
            totalDurationSeconds = kotlin.math.round(sortedTests.sumOf { it.durationSeconds } * 10000.0) / 10000.0,
        )

        val hasGenErrors = (generationReport?.counts?.errorDiagnostics ?: 0) > 0
        val hasHardErrors = summary.renderErrors > 0 || summary.invalidImages > 0 || summary.otherFailures > 0 || hasGenErrors

        val (overallStatus, recommendedAction) = when {
            hasHardErrors -> "ERROR" to "FIX_RENDER_ERRORS"
            summary.visualDiffs > 0 -> "VISUAL_REGRESSION" to "REPORT_TO_USER"
            summary.missingBaselines > 0 -> "MISSING_BASELINES_ONLY" to "RECORD_MISSING_BASELINES"
            else -> "PASS" to "NONE"
        }

        return ScreenshotRunReport(
            module = moduleName,
            variant = variantName,
            overallStatus = overallStatus,
            recommendedAction = recommendedAction,
            summary = summary,
            tests = sortedTests,
            generation = generationReport,
        )
    }

    fun renderMarkdown(report: ScreenshotRunReport, outputFile: File? = null, projectRoot: File? = null): String {
        val mdDir = outputFile?.absoluteFile?.parentFile
        return buildString {
            val scopeLabel = listOf(report.module, report.variant).filter { it.isNotBlank() }.joinToString(" / ")
            appendLine("# AutoShot Screenshot Report${if (scopeLabel.isNotEmpty()) " — $scopeLabel" else ""}")
            appendLine()
            appendLine("- **Overall Status**: `${report.overallStatus}`")
            appendLine("- **Recommended Action**: `${report.recommendedAction}`")
            appendLine("- **Generated At**: `${report.generatedAt}`")
            appendLine("- **AutoShot Version**: `${report.toolVersion}`")
            appendLine()

            appendLine("## Summary")
            appendLine()
            appendLine("| Metric | Count |")
            appendLine("| --- | ---: |")
            appendLine("| Total Screenshot Tests | ${report.summary.totalTests} |")
            appendLine("| Passed | ${report.summary.passed} |")
            appendLine("| Visual Regressions | ${report.summary.visualDiffs} |")
            appendLine("| Missing Baselines | ${report.summary.missingBaselines} |")
            appendLine("| Render Errors | ${report.summary.renderErrors} |")
            appendLine("| Invalid Images | ${report.summary.invalidImages} |")
            appendLine("| Other Failures | ${report.summary.otherFailures} |")
            appendLine("| Skipped | ${report.summary.skipped} |")
            report.generation?.let { gen ->
                appendLine("| Discovered Previews | ${gen.counts.discoveredPreviews} |")
                appendLine("| Generated Wrappers | ${gen.counts.generatedWrappers} |")
                appendLine("| Ignored (`@IgnorePreview`) | ${gen.counts.ignoredPreviews} |")
                appendLine("| Skipped Private Previews | ${gen.counts.privateViolations} |")
                appendLine("| Stale Wrappers Cleaned | ${gen.counts.staleFilesRemoved} |")
            }
            appendLine()

            val visualDiffs = report.tests.filter { it.status == ScreenshotTestStatus.VISUAL_DIFF }
            if (visualDiffs.isNotEmpty()) {
                appendLine("## Visual Regressions (${visualDiffs.size})")
                appendLine()
                appendLine("| Test | Diff % | Reference | Actual | Diff |")
                appendLine("| --- | ---: | --- | --- | --- |")
                visualDiffs.forEach { tc ->
                    val diffStr = when {
                        tc.diffPercent != null -> "%.4f%%".format(tc.diffPercent * 100.0)
                        tc.errorMessage?.contains("Size Mismatch", ignoreCase = true) == true -> "Size mismatch"
                        else -> "n/a"
                    }
                    val refLink = formatMarkdownImageLink("ref", tc.refImagePath, mdDir, projectRoot)
                    val newLink = formatMarkdownImageLink("actual", tc.newImagePath, mdDir, projectRoot)
                    val diffLink = formatMarkdownImageLink("diff", tc.diffImagePath, mdDir, projectRoot)
                    appendLine("| `${tc.className}.${tc.testName}` | $diffStr | $refLink | $newLink | $diffLink |")
                }
                appendLine()
            }

            val missingBaselines = report.tests.filter { it.status == ScreenshotTestStatus.MISSING_BASELINE }
            if (missingBaselines.isNotEmpty()) {
                appendLine("## Missing Baselines (${missingBaselines.size})")
                appendLine()
                appendLine("| Test | Expected Reference Path | Rendered Preview |")
                appendLine("| --- | --- | --- |")
                missingBaselines.forEach { tc ->
                    val newLink = formatMarkdownImageLink("rendered", tc.newImagePath, mdDir, projectRoot)
                    appendLine("| `${tc.className}.${tc.testName}` | `${tc.refImagePath.orEmpty()}` | $newLink |")
                }
                appendLine()
            }

            val hardErrors = report.tests.filter {
                it.status == ScreenshotTestStatus.RENDER_ERROR ||
                    it.status == ScreenshotTestStatus.INVALID_IMAGE ||
                    it.status == ScreenshotTestStatus.OTHER_FAILURE
            }
            if (hardErrors.isNotEmpty()) {
                appendLine("## Render & Execution Errors (${hardErrors.size})")
                appendLine()
                hardErrors.forEach { tc ->
                    appendLine("### `${tc.className}.${tc.testName}` (`${tc.status.name}`)")
                    if (!tc.failureType.isNullOrBlank()) {
                        appendLine("- **Exception**: `${tc.failureType}`")
                    }
                    if (!tc.errorMessage.isNullOrBlank()) {
                        val lines = tc.errorMessage.lines()
                        val summary = extractErrorSummary(tc.errorMessage)
                        if (isLongErrorMessage(tc.errorMessage, lines)) {
                            appendLine("- **Summary**: `$summary`")
                            appendLine()
                            val lineLabel = if (lines.size == 1) "1 line" else "${lines.size} lines"
                            appendLine("<details>")
                            appendLine("<summary>Show full error details ($lineLabel)</summary>")
                            appendLine()
                            appendLine("```text")
                            val capped = lines.take(MAX_MARKDOWN_ERROR_LINES)
                            appendLine(capped.joinToString("\n"))
                            if (lines.size > MAX_MARKDOWN_ERROR_LINES) {
                                appendLine("... (${lines.size - MAX_MARKDOWN_ERROR_LINES} more lines truncated)")
                            }
                            appendLine("```")
                            appendLine()
                            appendLine("</details>")
                        } else {
                            appendLine("```text")
                            appendLine(tc.errorMessage)
                            appendLine("```")
                        }
                    }
                    appendLine()
                }
            }

            report.generation?.let { gen ->
                if (gen.privateViolations.isNotEmpty() || gen.ignoredPreviews.isNotEmpty() || gen.diagnostics.isNotEmpty()) {
                    appendLine("## Generation & Coverage Inventory")
                    appendLine()
                    if (gen.privateViolations.isNotEmpty()) {
                        appendLine("### Private Previews Skipped (${gen.privateViolations.size})")
                        appendLine()
                        gen.privateViolations.forEach { v ->
                            val lineSuffix = v.line?.let { ":$it" }.orEmpty()
                            appendLine("- `${v.functionName}` (`${v.file}$lineSuffix`)")
                        }
                        appendLine()
                    }
                    if (gen.ignoredPreviews.isNotEmpty()) {
                        appendLine("### Ignored Previews (`@IgnorePreview`, ${gen.ignoredPreviews.size})")
                        appendLine()
                        gen.ignoredPreviews.forEach { ig ->
                            val lineSuffix = ig.line?.let { ":$it" }.orEmpty()
                            appendLine("- `${ig.functionName}` (`${ig.file}$lineSuffix`)")
                        }
                        appendLine()
                    }
                    if (gen.diagnostics.isNotEmpty()) {
                        appendLine("### Generation Diagnostics (${gen.diagnostics.size})")
                        appendLine()
                        gen.diagnostics.forEach { d ->
                            val loc = d.file?.let { f -> d.line?.let { "$f:$it" } ?: f }.orEmpty()
                            appendLine("- **[${d.severity.name}]** `${d.code}`${if (loc.isNotEmpty()) " (`$loc`)" else ""}: ${d.message}")
                        }
                        appendLine()
                    }
                }
            }
        }
    }

    fun renderHtml(
        report: ScreenshotRunReport,
        outputFile: File? = null,
        projectRoot: File? = null,
        embedImages: EmbedImagesMode = EmbedImagesMode.ALL,
    ): String {
        val htmlDir = outputFile?.absoluteFile?.parentFile
        val scopeLabel = listOf(report.module, report.variant).filter { it.isNotBlank() }.joinToString(" / ")
        val title = if (scopeLabel.isNotEmpty()) "AutoShot Report — $scopeLabel" else "AutoShot Screenshot Report"
        val statusClass = when (report.overallStatus) {
            "PASS" -> "badge-pass"
            "MISSING_BASELINES_ONLY" -> "badge-missing"
            "VISUAL_REGRESSION" -> "badge-diff"
            else -> "badge-error"
        }

        return buildString {
            appendLine("<!DOCTYPE html>")
            appendLine("<html lang=\"en\">")
            appendLine("<head>")
            appendLine("  <meta charset=\"UTF-8\">")
            appendLine("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">")
            appendLine("  <title>${escapeHtml(title)}</title>")
            appendLine("  <style>")
            appendLine(HTML_STYLES)
            appendLine("  </style>")
            appendLine("</head>")
            appendLine("<body>")
            appendLine("<div class=\"container\">")
            appendLine("  <header class=\"header\">")
            appendLine("    <div>")
            appendLine("      <h1>${escapeHtml(title)}</h1>")
            appendLine("      <p class=\"meta\">Generated ${escapeHtml(report.generatedAt)} · AutoShot ${escapeHtml(report.toolVersion)} · Duration ${"%.2f".format(report.summary.totalDurationSeconds)}s</p>")
            appendLine("    </div>")
            appendLine("    <div class=\"header-badges\">")
            appendLine("      <span class=\"badge $statusClass\">${escapeHtml(report.overallStatus)}</span>")
            appendLine("      <span class=\"badge badge-action\">Action: ${escapeHtml(report.recommendedAction)}</span>")
            appendLine("    </div>")
            appendLine("  </header>")

            appendLine("  <section class=\"kpi-grid\">")
            appendKpiCard("Total Tests", report.summary.totalTests.toString(), "kpi-neutral")
            appendKpiCard("Passed", report.summary.passed.toString(), "kpi-pass")
            appendKpiCard("Visual Diffs", report.summary.visualDiffs.toString(), if (report.summary.visualDiffs > 0) "kpi-diff" else "kpi-neutral")
            appendKpiCard("Missing Baselines", report.summary.missingBaselines.toString(), if (report.summary.missingBaselines > 0) "kpi-missing" else "kpi-neutral")
            val hardErrCount = report.summary.renderErrors + report.summary.invalidImages + report.summary.otherFailures
            appendKpiCard("Render / Errors", hardErrCount.toString(), if (hardErrCount > 0) "kpi-error" else "kpi-neutral")
            report.generation?.let { gen ->
                appendKpiCard("Discovered Previews", gen.counts.discoveredPreviews.toString(), "kpi-neutral")
                appendKpiCard("Ignored Previews", gen.counts.ignoredPreviews.toString(), "kpi-neutral")
                appendKpiCard("Private Skipped", gen.counts.privateViolations.toString(), if (gen.counts.privateViolations > 0) "kpi-missing" else "kpi-neutral")
            }
            appendLine("  </section>")

            appendLine("  <section class=\"toolbar\">")
            appendLine("    <div class=\"filters\" role=\"group\" aria-label=\"Filter tests by status\">")
            appendLine("      <button class=\"filter-btn active\" data-filter=\"ALL\">All (${report.summary.totalTests})</button>")
            appendLine("      <button class=\"filter-btn\" data-filter=\"VISUAL_DIFF\">Visual Diff (${report.summary.visualDiffs})</button>")
            appendLine("      <button class=\"filter-btn\" data-filter=\"MISSING_BASELINE\">Missing Baseline (${report.summary.missingBaselines})</button>")
            appendLine("      <button class=\"filter-btn\" data-filter=\"ERROR\">Errors ($hardErrCount)</button>")
            appendLine("      <button class=\"filter-btn\" data-filter=\"PASS\">Passed (${report.summary.passed})</button>")
            appendLine("    </div>")
            appendLine("    <input id=\"searchInput\" class=\"search\" type=\"search\" placeholder=\"Search class, method, or preview...\" aria-label=\"Search tests\">")
            appendLine("  </section>")

            appendLine("  <main id=\"testList\" class=\"test-list\">")
            if (report.tests.isEmpty()) {
                appendLine("    <div class=\"empty-state\">No screenshot test results were found in the results directory.</div>")
            } else {
                report.tests.forEach { tc ->
                    val filterGroup = when (tc.status) {
                        ScreenshotTestStatus.RENDER_ERROR,
                        ScreenshotTestStatus.INVALID_IMAGE,
                        ScreenshotTestStatus.OTHER_FAILURE,
                        -> "ERROR"

                        else -> tc.status.name
                    }
                    val cardStatusClass = when (tc.status) {
                        ScreenshotTestStatus.PASS -> "badge-pass"
                        ScreenshotTestStatus.VISUAL_DIFF -> "badge-diff"
                        ScreenshotTestStatus.MISSING_BASELINE -> "badge-missing"
                        ScreenshotTestStatus.SKIPPED -> "badge-neutral"
                        else -> "badge-error"
                    }
                    val searchText = "${tc.className} ${tc.testName} ${tc.methodName.orEmpty()} ${tc.previewName.orEmpty()}".lowercase()
                    val shouldEmbed = when (embedImages) {
                        EmbedImagesMode.ALL -> true
                        EmbedImagesMode.FAILURES -> tc.status != ScreenshotTestStatus.PASS
                        EmbedImagesMode.NONE -> false
                    }
                    val openByDefault = tc.status != ScreenshotTestStatus.PASS

                    appendLine("    <article class=\"test-card\" data-status=\"$filterGroup\" data-search=\"${escapeHtml(searchText)}\">")
                    appendLine("      <details${if (openByDefault) " open" else ""}>")
                    appendLine("        <summary class=\"test-header\">")
                    appendLine("          <div class=\"test-title-wrap\">")
                    appendLine("            <span class=\"badge $cardStatusClass\">${escapeHtml(tc.status.name)}</span>")
                    appendLine("            <span class=\"test-title\">${escapeHtml(tc.methodName ?: tc.testName)}</span>")
                    if (!tc.previewName.isNullOrBlank()) {
                        appendLine("            <span class=\"test-sub\">[${escapeHtml(tc.previewName)}]</span>")
                    }
                    appendLine("            <span class=\"test-class\">${escapeHtml(tc.className)}</span>")
                    appendLine("          </div>")
                    appendLine("          <div class=\"test-metrics\">")
                    tc.diffPercent?.let {
                        appendLine("            <span class=\"metric\">diff: ${"%.4f".format(it * 100.0)}%</span>")
                    }
                    appendLine("            <span class=\"metric\">${"%.3f".format(tc.durationSeconds)}s</span>")
                    appendLine("          </div>")
                    appendLine("        </summary>")
                    appendLine("        <div class=\"test-body\">")

                    val hasAnyImage = !tc.refImagePath.isNullOrBlank() || !tc.newImagePath.isNullOrBlank() || !tc.diffImagePath.isNullOrBlank()
                    if (hasAnyImage) {
                        appendLine("          <div class=\"image-grid\">")
                        appendImageFigure("Reference (Baseline)", tc.refImagePath, shouldEmbed, htmlDir, projectRoot)
                        appendImageFigure("Actual (Rendered)", tc.newImagePath, shouldEmbed, htmlDir, projectRoot)
                        if (!tc.diffImagePath.isNullOrBlank() || tc.status == ScreenshotTestStatus.VISUAL_DIFF) {
                            appendImageFigure("Visual Diff", tc.diffImagePath, shouldEmbed, htmlDir, projectRoot)
                        }
                        appendLine("          </div>")
                    }

                    if (!tc.errorMessage.isNullOrBlank() || !tc.failureType.isNullOrBlank()) {
                        appendLine("          <div class=\"error-box\">")
                        if (!tc.failureType.isNullOrBlank()) {
                            appendLine("            <div class=\"error-type\">${escapeHtml(tc.failureType)}</div>")
                        }
                        if (!tc.errorMessage.isNullOrBlank()) {
                            val lines = tc.errorMessage.lines()
                            if (isLongErrorMessage(tc.errorMessage, lines)) {
                                val summary = extractErrorSummary(tc.errorMessage)
                                val lineLabel = if (lines.size == 1) "1 line" else "${lines.size} lines"
                                appendLine("            <div class=\"error-summary\">${escapeHtml(summary)}</div>")
                                appendLine("            <details class=\"error-details\">")
                                appendLine("              <summary class=\"error-toggle\">Show full error details ($lineLabel)</summary>")
                                appendLine("              <pre class=\"error-trace\">${escapeHtml(tc.errorMessage)}</pre>")
                                appendLine("            </details>")
                            } else {
                                appendLine("            <pre class=\"error-trace\">${escapeHtml(tc.errorMessage)}</pre>")
                            }
                        }
                        appendLine("          </div>")
                    }
                    appendLine("        </div>")
                    appendLine("      </details>")
                    appendLine("    </article>")
                }
            }
            appendLine("  </main>")

            report.generation?.let { gen ->
                if (gen.privateViolations.isNotEmpty() || gen.ignoredPreviews.isNotEmpty() || gen.diagnostics.isNotEmpty()) {
                    appendLine("  <section class=\"inventory\">")
                    appendLine("    <h2>Generation &amp; Coverage Inventory</h2>")
                    if (gen.privateViolations.isNotEmpty()) {
                        appendLine("    <h3>Private Previews Skipped (${gen.privateViolations.size})</h3>")
                        appendLine("    <table><thead><tr><th>Function</th><th>Package</th><th>File</th><th>Line</th></tr></thead><tbody>")
                        gen.privateViolations.forEach { v ->
                            appendLine("      <tr><td><code>${escapeHtml(v.functionName)}</code></td><td><code>${escapeHtml(v.packageName)}</code></td><td><code>${escapeHtml(v.file)}</code></td><td>${v.line ?: "-"}</td></tr>")
                        }
                        appendLine("    </tbody></table>")
                    }
                    if (gen.ignoredPreviews.isNotEmpty()) {
                        appendLine("    <h3>Ignored Previews (@IgnorePreview, ${gen.ignoredPreviews.size})</h3>")
                        appendLine("    <table><thead><tr><th>Function</th><th>Package</th><th>File</th><th>Line</th></tr></thead><tbody>")
                        gen.ignoredPreviews.forEach { ig ->
                            appendLine("      <tr><td><code>${escapeHtml(ig.functionName)}</code></td><td><code>${escapeHtml(ig.packageName)}</code></td><td><code>${escapeHtml(ig.file)}</code></td><td>${ig.line ?: "-"}</td></tr>")
                        }
                        appendLine("    </tbody></table>")
                    }
                    if (gen.diagnostics.isNotEmpty()) {
                        appendLine("    <h3>Generation Diagnostics (${gen.diagnostics.size})</h3>")
                        appendLine("    <table><thead><tr><th>Severity</th><th>Code</th><th>Location</th><th>Message</th></tr></thead><tbody>")
                        gen.diagnostics.forEach { d ->
                            val loc = d.file?.let { f -> d.line?.let { "$f:$it" } ?: f }.orEmpty()
                            appendLine("      <tr><td><code>${escapeHtml(d.severity.name)}</code></td><td><code>${escapeHtml(d.code)}</code></td><td><code>${escapeHtml(loc)}</code></td><td>${escapeHtml(d.message)}</td></tr>")
                        }
                        appendLine("    </tbody></table>")
                    }
                    appendLine("  </section>")
                }
            }

            appendLine("</div>")
            appendLine("<div id=\"lightbox\" class=\"lightbox\" hidden><img id=\"lightboxImg\" alt=\"Zoomed screenshot\"></div>")
            appendLine("<script>")
            appendLine(HTML_SCRIPT)
            appendLine("</script>")
            appendLine("</body>")
            appendLine("</html>")
        }
    }

    private fun StringBuilder.appendKpiCard(label: String, value: String, cssClass: String) {
        appendLine("    <div class=\"kpi-card $cssClass\"><div class=\"kpi-value\">${escapeHtml(value)}</div><div class=\"kpi-label\">${escapeHtml(label)}</div></div>")
    }

    private fun StringBuilder.appendImageFigure(
        caption: String,
        rawPath: String?,
        embed: Boolean,
        htmlDir: File?,
        projectRoot: File?,
    ) {
        appendLine("            <figure class=\"image-card\">")
        appendLine("              <figcaption>${escapeHtml(caption)}</figcaption>")
        if (rawPath.isNullOrBlank()) {
            appendLine("              <div class=\"img-missing\">Not available</div>")
        } else {
            val resolved = resolvePath(rawPath, projectRoot)
            if (resolved.isFile) {
                val src = if (embed) {
                    val encoded = Base64.getEncoder().encodeToString(resolved.readBytes())
                    "data:image/png;base64,$encoded"
                } else {
                    relativize(resolved, htmlDir)
                }
                appendLine("              <img src=\"${escapeHtml(src)}\" alt=\"${escapeHtml(caption)}\" loading=\"lazy\" class=\"zoomable\">")
            } else {
                appendLine("              <div class=\"img-missing\">Missing file: <code>${escapeHtml(rawPath)}</code></div>")
            }
        }
        appendLine("            </figure>")
    }

    private fun formatMarkdownImageLink(
        label: String,
        rawPath: String?,
        mdDir: File?,
        projectRoot: File?,
    ): String {
        if (rawPath.isNullOrBlank()) return "—"
        val resolved = resolvePath(rawPath, projectRoot)
        val linkTarget = if (mdDir != null) relativize(resolved, mdDir) else rawPath
        return if (resolved.isFile) "[$label]($linkTarget)" else "`$rawPath` (missing)"
    }

    internal fun resolvePath(rawPath: String, projectRoot: File?): File {
        val direct = File(rawPath)
        if (direct.isAbsolute || direct.exists()) return direct
        if (projectRoot != null) {
            val underRoot = File(projectRoot, rawPath)
            if (underRoot.exists() || !direct.isAbsolute) return underRoot
        }
        return direct
    }

    private fun relativize(target: File, baseDir: File?): String {
        if (baseDir == null) return target.path.replace('\\', '/')
        return try {
            baseDir.toPath().toAbsolutePath().normalize()
                .relativize(target.toPath().toAbsolutePath().normalize())
                .toString()
                .replace('\\', '/')
        } catch (_: Exception) {
            target.path.replace('\\', '/')
        }
    }

    private fun parseJUnitXml(xmlFile: File, projectRoot: File?): List<ScreenshotTestCaseReport> {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isExpandEntityReferences = false
        }
        val doc = dbf.newDocumentBuilder().parse(xmlFile)
        val root = doc.documentElement
        val suiteName = root.getAttribute("name").orEmpty()
        val testCaseNodes = root.getElementsByTagName("testcase")
        val results = mutableListOf<ScreenshotTestCaseReport>()

        for (idx in 0 until testCaseNodes.length) {
            val elem = testCaseNodes.item(idx) as? Element ?: continue
            val testName = elem.getAttribute("name").orEmpty()
            val className = elem.getAttribute("classname").ifBlank { suiteName }
            val duration = elem.getAttribute("time").toDoubleOrNull() ?: 0.0

            val props = mutableMapOf<String, String>()
            val propNodes = elem.getElementsByTagName("property")
            for (pIdx in 0 until propNodes.length) {
                val pElem = propNodes.item(pIdx) as? Element ?: continue
                val key = pElem.getAttribute("name")
                val value = pElem.getAttribute("value")
                if (key.isNotBlank()) {
                    props[key] = value
                }
            }

            val diffPercent = props["PreviewScreenshot.diffPercent"]?.toDoubleOrNull()
            val previewName = props["PreviewScreenshot.previewName"]?.takeIf { it.isNotBlank() }
            val methodName = props["PreviewScreenshot.methodName"]?.takeIf { it.isNotBlank() }
            val refImagePath = props["PreviewScreenshot.refImagePath"]?.takeIf { it.isNotBlank() }
            val newImagePath = props["PreviewScreenshot.newImagePath"]?.takeIf { it.isNotBlank() }
            val diffImagePath = props["PreviewScreenshot.diffImagePath"]?.takeIf { it.isNotBlank() }

            val failureElem = elem.getElementsByTagName("failure").item(0) as? Element
            val errorElem = elem.getElementsByTagName("error").item(0) as? Element
            val skippedElem = elem.getElementsByTagName("skipped").item(0) as? Element

            val activeFailure = failureElem ?: errorElem
            val failureType = activeFailure?.getAttribute("type")?.takeIf { it.isNotBlank() }
            val failureMessage = activeFailure?.let {
                val attrMsg = it.getAttribute("message").orEmpty()
                val body = it.textContent?.trim().orEmpty()
                when {
                    attrMsg.isNotBlank() && body.isNotBlank() && !body.contains(attrMsg) -> "$attrMsg\n$body"
                    body.isNotBlank() -> body
                    else -> attrMsg
                }
            }?.takeIf { it.isNotBlank() }

            val status = classifyTestCase(
                activeFailure = activeFailure,
                skippedElem = skippedElem,
                failureType = failureType,
                failureMessage = failureMessage,
                refImagePath = refImagePath,
                newImagePath = newImagePath,
                diffImagePath = diffImagePath,
                projectRoot = projectRoot,
            )

            results.add(
                ScreenshotTestCaseReport(
                    id = "$className#$testName",
                    suiteName = suiteName,
                    className = className,
                    testName = testName,
                    methodName = methodName,
                    previewName = previewName,
                    status = status,
                    durationSeconds = duration,
                    diffPercent = diffPercent,
                    refImagePath = refImagePath,
                    newImagePath = newImagePath,
                    diffImagePath = diffImagePath,
                    failureType = failureType,
                    errorMessage = failureMessage,
                ),
            )
        }

        return results
    }

    private fun classifyTestCase(
        activeFailure: Element?,
        skippedElem: Element?,
        failureType: String?,
        failureMessage: String?,
        refImagePath: String?,
        newImagePath: String?,
        diffImagePath: String?,
        projectRoot: File?,
    ): ScreenshotTestStatus {
        if (activeFailure == null) {
            return if (skippedElem != null) ScreenshotTestStatus.SKIPPED else ScreenshotTestStatus.PASS
        }

        val type = failureType.orEmpty()
        val msg = failureMessage.orEmpty()

        return when {
            type.contains("ScreenshotRenderException") || msg.contains("Screenshot rendering failed") ->
                ScreenshotTestStatus.RENDER_ERROR

            type.contains("ScreenshotImageInvalidException") ->
                ScreenshotTestStatus.INVALID_IMAGE

            type.contains("ImageComparisonAssertionError") ||
                !diffImagePath.isNullOrBlank() ||
                msg.contains("Image comparison failed", ignoreCase = true) ||
                msg.contains("different from reference", ignoreCase = true) ->
                ScreenshotTestStatus.VISUAL_DIFF

            type.contains("ScreenshotImageNotFoundException") ||
                msg.contains("Reference image", ignoreCase = true) -> {
                val refMissing = refImagePath.isNullOrBlank() || !resolvePath(refImagePath, projectRoot).exists()
                val newMissing = !newImagePath.isNullOrBlank() && !resolvePath(newImagePath, projectRoot).exists()
                when {
                    refMissing -> ScreenshotTestStatus.MISSING_BASELINE
                    newMissing -> ScreenshotTestStatus.RENDER_ERROR
                    else -> ScreenshotTestStatus.MISSING_BASELINE
                }
            }

            else -> ScreenshotTestStatus.OTHER_FAILURE
        }
    }

    private fun statusSortPriority(status: ScreenshotTestStatus): Int = when (status) {
        ScreenshotTestStatus.VISUAL_DIFF -> 0
        ScreenshotTestStatus.RENDER_ERROR -> 1
        ScreenshotTestStatus.INVALID_IMAGE -> 2
        ScreenshotTestStatus.OTHER_FAILURE -> 3
        ScreenshotTestStatus.MISSING_BASELINE -> 4
        ScreenshotTestStatus.SKIPPED -> 5
        ScreenshotTestStatus.PASS -> 6
    }

    private fun isLongErrorMessage(message: String, lines: List<String> = message.lines()): Boolean {
        return lines.size > LONG_ERROR_LINE_THRESHOLD || message.length > LONG_ERROR_CHAR_THRESHOLD
    }

    private fun extractErrorSummary(message: String): String {
        val firstLine = message.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        return if (firstLine.length > MAX_SUMMARY_LENGTH) {
            firstLine.take(MAX_SUMMARY_LENGTH - 1) + "…"
        } else {
            firstLine
        }
    }

    private fun escapeHtml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private const val LONG_ERROR_LINE_THRESHOLD: Int = 3
    private const val LONG_ERROR_CHAR_THRESHOLD: Int = 240
    private const val MAX_SUMMARY_LENGTH: Int = 180
    private const val MAX_MARKDOWN_ERROR_LINES: Int = 120

    private val HTML_STYLES = """
        :root {
          --bg: #f8fafc;
          --surface: #ffffff;
          --border: #e2e8f0;
          --text: #0f172a;
          --muted: #475569;
          --pass: #15803d;
          --pass-bg: #dcfce7;
          --diff: #b91c1c;
          --diff-bg: #fee2e2;
          --missing: #b45309;
          --missing-bg: #fef3c7;
          --error: #7e22ce;
          --error-bg: #f3e8ff;
          --accent: #2563eb;
          --checker-a: #e2e8f0;
          --checker-b: #f8fafc;
        }
        @media (prefers-color-scheme: dark) {
          :root {
            --bg: #0f172a;
            --surface: #1e293b;
            --border: #334155;
            --text: #f1f5f9;
            --muted: #94a3b8;
            --pass: #4ade80;
            --pass-bg: #14532d;
            --diff: #f87171;
            --diff-bg: #7f1d1d;
            --missing: #fbbf24;
            --missing-bg: #78350f;
            --error: #c084fc;
            --error-bg: #581c87;
            --accent: #60a5fa;
            --checker-a: #cbd5e1;
            --checker-b: #e2e8f0;
          }
        }
        * { box-sizing: border-box; }
        body {
          margin: 0;
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
          background: var(--bg);
          color: var(--text);
          line-height: 1.5;
        }
        .container { max-width: 1280px; margin: 0 auto; padding: 24px; }
        .header {
          display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center;
          gap: 16px; margin-bottom: 20px; padding-bottom: 16px; border-bottom: 1px solid var(--border);
        }
        .header h1 { margin: 0; font-size: 1.5rem; }
        .meta { margin: 4px 0 0; color: var(--muted); font-size: 0.875rem; }
        .header-badges { display: flex; flex-wrap: wrap; gap: 8px; }
        .badge {
          display: inline-flex; align-items: center; padding: 4px 10px;
          border-radius: 999px; font-size: 0.75rem; font-weight: 700; letter-spacing: 0.02em;
        }
        .badge-pass { background: var(--pass-bg); color: var(--pass); }
        .badge-diff { background: var(--diff-bg); color: var(--diff); }
        .badge-missing { background: var(--missing-bg); color: var(--missing); }
        .badge-error { background: var(--error-bg); color: var(--error); }
        .badge-neutral, .badge-action { background: var(--surface); color: var(--text); border: 1px solid var(--border); }
        .kpi-grid {
          display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
          gap: 12px; margin-bottom: 20px;
        }
        .kpi-card {
          background: var(--surface); border: 1px solid var(--border); border-radius: 10px;
          padding: 14px 16px;
        }
        .kpi-value { font-size: 1.6rem; font-weight: 700; }
        .kpi-label { font-size: 0.8rem; color: var(--muted); }
        .kpi-pass .kpi-value { color: var(--pass); }
        .kpi-diff .kpi-value { color: var(--diff); }
        .kpi-missing .kpi-value { color: var(--missing); }
        .kpi-error .kpi-value { color: var(--error); }
        .toolbar {
          display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center;
          gap: 12px; margin-bottom: 16px;
        }
        .filters { display: flex; flex-wrap: wrap; gap: 8px; }
        .filter-btn {
          background: var(--surface); color: var(--text); border: 1px solid var(--border);
          border-radius: 8px; padding: 6px 12px; font-size: 0.85rem; cursor: pointer;
        }
        .filter-btn.active { background: var(--accent); color: #fff; border-color: var(--accent); }
        .search {
          background: var(--surface); color: var(--text); border: 1px solid var(--border);
          border-radius: 8px; padding: 7px 12px; min-width: 280px; font-size: 0.875rem;
        }
        .test-list { display: flex; flex-direction: column; gap: 12px; }
        .test-card {
          background: var(--surface); border: 1px solid var(--border); border-radius: 10px;
          overflow: hidden;
        }
        .test-card[hidden] { display: none; }
        .test-header {
          display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center;
          gap: 12px; padding: 12px 16px; cursor: pointer; list-style: none;
        }
        .test-header::-webkit-details-marker { display: none; }
        .test-title-wrap { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
        .test-title { font-weight: 600; }
        .test-sub { color: var(--muted); font-size: 0.85rem; }
        .test-class { color: var(--muted); font-size: 0.8rem; font-family: ui-monospace, SFMono-Regular, monospace; }
        .test-metrics { display: flex; gap: 12px; font-size: 0.8rem; color: var(--muted); }
        .test-body { padding: 0 16px 16px; border-top: 1px solid var(--border); }
        .image-grid {
          display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
          gap: 12px; margin-top: 14px;
        }
        .image-card {
          margin: 0; background: var(--bg); border: 1px solid var(--border);
          border-radius: 8px; padding: 10px; text-align: center;
        }
        .image-card figcaption { font-size: 0.8rem; font-weight: 600; color: var(--muted); margin-bottom: 8px; }
        .image-card img {
          max-width: 100%; max-height: 420px; object-fit: contain; border-radius: 4px;
          cursor: zoom-in; background: repeating-conic-gradient(var(--checker-a) 0% 25%, var(--checker-b) 0% 50%) 50% / 12px 12px;
        }
        .img-missing { font-size: 0.8rem; color: var(--muted); padding: 24px 8px; word-break: break-all; }
        .error-box {
          margin-top: 14px; background: var(--bg); border: 1px solid var(--border);
          border-radius: 8px; padding: 12px;
        }
        .error-type { font-weight: 700; color: var(--error); margin-bottom: 6px; font-family: ui-monospace, monospace; font-size: 0.85rem; }
        .error-summary { font-size: 0.85rem; margin-bottom: 8px; font-family: ui-monospace, SFMono-Regular, monospace; word-break: break-word; }
        .error-details { margin-top: 4px; }
        .error-toggle {
          display: inline-block; cursor: pointer; font-size: 0.8rem; font-weight: 600;
          color: var(--accent); user-select: none;
        }
        .error-toggle:hover { text-decoration: underline; }
        .error-box pre, .error-trace {
          margin: 8px 0 0; overflow: auto; max-height: 360px; padding: 10px;
          background: var(--surface); border: 1px solid var(--border); border-radius: 6px;
          font-size: 0.8rem; white-space: pre-wrap; word-break: break-word;
        }
        .inventory { margin-top: 32px; }
        .inventory table {
          width: 100%; border-collapse: collapse; background: var(--surface);
          border: 1px solid var(--border); border-radius: 8px; overflow: hidden; margin-bottom: 20px;
          font-size: 0.85rem;
        }
        .inventory th, .inventory td { text-align: left; padding: 8px 12px; border-bottom: 1px solid var(--border); }
        .inventory th { background: var(--bg); color: var(--muted); }
        .empty-state {
          text-align: center; padding: 36px; background: var(--surface);
          border: 1px solid var(--border); border-radius: 10px; color: var(--muted);
        }
        .lightbox {
          position: fixed; inset: 0; background: rgba(0, 0, 0, 0.85);
          display: flex; align-items: center; justify-content: center; z-index: 1000; cursor: zoom-out;
        }
        .lightbox[hidden] { display: none; }
        .lightbox img { max-width: 92vw; max-height: 92vh; border-radius: 6px; }
    """.trimIndent()

    private val HTML_SCRIPT = """
        (function () {
          let activeFilter = 'ALL';
          const buttons = document.querySelectorAll('.filter-btn');
          const searchInput = document.getElementById('searchInput');
          const cards = document.querySelectorAll('.test-card');
          function applyFilters() {
            const q = (searchInput.value || '').trim().toLowerCase();
            cards.forEach(card => {
              const statusMatch = activeFilter === 'ALL' || card.dataset.status === activeFilter;
              const textMatch = !q || (card.dataset.search || '').includes(q);
              card.hidden = !(statusMatch && textMatch);
            });
          }
          buttons.forEach(btn => {
            btn.addEventListener('click', () => {
              buttons.forEach(b => b.classList.remove('active'));
              btn.classList.add('active');
              activeFilter = btn.dataset.filter || 'ALL';
              applyFilters();
            });
          });
          if (searchInput) searchInput.addEventListener('input', applyFilters);
          const lightbox = document.getElementById('lightbox');
          const lightboxImg = document.getElementById('lightboxImg');
          document.querySelectorAll('img.zoomable').forEach(img => {
            img.addEventListener('click', () => {
              lightboxImg.src = img.src;
              lightbox.hidden = false;
            });
          });
          if (lightbox) {
            lightbox.addEventListener('click', () => { lightbox.hidden = true; });
            document.addEventListener('keydown', e => { if (e.key === 'Escape') lightbox.hidden = true; });
          }
        })();
    """.trimIndent()
}
