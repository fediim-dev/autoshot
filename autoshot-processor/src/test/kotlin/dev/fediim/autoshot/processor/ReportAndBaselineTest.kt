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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

class ReportAndBaselineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // Minimal valid 1x1 PNG header bytes for embedding/copy tests
    private val samplePngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    )

    @Test
    fun `aggregates AGP JUnit XML into JSON, Markdown, and self-contained HTML reports`() {
        val projectRoot = tempFolder.newFolder("proj")
        val resultsDir = File(projectRoot, "app/build/intermediates/debug/testDebugScreenshotTestDefaultTestSuite/results")
        resultsDir.mkdirs()

        val passRef = File(projectRoot, "app/src/screenshotTestDefaultDebug/reference/Pass_0.png").apply {
            parentFile.mkdirs()
            writeBytes(samplePngBytes)
        }
        val passNew = File(resultsDir, "rendered/Pass_0.png").apply {
            parentFile.mkdirs()
            writeBytes(samplePngBytes)
        }

        val diffRef = File(projectRoot, "app/src/screenshotTestDefaultDebug/reference/Diff_0.png").apply {
            parentFile.mkdirs()
            writeBytes(samplePngBytes + byteArrayOf(1))
        }
        val diffNew = File(resultsDir, "rendered/Diff_0.png").apply {
            parentFile.mkdirs()
            writeBytes(samplePngBytes + byteArrayOf(2))
        }
        val diffImg = File(resultsDir, "diffs/Diff_0.png").apply {
            parentFile.mkdirs()
            writeBytes(samplePngBytes + byteArrayOf(3))
        }

        val missingRefRel = "app/src/screenshotTestDefaultDebug/reference/NewPreview_0.png"
        val missingNew = File(resultsDir, "rendered/NewPreview_0.png").apply {
            parentFile.mkdirs()
            writeBytes(samplePngBytes + byteArrayOf(4))
        }

        File(resultsDir, "TEST-com.example.SampleScreenshotTestKt.xml").writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <testsuite name="com.example.SampleScreenshotTestKt" tests="4" skipped="0" failures="2" errors="1" time="1.25">
              <testcase name="TestPass_0" classname="com.example.SampleScreenshotTestKt" time="0.10">
                <properties>
                  <property name="PreviewScreenshot.diffPercent" value="0.0"/>
                  <property name="PreviewScreenshot.previewName" value="Pass"/>
                  <property name="PreviewScreenshot.methodName" value="TestPass"/>
                  <property name="PreviewScreenshot.refImagePath" value="${passRef.relativeTo(projectRoot).path}"/>
                  <property name="PreviewScreenshot.newImagePath" value="${passNew.relativeTo(projectRoot).path}"/>
                </properties>
              </testcase>
              <testcase name="TestDiff_0" classname="com.example.SampleScreenshotTestKt" time="0.30">
                <properties>
                  <property name="PreviewScreenshot.diffPercent" value="0.0425"/>
                  <property name="PreviewScreenshot.previewName" value="Diff"/>
                  <property name="PreviewScreenshot.methodName" value="TestDiff"/>
                  <property name="PreviewScreenshot.refImagePath" value="${diffRef.relativeTo(projectRoot).path}"/>
                  <property name="PreviewScreenshot.newImagePath" value="${diffNew.relativeTo(projectRoot).path}"/>
                  <property name="PreviewScreenshot.diffImagePath" value="${diffImg.relativeTo(projectRoot).path}"/>
                </properties>
                <failure type="com.android.tools.screenshot.ImageComparisonAssertionError" message="Image comparison failed &lt;script&gt;alert(1)&lt;/script&gt;">diff exceeded threshold</failure>
              </testcase>
              <testcase name="TestMissing_0" classname="com.example.SampleScreenshotTestKt" time="0.20">
                <properties>
                  <property name="PreviewScreenshot.previewName" value="NewPreview"/>
                  <property name="PreviewScreenshot.methodName" value="TestMissing"/>
                  <property name="PreviewScreenshot.refImagePath" value="$missingRefRel"/>
                  <property name="PreviewScreenshot.newImagePath" value="${missingNew.relativeTo(projectRoot).path}"/>
                </properties>
                <failure type="com.android.tools.screenshot.ScreenshotImageNotFoundException" message="Reference image missing"/>
              </testcase>
              <testcase name="TestRenderBoom_0" classname="com.example.SampleScreenshotTestKt" time="0.65">
                <properties>
                  <property name="PreviewScreenshot.methodName" value="TestRenderBoom"/>
                </properties>
                <error type="com.android.tools.screenshot.ScreenshotRenderException" message="Screenshot rendering failed: NPE">Screenshot rendering failed: NPE
                Render Problems:
                - View layout failed
                java.lang.NullPointerException: boom
                    at com.example.Sample.Render(Sample.kt:12)
                    at com.example.Sample.Main(Sample.kt:42)</error>
              </testcase>
            </testsuite>
            """.trimIndent(),
        )

        val genReportFile = File(projectRoot, "generation_report.json")
        genReportFile.writeText(
            GenerationReport(
                mode = "ksp",
                status = "success",
                exitCode = 0,
                outputDir = "build/generated",
                counts = GenerationCounts(3, 5, 4, 1, 0, 1, 0, 0, 0),
                generatedFiles = listOf("SampleScreenshotTest.kt"),
                staleFilesRemoved = emptyList(),
                ignoredPreviews = listOf(IgnoredPreviewEntry("Sample.kt", "com.example", "IgnoredPreview", 12)),
                privateViolations = emptyList(),
                diagnostics = emptyList(),
            ).toJson(),
        )

        val jsonOut = File(projectRoot, "reports/report.json")
        val mdOut = File(projectRoot, "reports/report.md")
        val htmlOut = File(projectRoot, "reports/report.html")

        val exitCode = CliMain.runCli(
            args = arrayOf(
                "report",
                "--results-dir",
                resultsDir.absolutePath,
                "--generation-report",
                genReportFile.absolutePath,
                "--project-root",
                projectRoot.absolutePath,
                "--json-out",
                jsonOut.absolutePath,
                "--md-out",
                mdOut.absolutePath,
                "--html-out",
                htmlOut.absolutePath,
                "--module",
                ":app",
                "--variant",
                "debug",
                "--fail-on-failure",
            ),
            out = PrintStream(ByteArrayOutputStream()),
            err = PrintStream(ByteArrayOutputStream()),
        )

        assertEquals(CliMain.EXIT_TEST_FAILURE, exitCode)
        assertTrue(jsonOut.exists())
        assertTrue(mdOut.exists())
        assertTrue(htmlOut.exists())

        val parsed = ScreenshotRunReport.fromJsonFile(jsonOut)
        assertEquals("ERROR", parsed.overallStatus)
        assertEquals("FIX_RENDER_ERRORS", parsed.recommendedAction)
        assertEquals(4, parsed.summary.totalTests)
        assertEquals(1, parsed.summary.passed)
        assertEquals(1, parsed.summary.visualDiffs)
        assertEquals(1, parsed.summary.missingBaselines)
        assertEquals(1, parsed.summary.renderErrors)

        val md = mdOut.readText()
        assertTrue(md.contains("## Visual Regressions (1)"))
        assertTrue(md.contains("## Missing Baselines (1)"))
        assertTrue(md.contains("## Render & Execution Errors (1)"))
        assertTrue(md.contains("<details>"))
        assertTrue(md.contains("Show full error details (6 lines)"))
        assertTrue(md.contains("IgnoredPreview"))

        val html = htmlOut.readText()
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("data:image/png;base64,"))
        assertTrue(html.contains("data-filter=\"VISUAL_DIFF\""))
        assertTrue(html.contains("<div class=\"error-summary\">Screenshot rendering failed: NPE</div>"))
        assertTrue(html.contains("<details class=\"error-details\">"))
        assertTrue(html.contains("Show full error details (6 lines)"))
        assertFalse(html.contains("<details class=\"error-details\" open>"))
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))

        // Baseline manager must record ONLY missing baseline and refuse VISUAL_DIFF
        val baselineOut = File(projectRoot, "reports/baseline_report.json")
        val baseExit = CliMain.runCli(
            args = arrayOf(
                "baseline",
                "--report",
                jsonOut.absolutePath,
                "--record-missing",
                "--project-root",
                projectRoot.absolutePath,
                "--out",
                baselineOut.absolutePath,
            ),
            out = PrintStream(ByteArrayOutputStream()),
            err = PrintStream(ByteArrayOutputStream()),
        )
        assertEquals(CliMain.EXIT_OK, baseExit)
        val createdRef = File(projectRoot, missingRefRel)
        assertTrue(createdRef.isFile)
        assertArrayEquals(missingNew.readBytes(), createdRef.readBytes())
        // Existing visual diff baseline MUST remain untouched
        assertArrayEquals(samplePngBytes + byteArrayOf(1), diffRef.readBytes())
        val baseReportJson = baselineOut.readText()
        assertTrue(baseReportJson.contains("\"recordedCount\": 1"))
        assertTrue(baseReportJson.contains("\"refusedVisualDiffCount\": 1"))
    }
}
