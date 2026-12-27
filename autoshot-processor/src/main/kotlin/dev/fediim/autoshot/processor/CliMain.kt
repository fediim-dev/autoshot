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

import java.io.File
import java.io.PrintStream

object CliMain {
    const val EXIT_OK: Int = 0
    const val EXIT_USAGE: Int = 2
    const val EXIT_ERROR: Int = 3
    const val EXIT_POLICY_VIOLATION: Int = 4
    const val EXIT_TEST_FAILURE: Int = 5

    @JvmStatic
    fun main(args: Array<String>) {
        val exitCode = runCli(args)
        if (exitCode != 0) {
            System.exit(exitCode)
        }
    }

    @JvmStatic
    fun runCli(
        args: Array<String>,
        out: PrintStream = System.out,
        err: PrintStream = System.err,
    ): Int {
        if (args.isEmpty()) {
            printUsage(err)
            return EXIT_USAGE
        }

        val first = args[0]
        if (first == "--help" || first == "-h" || first == "help") {
            printUsage(out)
            return EXIT_OK
        }
        if (first == "--version" || first == "-V" || first == "version") {
            out.println("autoshot ${VersionInfo.version}")
            return EXIT_OK
        }

        return when (first) {
            "generate" -> runGenerate(args.copyOfRange(1, args.size), out, err)

            "report" -> runReport(args.copyOfRange(1, args.size), out, err)

            "baseline" -> runBaseline(args.copyOfRange(1, args.size), out, err)

            "fix-visibility" -> runFixVisibility(args.copyOfRange(1, args.size), out, err)

            else -> {
                if (first.startsWith("-")) {
                    runGenerate(args, out, err)
                } else {
                    err.println("Error: Unknown subcommand '$first'.")
                    printUsage(err)
                    EXIT_USAGE
                }
            }
        }
    }

    private fun runGenerate(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        var sources = ""
        var output = ""
        var customAnnotationsArg = ""
        var visibilityReportPath = ""
        var metadataPath = ""
        var reportPath = ""
        var format = "text"
        var clean = false
        var strict = false
        var failOnPrivatePreviews = false
        var quiet = false

        var i = 0
        while (i < args.size) {
            when (val flag = args[i]) {
                "--help", "-h" -> {
                    printGenerateUsage(out)
                    return EXIT_OK
                }

                "--version", "-V" -> {
                    out.println("autoshot ${VersionInfo.version}")
                    return EXIT_OK
                }

                "--sources" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    sources = value
                    i += 2
                }

                "--output" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    output = value
                    i += 2
                }

                "--custom-annotations" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    customAnnotationsArg = value
                    i += 2
                }

                "--visibility-report" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    visibilityReportPath = value
                    i += 2
                }

                "--metadata" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    metadataPath = value
                    i += 2
                }

                "--report" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    reportPath = value
                    i += 2
                }

                "--format" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    if (value != "text" && value != "json") {
                        err.println("Error: Invalid --format '$value'. Expected 'text' or 'json'.")
                        return EXIT_USAGE
                    }
                    format = value
                    i += 2
                }

                "--clean" -> {
                    clean = true
                    i++
                }

                "--strict" -> {
                    strict = true
                    failOnPrivatePreviews = true
                    i++
                }

                "--fail-on-private-previews" -> {
                    failOnPrivatePreviews = true
                    i++
                }

                "--quiet", "-q" -> {
                    quiet = true
                    i++
                }

                else -> {
                    err.println("Error: Unknown option '$flag'.")
                    printGenerateUsage(err)
                    return EXIT_USAGE
                }
            }
        }

        if (sources.isNotEmpty() && metadataPath.isNotEmpty()) {
            err.println("Error: --sources and --metadata are mutually exclusive.")
            return EXIT_USAGE
        }
        if ((sources.isEmpty() && metadataPath.isEmpty()) || output.isEmpty()) {
            err.println("Error: Either --sources or --metadata and --output are required.")
            printGenerateUsage(err)
            return EXIT_USAGE
        }

        val outputDir = File(output)
        val diagnostics = mutableListOf<Diagnostic>()
        val generatedFiles = mutableListOf<File>()
        val ignoredPreviews = mutableListOf<IgnoredPreviewEntry>()
        val privateViolations = mutableListOf<PrivateViolationEntry>()
        var scannedFilesCount = 0
        var generatedWrappersCount = 0
        val mode = if (metadataPath.isNotEmpty()) "metadata" else "standalone"

        if (metadataPath.isNotEmpty()) {
            val file = File(metadataPath)
            if (!file.exists() || !file.isFile) {
                err.println("Error: Metadata file does not exist: $metadataPath")
                return EXIT_USAGE
            }
            if (customAnnotationsArg.isNotEmpty()) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "CUSTOM_ANNOTATIONS_IGNORED_IN_METADATA_MODE",
                        file = metadataPath,
                        line = null,
                        message = "--custom-annotations is ignored in --metadata mode because KSP resolves custom meta-annotations automatically.",
                    ),
                )
            }

            val parsed = try {
                parseMetadataFile(file)
            } catch (e: Exception) {
                err.println("Error: Failed to parse metadata file '$metadataPath': ${e.message}")
                return EXIT_ERROR
            }

            scannedFilesCount = parsed.scannedFiles
            ignoredPreviews.addAll(parsed.ignoredPreviews)
            privateViolations.addAll(parsed.privateViolations)
            diagnostics.addAll(parsed.diagnostics)

            val grouped = parsed.functions.groupBy {
                it.info.packageName to File(it.sourceFileName).name.removeSuffix(".kt")
            }

            for ((key, funcs) in grouped) {
                val (pkgName, sourceFileName) = key
                val allImports = linkedSetOf<String>()
                funcs.forEach {
                    allImports.addAll(it.imports)
                    if (pkgName.isNotEmpty()) {
                        allImports.add("$pkgName.${it.info.name}")
                    }
                }
                val previewFuncInfos = funcs.map { it.info }
                try {
                    val generated = Generator.generate(
                        packageName = pkgName,
                        sourceFileName = sourceFileName,
                        imports = allImports.toList(),
                        previewFunctions = previewFuncInfos,
                        outputDir = outputDir,
                    )
                    generatedFiles.add(generated)
                    generatedWrappersCount += previewFuncInfos.size
                } catch (e: Exception) {
                    diagnostics.add(
                        Diagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "GENERATION_FAILED",
                            file = funcs.firstOrNull()?.info?.filePath,
                            line = null,
                            message = "Failed to generate wrapper for '$sourceFileName': ${e.message}",
                        ),
                    )
                }
            }
        } else {
            val sourcePaths = sources.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (sourcePaths.isEmpty()) {
                err.println("Error: --sources must specify at least one path.")
                return EXIT_USAGE
            }

            val missingPaths = sourcePaths.filter { !File(it).exists() }
            if (missingPaths.isNotEmpty()) {
                err.println("Error: Source path(s) do not exist: ${missingPaths.joinToString(", ")}")
                return EXIT_USAGE
            }

            val excluded = listOf("/generated/", "/test/", "/androidTest/", "/screenshotTest/")
            val ktFiles = sourcePaths.flatMap { findKtFiles(it) }
                .distinctBy { it.canonicalPath }
                .filter { file ->
                    val normalizedPath = file.absolutePath.replace('\\', '/')
                    excluded.none { path -> normalizedPath.contains(path, ignoreCase = true) }
                }

            scannedFilesCount = ktFiles.size

            val fileContents = linkedMapOf<File, String>()
            for (file in ktFiles) {
                try {
                    val content = file.readText()
                    if (content.isNotEmpty()) {
                        fileContents[file] = content
                    }
                } catch (e: Exception) {
                    diagnostics.add(
                        Diagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "FILE_READ_FAILED",
                            file = file.absolutePath,
                            line = null,
                            message = "Failed to read file: ${e.message}",
                        ),
                    )
                }
            }

            val knownPreviewAnnotations = mutableSetOf(
                "Preview",
                "PreviewLightDark",
                AnnotationImports.PREVIEW,
                AnnotationImports.PREVIEW_LIGHT_DARK,
                AnnotationImports.KMP_PREVIEW,
            )

            if (customAnnotationsArg.isNotEmpty()) {
                customAnnotationsArg.split(',').forEach {
                    val trimmed = it.trim()
                    if (trimmed.isNotEmpty()) {
                        knownPreviewAnnotations.add(trimmed)
                        if (trimmed.contains('.')) {
                            val shortName = trimmed.split('.')
                                .dropWhile { seg -> seg.firstOrNull()?.isUpperCase() != true }
                                .joinToString(".")
                                .ifEmpty { trimmed.substringAfterLast('.') }
                            knownPreviewAnnotations.add(shortName)
                        }
                    }
                }
            }

            // Pass 1: Discover custom annotations
            var prevSize = 0
            while (knownPreviewAnnotations.size != prevSize) {
                prevSize = knownPreviewAnnotations.size
                for ((file, content) in fileContents) {
                    try {
                        val parser = KotlinParser(content, file.absolutePath)
                        parser.parse(knownPreviewAnnotations)
                        for (customAnno in parser.customAnnotations) {
                            knownPreviewAnnotations.add(customAnno.name)
                            if (parser.packageName.isNotEmpty()) {
                                knownPreviewAnnotations.add("${parser.packageName}.${customAnno.name}")
                            }
                        }
                    } catch (e: Exception) {
                        diagnostics.add(
                            Diagnostic(
                                severity = DiagnosticSeverity.ERROR,
                                code = "DISCOVERY_PARSE_FAILED",
                                file = file.absolutePath,
                                line = null,
                                message = "Failed to parse during custom annotation discovery: ${e.message}",
                            ),
                        )
                    }
                }
            }

            // Pass 2: Parse preview functions and generate code
            for ((file, content) in fileContents) {
                try {
                    val parser = KotlinParser(content, file.absolutePath)
                    parser.parse(knownPreviewAnnotations)

                    ignoredPreviews.addAll(parser.ignoredPreviews)
                    diagnostics.addAll(parser.diagnostics)

                    val (privatePreviews, validPreviews) = parser.previewFunctions.partition { it.isPrivate }

                    privatePreviews.forEach {
                        privateViolations.add(
                            PrivateViolationEntry(
                                file = file.absolutePath,
                                packageName = it.packageName,
                                functionName = it.name,
                                line = it.line,
                            ),
                        )
                    }

                    if (validPreviews.isNotEmpty()) {
                        val generated = Generator.generate(
                            packageName = parser.packageName,
                            sourceFileName = file.name.removeSuffix(".kt"),
                            imports = parser.imports,
                            previewFunctions = validPreviews,
                            outputDir = outputDir,
                        )
                        generatedFiles.add(generated)
                        generatedWrappersCount += validPreviews.size
                    }
                } catch (e: Exception) {
                    diagnostics.add(
                        Diagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "PARSE_OR_GENERATE_FAILED",
                            file = file.absolutePath,
                            line = null,
                            message = "Failed to parse or generate wrapper: ${e.message}",
                        ),
                    )
                }
            }
        }

        val staleFilesRemoved = if (clean) {
            cleanStaleGeneratedFiles(outputDir, generatedFiles)
        } else {
            emptyList()
        }

        if (visibilityReportPath.isNotEmpty()) {
            try {
                writeVisibilityReportOverwrite(File(visibilityReportPath), privateViolations)
            } catch (e: Exception) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        code = "VISIBILITY_REPORT_WRITE_FAILED",
                        file = visibilityReportPath,
                        line = null,
                        message = "Failed to write visibility report: ${e.message}",
                    ),
                )
            }
        }

        val errorDiagnostics = diagnostics.count { it.severity == DiagnosticSeverity.ERROR }
        val warningDiagnostics = diagnostics.count { it.severity == DiagnosticSeverity.WARNING }

        val exitCode = when {
            errorDiagnostics > 0 -> EXIT_ERROR
            failOnPrivatePreviews && privateViolations.isNotEmpty() -> EXIT_POLICY_VIOLATION
            else -> EXIT_OK
        }

        val status = when (exitCode) {
            EXIT_OK -> "success"
            EXIT_POLICY_VIOLATION -> "policy_violation"
            else -> "error"
        }

        val discoveredTotal = generatedWrappersCount + privateViolations.size + ignoredPreviews.size
        val report = GenerationReport(
            mode = mode,
            status = status,
            exitCode = exitCode,
            outputDir = outputDir.absolutePath,
            counts = GenerationCounts(
                scannedFiles = scannedFilesCount,
                discoveredPreviews = discoveredTotal,
                generatedWrappers = generatedWrappersCount,
                generatedFiles = generatedFiles.size,
                staleFilesRemoved = staleFilesRemoved.size,
                ignoredPreviews = ignoredPreviews.size,
                privateViolations = privateViolations.size,
                errorDiagnostics = errorDiagnostics,
                warningDiagnostics = warningDiagnostics,
            ),
            generatedFiles = generatedFiles.map { it.absolutePath }.sorted(),
            staleFilesRemoved = staleFilesRemoved.map { it.absolutePath }.sorted(),
            ignoredPreviews = ignoredPreviews.sortedWith(compareBy({ it.file }, { it.functionName })),
            privateViolations = privateViolations.sortedWith(compareBy({ it.file }, { it.functionName })),
            diagnostics = diagnostics,
        )

        if (reportPath.isNotEmpty()) {
            try {
                val reportFile = File(reportPath)
                reportFile.parentFile?.mkdirs()
                reportFile.writeText(report.toJson(pretty = true))
            } catch (e: Exception) {
                err.println("Error: Failed to write generation report '$reportPath': ${e.message}")
                return EXIT_ERROR
            }
        }

        if (!quiet) {
            if (format == "json") {
                out.println(report.toJson(pretty = true))
            } else {
                out.println(
                    "AutoShot [$mode]: status=$status, generated=${report.counts.generatedWrappers} wrappers in ${report.counts.generatedFiles} files, " +
                        "staleRemoved=${report.counts.staleFilesRemoved}, ignored=${report.counts.ignoredPreviews}, " +
                        "privateViolations=${report.counts.privateViolations}, errors=$errorDiagnostics, warnings=$warningDiagnostics",
                )
            }
        }

        if (strict && errorDiagnostics > 0 && format != "json") {
            diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }.forEach { d ->
                err.println("Error [${d.code}] ${d.file.orEmpty()}: ${d.message}")
            }
        } else if (errorDiagnostics > 0 && format != "json") {
            diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }.forEach { d ->
                err.println("Error [${d.code}] ${d.file.orEmpty()}: ${d.message}")
            }
        }

        return exitCode
    }

    private fun runReport(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        var resultsDirPath = ""
        var generationReportPath = ""
        var projectRootPath = ""
        var jsonOutPath = ""
        var mdOutPath = ""
        var htmlOutPath = ""
        var moduleName = ""
        var variantName = ""
        var embedImagesMode = EmbedImagesMode.ALL
        var format = "text"
        var failOnFailure = false
        var quiet = false

        var i = 0
        while (i < args.size) {
            when (val flag = args[i]) {
                "--help", "-h" -> {
                    printReportUsage(out)
                    return EXIT_OK
                }

                "--results-dir" -> {
                    resultsDirPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--generation-report" -> {
                    generationReportPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--project-root" -> {
                    projectRootPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--json-out" -> {
                    jsonOutPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--md-out" -> {
                    mdOutPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--html-out" -> {
                    htmlOutPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--module" -> {
                    moduleName = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--variant" -> {
                    variantName = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--embed-images" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    embedImagesMode = when (value.lowercase()) {
                        "all" -> EmbedImagesMode.ALL

                        "failures" -> EmbedImagesMode.FAILURES

                        "none" -> EmbedImagesMode.NONE

                        else -> {
                            err.println("Error: Invalid --embed-images '$value'. Expected 'all', 'failures', or 'none'.")
                            return EXIT_USAGE
                        }
                    }
                    i += 2
                }

                "--format" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    if (value != "text" && value != "json") {
                        err.println("Error: Invalid --format '$value'. Expected 'text' or 'json'.")
                        return EXIT_USAGE
                    }
                    format = value
                    i += 2
                }

                "--fail-on-failure" -> {
                    failOnFailure = true
                    i++
                }

                "--quiet", "-q" -> {
                    quiet = true
                    i++
                }

                else -> {
                    err.println("Error: Unknown option '$flag'.")
                    printReportUsage(err)
                    return EXIT_USAGE
                }
            }
        }

        if (resultsDirPath.isEmpty()) {
            err.println("Error: --results-dir is required.")
            printReportUsage(err)
            return EXIT_USAGE
        }

        val resultsDir = File(resultsDirPath)
        val projectRoot = projectRootPath.takeIf { it.isNotEmpty() }?.let { File(it) }
        val genReportFile = generationReportPath.takeIf { it.isNotEmpty() }?.let { File(it) }
        if (genReportFile != null && !genReportFile.exists()) {
            err.println("Error: Generation report file does not exist: $generationReportPath")
            return EXIT_USAGE
        }

        val report = try {
            ScreenshotReportAggregator.aggregate(
                resultsDir = resultsDir,
                projectRoot = projectRoot,
                generationReportFile = genReportFile,
                moduleName = moduleName,
                variantName = variantName,
            )
        } catch (e: Exception) {
            err.println("Error: Failed to aggregate screenshot test results: ${e.message}")
            return EXIT_ERROR
        }

        try {
            if (jsonOutPath.isNotEmpty()) {
                val f = File(jsonOutPath)
                f.parentFile?.mkdirs()
                f.writeText(report.toJson(pretty = true))
            }
            if (mdOutPath.isNotEmpty()) {
                val f = File(mdOutPath)
                f.parentFile?.mkdirs()
                f.writeText(ScreenshotReportAggregator.renderMarkdown(report, f, projectRoot))
            }
            if (htmlOutPath.isNotEmpty()) {
                val f = File(htmlOutPath)
                f.parentFile?.mkdirs()
                f.writeText(ScreenshotReportAggregator.renderHtml(report, f, projectRoot, embedImagesMode))
            }
        } catch (e: Exception) {
            err.println("Error: Failed to write report output: ${e.message}")
            return EXIT_ERROR
        }

        if (!quiet) {
            if (format == "json") {
                out.println(report.toJson(pretty = true))
            } else {
                out.println(
                    "AutoShot report: overallStatus=${report.overallStatus}, recommendedAction=${report.recommendedAction}, " +
                        "total=${report.summary.totalTests}, passed=${report.summary.passed}, " +
                        "visualDiffs=${report.summary.visualDiffs}, missingBaselines=${report.summary.missingBaselines}, " +
                        "renderErrors=${report.summary.renderErrors}, otherFailures=${report.summary.otherFailures}",
                )
            }
        }

        return if (failOnFailure && report.overallStatus != "PASS") EXIT_TEST_FAILURE else EXIT_OK
    }

    private fun runBaseline(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        var reportPath = ""
        var projectRootPath = ""
        var outPath = ""
        var recordMissing = false
        var dryRun = false
        var format = "text"
        var quiet = false

        var i = 0
        while (i < args.size) {
            when (val flag = args[i]) {
                "--help", "-h" -> {
                    printBaselineUsage(out)
                    return EXIT_OK
                }

                "--report" -> {
                    reportPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--project-root" -> {
                    projectRootPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--out" -> {
                    outPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--record-missing" -> {
                    recordMissing = true
                    i++
                }

                "--dry-run" -> {
                    dryRun = true
                    i++
                }

                "--format" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    if (value != "text" && value != "json") {
                        err.println("Error: Invalid --format '$value'. Expected 'text' or 'json'.")
                        return EXIT_USAGE
                    }
                    format = value
                    i += 2
                }

                "--quiet", "-q" -> {
                    quiet = true
                    i++
                }

                else -> {
                    err.println("Error: Unknown option '$flag'.")
                    printBaselineUsage(err)
                    return EXIT_USAGE
                }
            }
        }

        if (reportPath.isEmpty() || !recordMissing) {
            err.println("Error: --report and --record-missing are required.")
            printBaselineUsage(err)
            return EXIT_USAGE
        }

        val reportFile = File(reportPath)
        if (!reportFile.isFile) {
            err.println("Error: Report file does not exist: $reportPath")
            return EXIT_USAGE
        }

        val projectRoot = projectRootPath.takeIf { it.isNotEmpty() }?.let { File(it) }
        val result = try {
            BaselineManager.recordMissingBaselines(
                reportFile = reportFile,
                projectRoot = projectRoot,
                dryRun = dryRun,
            )
        } catch (e: Exception) {
            err.println("Error: Failed to process baselines: ${e.message}")
            return EXIT_ERROR
        }

        if (outPath.isNotEmpty()) {
            try {
                val outFile = File(outPath)
                outFile.parentFile?.mkdirs()
                outFile.writeText(result.toJson(pretty = true))
            } catch (e: Exception) {
                err.println("Error: Failed to write baseline report '$outPath': ${e.message}")
                return EXIT_ERROR
            }
        }

        if (!quiet) {
            if (format == "json") {
                out.println(result.toJson(pretty = true))
            } else {
                out.println(
                    "AutoShot baseline (dryRun=$dryRun): recorded=${result.recordedCount}, " +
                        "skippedExisting=${result.skippedExistingCount}, refusedVisualDiffs=${result.refusedVisualDiffCount}, " +
                        "errors=${result.errorCount}",
                )
            }
        }

        return if (result.errorCount > 0) EXIT_ERROR else EXIT_OK
    }

    private fun runFixVisibility(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        var reportPath = ""
        var outPath = ""
        var dryRun = false
        var format = "text"
        var quiet = false

        var i = 0
        while (i < args.size) {
            when (val flag = args[i]) {
                "--help", "-h" -> {
                    printFixVisibilityUsage(out)
                    return EXIT_OK
                }

                "--report" -> {
                    reportPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--out" -> {
                    outPath = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    i += 2
                }

                "--dry-run" -> {
                    dryRun = true
                    i++
                }

                "--format" -> {
                    val value = requireFlagValue(args, i, flag, err) ?: return EXIT_USAGE
                    if (value != "text" && value != "json") {
                        err.println("Error: Invalid --format '$value'. Expected 'text' or 'json'.")
                        return EXIT_USAGE
                    }
                    format = value
                    i += 2
                }

                "--quiet", "-q" -> {
                    quiet = true
                    i++
                }

                else -> {
                    err.println("Error: Unknown option '$flag'.")
                    printFixVisibilityUsage(err)
                    return EXIT_USAGE
                }
            }
        }

        if (reportPath.isEmpty()) {
            err.println("Error: --report is required.")
            printFixVisibilityUsage(err)
            return EXIT_USAGE
        }

        val reportFile = File(reportPath)
        if (!reportFile.isFile) {
            err.println("Error: Visibility report file does not exist: $reportPath")
            return EXIT_USAGE
        }

        val result = try {
            VisibilityFixer.fix(reportFile = reportFile, dryRun = dryRun)
        } catch (e: Exception) {
            err.println("Error: Failed to fix preview visibility: ${e.message}")
            return EXIT_ERROR
        }

        if (outPath.isNotEmpty()) {
            try {
                val outFile = File(outPath)
                outFile.parentFile?.mkdirs()
                outFile.writeText(result.toJson(pretty = true))
            } catch (e: Exception) {
                err.println("Error: Failed to write visibility fix report '$outPath': ${e.message}")
                return EXIT_ERROR
            }
        }

        if (!quiet) {
            if (format == "json") {
                out.println(result.toJson(pretty = true))
            } else {
                out.println(
                    "AutoShot fix-visibility (dryRun=$dryRun): fixed=${result.fixedCount}, " +
                        "alreadyVisible=${result.alreadyVisibleCount}, notFound=${result.notFoundCount}, " +
                        "modifiedFiles=${result.modifiedFiles.size}",
                )
            }
        }

        return EXIT_OK
    }

    private fun cleanStaleGeneratedFiles(outputDir: File, generatedFiles: List<File>): List<File> {
        if (!outputDir.exists()) return emptyList()
        val keepPaths = generatedFiles.map { it.canonicalPath }.toSet()
        val removed = mutableListOf<File>()
        outputDir.walkBottomUp().forEach { file ->
            if (file.isFile &&
                file.canonicalPath !in keepPaths &&
                Generator.isAutoShotGeneratedFile(file)
            ) {
                if (file.delete()) {
                    removed.add(file)
                }
            } else if (file.isDirectory && file != outputDir) {
                if (file.listFiles()?.isEmpty() == true) {
                    file.delete()
                }
            }
        }
        return removed
    }

    private fun writeVisibilityReportOverwrite(reportFile: File, violations: List<PrivateViolationEntry>) {
        reportFile.parentFile?.mkdirs()
        if (violations.isEmpty()) {
            reportFile.writeText("")
            return
        }
        val lines = violations
            .distinctBy { Triple(it.file, it.functionName, it.line) }
            .sortedWith(compareBy({ it.file }, { it.functionName }, { it.line ?: 0 }))
            .map { v ->
                if (v.line != null) "${v.file}|${v.functionName}|${v.line}" else "${v.file}|${v.functionName}"
            }
        reportFile.writeText(lines.joinToString("\n"))
    }

    private fun requireFlagValue(args: Array<String>, index: Int, flag: String, err: PrintStream): String? {
        val next = args.getOrNull(index + 1)
        if (next == null || next.startsWith("--")) {
            err.println("Error: Missing value for option '$flag'.")
            return null
        }
        return next
    }

    private fun parseMetadataFile(metadataFile: File): ParsedMetadataBundle {
        val functions = mutableListOf<ParsedMetadataFunction>()
        val privateViolations = mutableListOf<PrivateViolationEntry>()
        val ignoredPreviews = mutableListOf<IgnoredPreviewEntry>()
        val diagnostics = mutableListOf<Diagnostic>()
        var scannedFiles = 0

        if (!metadataFile.exists()) {
            return ParsedMetadataBundle(0, functions, privateViolations, ignoredPreviews, diagnostics)
        }

        val lines = metadataFile.readLines()
        var currentName = ""
        var currentPackage = ""
        var currentFile = ""
        var currentSourcePath = ""
        var currentLine = 1
        var currentIsPrivate = false
        var currentIsInternal = false
        val currentAnnos = mutableListOf<ParsedAnnotation>()
        var currentParam: PreviewParameterInfo? = null
        val currentImports = mutableListOf<String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            when {
                line.startsWith("SCANNED_FILES:") -> {
                    scannedFiles = line.removePrefix("SCANNED_FILES:").toIntOrNull() ?: 0
                }

                line.startsWith("FUNC:") -> {
                    currentName = line.removePrefix("FUNC:")
                    currentSourcePath = ""
                    currentLine = 1
                    currentAnnos.clear()
                    currentParam = null
                    currentImports.clear()
                    currentIsPrivate = false
                    currentIsInternal = false
                }

                line.startsWith("PACKAGE:") -> {
                    currentPackage = line.removePrefix("PACKAGE:")
                }

                line.startsWith("FILE:") -> {
                    currentFile = line.removePrefix("FILE:")
                }

                line.startsWith("SOURCE_PATH:") -> {
                    currentSourcePath = line.removePrefix("SOURCE_PATH:")
                }

                line.startsWith("LINE:") -> {
                    currentLine = line.removePrefix("LINE:").toIntOrNull() ?: 1
                }

                line.startsWith("PRIVATE:") -> {
                    currentIsPrivate = line.removePrefix("PRIVATE:").toBoolean()
                }

                line.startsWith("INTERNAL:") -> {
                    currentIsInternal = line.removePrefix("INTERNAL:").toBoolean()
                }

                line.startsWith("IMPORT:") -> {
                    val imp = line.removePrefix("IMPORT:")
                    if (imp.isNotEmpty()) {
                        currentImports.add(imp)
                    }
                }

                line.startsWith("ANNO:") -> {
                    val parts = line.removePrefix("ANNO:").split("|", limit = 2)
                    if (parts.size == 2) {
                        val qName = parts[0]
                        val fullText = parts[1]
                        val shortName = qName.split('.')
                            .dropWhile { it.firstOrNull()?.isUpperCase() != true }
                            .joinToString(".")
                            .ifEmpty { qName.substringAfterLast('.') }
                        val body = if (fullText.contains('(')) {
                            fullText.substringAfter('(').substringBeforeLast(')')
                        } else {
                            ""
                        }
                        currentAnnos.add(ParsedAnnotation(shortName, body, fullText))
                    }
                }

                line.startsWith("PARAM:") -> {
                    val parts = line.removePrefix("PARAM:").split("|", limit = 4)
                    if (parts.size >= 3) {
                        val pName = parts[0]
                        val pTypeRaw = parts[1]
                        val pAnnoText = parts[2]
                        val useNamedArg = parts.getOrNull(3)?.toBoolean() ?: false
                        val pTypeShortName = if (pTypeRaw.contains('<') || pTypeRaw.endsWith("?")) {
                            pTypeRaw
                        } else {
                            pTypeRaw.split('.')
                                .dropWhile { it.firstOrNull()?.isUpperCase() != true }
                                .joinToString(".")
                                .ifEmpty { pTypeRaw.substringAfterLast('.') }
                        }
                        currentParam = PreviewParameterInfo(pName, pTypeShortName, pAnnoText, useNamedArg)
                    }
                }

                line == "ENDFUNC" -> {
                    functions.add(
                        ParsedMetadataFunction(
                            sourceFileName = currentFile,
                            info = PreviewFunctionInfo(
                                name = currentName,
                                packageName = currentPackage,
                                filePath = currentSourcePath.ifEmpty { currentFile },
                                isPrivate = currentIsPrivate,
                                isInternal = currentIsInternal,
                                previewAnnotations = currentAnnos.toList(),
                                previewParameter = currentParam,
                                line = currentLine,
                            ),
                            imports = currentImports.toList(),
                        ),
                    )
                }

                line.startsWith("PRIVATE_VIOLATION:") -> {
                    val parts = line.removePrefix("PRIVATE_VIOLATION:").split("|", limit = 4)
                    if (parts.size >= 3) {
                        privateViolations.add(
                            PrivateViolationEntry(
                                file = parts[0],
                                packageName = parts[1],
                                functionName = parts[2],
                                line = parts.getOrNull(3)?.toIntOrNull(),
                            ),
                        )
                    }
                }

                line.startsWith("IGNORED:") -> {
                    val parts = line.removePrefix("IGNORED:").split("|", limit = 4)
                    if (parts.size >= 3) {
                        ignoredPreviews.add(
                            IgnoredPreviewEntry(
                                file = parts[0],
                                packageName = parts[1],
                                functionName = parts[2],
                                line = parts.getOrNull(3)?.toIntOrNull(),
                            ),
                        )
                    }
                }

                line.startsWith("DIAG:") -> {
                    val parts = line.removePrefix("DIAG:").split("|", limit = 5)
                    if (parts.size == 5) {
                        val sev = runCatching { DiagnosticSeverity.valueOf(parts[0]) }
                            .getOrDefault(DiagnosticSeverity.WARNING)
                        diagnostics.add(
                            Diagnostic(
                                severity = sev,
                                code = parts[1],
                                file = parts[2].takeIf { it.isNotEmpty() },
                                line = parts[3].toIntOrNull(),
                                message = parts[4],
                            ),
                        )
                    }
                }
            }
        }
        return ParsedMetadataBundle(scannedFiles, functions, privateViolations, ignoredPreviews, diagnostics)
    }

    private fun findKtFiles(path: String): List<File> {
        val file = File(path)
        if (!file.exists()) return emptyList()
        if (file.isFile) {
            return if (file.name.endsWith(".kt")) listOf(file) else emptyList()
        }
        val result = mutableListOf<File>()
        file.walkTopDown().forEach {
            if (it.isFile && it.name.endsWith(".kt")) {
                result.add(it)
            }
        }
        return result
    }

    private fun printUsage(stream: PrintStream) {
        stream.println(
            """
            AutoShot CLI (${VersionInfo.version})

            Usage:
              autoshot [generate] [--sources <paths> | --metadata <file>] --output <dir> [options]
              autoshot report --results-dir <dir> [options]
              autoshot baseline --report <report.json> --record-missing [options]
              autoshot fix-visibility --report <report-file> [options]
              autoshot --help | --version

            Exit codes:
              0  Success
              2  Usage / invalid arguments / missing input path
              3  Read, parse, generation, or I/O error
              4  Policy violation (private previews with --fail-on-private-previews / --strict)
              5  Screenshot test failures (report --fail-on-failure)

            Run 'autoshot <subcommand> --help' for subcommand options.
            """.trimIndent(),
        )
    }

    private fun printGenerateUsage(stream: PrintStream) {
        stream.println(
            """
            Usage: autoshot [generate] (--sources <comma-separated-paths> | --metadata <metadata-file>) --output <output-dir> [options]

            Options:
              --sources <paths>            Comma-separated Kotlin source files/directories (Standalone mode)
              --metadata <file>            Path to KSP autoshot_metadata.txt (Metadata mode)
              --output <dir>               Output directory for generated *ScreenshotTest.kt wrappers
              --custom-annotations <list>  Comma-separated custom preview annotation FQNs (Standalone mode)
              --visibility-report <file>   Output path for private preview report (overwritten cleanly)
              --report <file>              Output path for structured JSON generation report
              --format <text|json>         Stdout summary format (default: text)
              --clean                      Remove stale AutoShot-generated wrappers in --output
              --fail-on-private-previews   Exit with code 4 when private previews are detected
              --strict                     Enable strict checking (fails on errors and private previews)
              --quiet, -q                  Suppress non-error stdout output
            """.trimIndent(),
        )
    }

    private fun printReportUsage(stream: PrintStream) {
        stream.println(
            """
            Usage: autoshot report --results-dir <dir> [options]

            Options:
              --results-dir <dir>          AGP screenshot test results directory containing TEST-*.xml
              --generation-report <file>   Optional generation_report.json to merge coverage stats
              --project-root <dir>         Gradle root project directory for resolving AGP relative image paths
              --json-out <file>            Output path for unified report.json
              --md-out <file>              Output path for Markdown report.md
              --html-out <file>            Output path for standalone HTML report.html
              --embed-images <all|failures|none>  PNG base64 embedding in HTML report (default: all)
              --module <name>              Module label for report headers
              --variant <name>             Variant label for report headers
              --format <text|json>         Stdout format (default: text)
              --fail-on-failure            Exit with code 5 if overallStatus is not PASS
              --quiet, -q                  Suppress non-error stdout output
            """.trimIndent(),
        )
    }

    private fun printBaselineUsage(stream: PrintStream) {
        stream.println(
            """
            Usage: autoshot baseline --report <report.json> --record-missing [options]

            Options:
              --report <file>              Path to report.json produced by 'autoshot report'
              --record-missing             Copy rendered previews ONLY for MISSING_BASELINE entries
              --project-root <dir>         Gradle root project directory for resolving relative paths
              --dry-run                    Preview actions without writing reference files
              --out <file>                 Output path for baseline_report.json
              --format <text|json>         Stdout format (default: text)
              --quiet, -q                  Suppress non-error stdout output
            """.trimIndent(),
        )
    }

    private fun printFixVisibilityUsage(stream: PrintStream) {
        stream.println(
            """
            Usage: autoshot fix-visibility --report <visibility_report.txt|generation_report.json> [options]

            Options:
              --report <file>              Path to visibility_report.txt or generation_report.json
              --dry-run                    Preview visibility changes without modifying source files
              --out <file>                 Output path for visibility_fix_report.json
              --format <text|json>         Stdout format (default: text)
              --quiet, -q                  Suppress non-error stdout output
            """.trimIndent(),
        )
    }

    private data class ParsedMetadataFunction(
        val sourceFileName: String,
        val info: PreviewFunctionInfo,
        val imports: List<String>,
    )

    private data class ParsedMetadataBundle(
        val scannedFiles: Int,
        val functions: List<ParsedMetadataFunction>,
        val privateViolations: List<PrivateViolationEntry>,
        val ignoredPreviews: List<IgnoredPreviewEntry>,
        val diagnostics: List<Diagnostic>,
    )
}
