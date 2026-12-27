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

data class BaselineRecordEntry(
    val testId: String,
    val status: String,
    val sourcePath: String?,
    val targetReferencePath: String?,
    val detail: String,
) {
    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "testId" to testId,
        "status" to status,
        "sourcePath" to sourcePath,
        "targetReferencePath" to targetReferencePath,
        "detail" to detail,
    )
}

data class BaselineOperationReport(
    val schemaVersion: String = "1.0",
    val toolVersion: String = VersionInfo.version,
    val dryRun: Boolean,
    val recordedCount: Int,
    val skippedExistingCount: Int,
    val refusedVisualDiffCount: Int,
    val errorCount: Int,
    val entries: List<BaselineRecordEntry>,
) {
    fun toJson(pretty: Boolean = true): String = JsonCodec.stringify(
        linkedMapOf(
            "schemaVersion" to schemaVersion,
            "toolVersion" to toolVersion,
            "dryRun" to dryRun,
            "recordedCount" to recordedCount,
            "skippedExistingCount" to skippedExistingCount,
            "refusedVisualDiffCount" to refusedVisualDiffCount,
            "errorCount" to errorCount,
            "entries" to entries.map { it.toJsonMap() },
        ),
        pretty,
    )
}

/**
 * Safely promotes ONLY missing reference baselines (`MISSING_BASELINE`) from rendered outputs.
 * Existing baselines (`VISUAL_DIFF` regressions) are strictly refused so autonomous agents cannot
 * silently overwrite visual regressions.
 */
object BaselineManager {

    fun recordMissingBaselines(
        reportFile: File,
        projectRoot: File? = null,
        dryRun: Boolean = false,
    ): BaselineOperationReport {
        val runReport = ScreenshotRunReport.fromJsonFile(reportFile)
        val entries = mutableListOf<BaselineRecordEntry>()
        var recorded = 0
        var skippedExisting = 0
        var refusedVisualDiff = 0
        var errors = 0

        for (tc in runReport.tests) {
            when (tc.status) {
                ScreenshotTestStatus.VISUAL_DIFF -> {
                    refusedVisualDiff++
                    entries.add(
                        BaselineRecordEntry(
                            testId = tc.id,
                            status = "REFUSED_VISUAL_DIFF",
                            sourcePath = tc.newImagePath,
                            targetReferencePath = tc.refImagePath,
                            detail = "Refused to overwrite existing reference baseline for visual regression.",
                        ),
                    )
                }

                ScreenshotTestStatus.MISSING_BASELINE -> {
                    val rawRef = tc.refImagePath
                    val rawNew = tc.newImagePath
                    if (rawRef.isNullOrBlank() || rawNew.isNullOrBlank()) {
                        errors++
                        entries.add(
                            BaselineRecordEntry(
                                testId = tc.id,
                                status = "ERROR",
                                sourcePath = rawNew,
                                targetReferencePath = rawRef,
                                detail = "Missing refImagePath or newImagePath in report entry.",
                            ),
                        )
                        continue
                    }

                    val refFile = ScreenshotReportAggregator.resolvePath(rawRef, projectRoot)
                    val newFile = ScreenshotReportAggregator.resolvePath(rawNew, projectRoot)

                    if (refFile.exists()) {
                        skippedExisting++
                        entries.add(
                            BaselineRecordEntry(
                                testId = tc.id,
                                status = "SKIPPED_EXISTS",
                                sourcePath = newFile.path,
                                targetReferencePath = refFile.path,
                                detail = "Reference baseline already exists; refusing to overwrite.",
                            ),
                        )
                        continue
                    }

                    if (!newFile.isFile) {
                        errors++
                        entries.add(
                            BaselineRecordEntry(
                                testId = tc.id,
                                status = "ERROR",
                                sourcePath = newFile.path,
                                targetReferencePath = refFile.path,
                                detail = "Rendered preview image does not exist on disk.",
                            ),
                        )
                        continue
                    }

                    if (dryRun) {
                        recorded++
                        entries.add(
                            BaselineRecordEntry(
                                testId = tc.id,
                                status = "WOULD_RECORD",
                                sourcePath = newFile.path,
                                targetReferencePath = refFile.path,
                                detail = "Would copy rendered preview to new baseline path.",
                            ),
                        )
                    } else {
                        try {
                            refFile.parentFile?.mkdirs()
                            newFile.copyTo(refFile, overwrite = false)
                            recorded++
                            entries.add(
                                BaselineRecordEntry(
                                    testId = tc.id,
                                    status = "RECORDED",
                                    sourcePath = newFile.path,
                                    targetReferencePath = refFile.path,
                                    detail = "Recorded new reference baseline.",
                                ),
                            )
                        } catch (e: Exception) {
                            errors++
                            entries.add(
                                BaselineRecordEntry(
                                    testId = tc.id,
                                    status = "ERROR",
                                    sourcePath = newFile.path,
                                    targetReferencePath = refFile.path,
                                    detail = "Failed to copy baseline: ${e.message}",
                                ),
                            )
                        }
                    }
                }

                else -> Unit
            }
        }

        return BaselineOperationReport(
            dryRun = dryRun,
            recordedCount = recorded,
            skippedExistingCount = skippedExisting,
            refusedVisualDiffCount = refusedVisualDiff,
            errorCount = errors,
            entries = entries,
        )
    }
}
