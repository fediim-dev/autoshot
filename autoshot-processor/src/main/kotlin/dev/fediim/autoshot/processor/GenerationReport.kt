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

enum class DiagnosticSeverity {
    INFO,
    WARNING,
    ERROR,
}

data class Diagnostic(
    val severity: DiagnosticSeverity,
    val code: String,
    val file: String?,
    val line: Int?,
    val message: String,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "severity" to severity.name,
        "code" to code,
        "file" to file,
        "line" to line,
        "message" to message,
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): Diagnostic = Diagnostic(
            severity = runCatching {
                DiagnosticSeverity.valueOf(map["severity"]?.toString() ?: "WARNING")
            }.getOrDefault(DiagnosticSeverity.WARNING),
            code = map["code"]?.toString().orEmpty(),
            file = map["file"]?.toString(),
            line = (map["line"] as? Number)?.toInt(),
            message = map["message"]?.toString().orEmpty(),
        )
    }
}

data class IgnoredPreviewEntry(
    val file: String,
    val packageName: String,
    val functionName: String,
    val line: Int? = null,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "file" to file,
        "packageName" to packageName,
        "functionName" to functionName,
        "line" to line,
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): IgnoredPreviewEntry = IgnoredPreviewEntry(
            file = map["file"]?.toString().orEmpty(),
            packageName = map["packageName"]?.toString().orEmpty(),
            functionName = map["functionName"]?.toString().orEmpty(),
            line = (map["line"] as? Number)?.toInt(),
        )
    }
}

data class PrivateViolationEntry(
    val file: String,
    val packageName: String,
    val functionName: String,
    val line: Int? = null,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "file" to file,
        "packageName" to packageName,
        "functionName" to functionName,
        "line" to line,
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): PrivateViolationEntry = PrivateViolationEntry(
            file = map["file"]?.toString().orEmpty(),
            packageName = map["packageName"]?.toString().orEmpty(),
            functionName = map["functionName"]?.toString().orEmpty(),
            line = (map["line"] as? Number)?.toInt(),
        )
    }
}

data class GenerationCounts(
    val scannedFiles: Int,
    val discoveredPreviews: Int,
    val generatedWrappers: Int,
    val generatedFiles: Int,
    val staleFilesRemoved: Int,
    val ignoredPreviews: Int,
    val privateViolations: Int,
    val errorDiagnostics: Int,
    val warningDiagnostics: Int,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "scannedFiles" to scannedFiles,
        "discoveredPreviews" to discoveredPreviews,
        "generatedWrappers" to generatedWrappers,
        "generatedFiles" to generatedFiles,
        "staleFilesRemoved" to staleFilesRemoved,
        "ignoredPreviews" to ignoredPreviews,
        "privateViolations" to privateViolations,
        "errorDiagnostics" to errorDiagnostics,
        "warningDiagnostics" to warningDiagnostics,
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): GenerationCounts = GenerationCounts(
            scannedFiles = (map["scannedFiles"] as? Number)?.toInt() ?: 0,
            discoveredPreviews = (map["discoveredPreviews"] as? Number)?.toInt() ?: 0,
            generatedWrappers = (map["generatedWrappers"] as? Number)?.toInt() ?: 0,
            generatedFiles = (map["generatedFiles"] as? Number)?.toInt() ?: 0,
            staleFilesRemoved = (map["staleFilesRemoved"] as? Number)?.toInt() ?: 0,
            ignoredPreviews = (map["ignoredPreviews"] as? Number)?.toInt() ?: 0,
            privateViolations = (map["privateViolations"] as? Number)?.toInt() ?: 0,
            errorDiagnostics = (map["errorDiagnostics"] as? Number)?.toInt() ?: 0,
            warningDiagnostics = (map["warningDiagnostics"] as? Number)?.toInt() ?: 0,
        )
    }
}

data class GenerationReport(
    val schemaVersion: String = SCHEMA_VERSION,
    val toolVersion: String = VersionInfo.version,
    val mode: String,
    val status: String,
    val exitCode: Int,
    val outputDir: String,
    val counts: GenerationCounts,
    val generatedFiles: List<String>,
    val staleFilesRemoved: List<String>,
    val ignoredPreviews: List<IgnoredPreviewEntry>,
    val privateViolations: List<PrivateViolationEntry>,
    val diagnostics: List<Diagnostic>,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "schemaVersion" to schemaVersion,
        "toolVersion" to toolVersion,
        "mode" to mode,
        "status" to status,
        "exitCode" to exitCode,
        "outputDir" to outputDir,
        "counts" to counts.toJsonMap(),
        "generatedFiles" to generatedFiles,
        "staleFilesRemoved" to staleFilesRemoved,
        "ignoredPreviews" to ignoredPreviews.map { it.toJsonMap() },
        "privateViolations" to privateViolations.map { it.toJsonMap() },
        "diagnostics" to diagnostics.map { it.toJsonMap() },
    )

    fun toJson(pretty: Boolean = true): String = JsonCodec.stringify(toJsonMap(), pretty)

    companion object {
        const val SCHEMA_VERSION: String = "1.0"

        @Suppress("UNCHECKED_CAST")
        fun fromJsonFile(file: File): GenerationReport {
            val root = JsonCodec.parseObject(file.readText())
            val countsMap = root["counts"] as? Map<String, Any?> ?: emptyMap()
            val genFiles = (root["generatedFiles"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
            val staleFiles = (root["staleFilesRemoved"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
            val ignored = (root["ignoredPreviews"] as? List<*>)
                ?.mapNotNull { it as? Map<String, Any?> }
                ?.map { IgnoredPreviewEntry.fromJsonMap(it) }
                ?: emptyList()
            val privates = (root["privateViolations"] as? List<*>)
                ?.mapNotNull { it as? Map<String, Any?> }
                ?.map { PrivateViolationEntry.fromJsonMap(it) }
                ?: emptyList()
            val diags = (root["diagnostics"] as? List<*>)
                ?.mapNotNull { it as? Map<String, Any?> }
                ?.map { Diagnostic.fromJsonMap(it) }
                ?: emptyList()

            return GenerationReport(
                schemaVersion = root["schemaVersion"]?.toString() ?: SCHEMA_VERSION,
                toolVersion = root["toolVersion"]?.toString() ?: VersionInfo.FALLBACK_VERSION,
                mode = root["mode"]?.toString().orEmpty(),
                status = root["status"]?.toString().orEmpty(),
                exitCode = (root["exitCode"] as? Number)?.toInt() ?: 0,
                outputDir = root["outputDir"]?.toString().orEmpty(),
                counts = GenerationCounts.fromJsonMap(countsMap),
                generatedFiles = genFiles,
                staleFilesRemoved = staleFiles,
                ignoredPreviews = ignored,
                privateViolations = privates,
                diagnostics = diags,
            )
        }
    }
}
