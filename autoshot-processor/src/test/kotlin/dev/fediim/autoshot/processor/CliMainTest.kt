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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

class CliMainTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun runCaptured(vararg args: String): Triple<Int, String, String> {
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val code = CliMain.runCli(
            args = arrayOf(*args),
            out = PrintStream(outBuf, true, "UTF-8"),
            err = PrintStream(errBuf, true, "UTF-8"),
        )
        return Triple(code, outBuf.toString("UTF-8"), errBuf.toString("UTF-8"))
    }

    @Test
    fun `help and version return exit code 0`() {
        val (helpCode, helpOut, _) = runCaptured("--help")
        assertEquals(CliMain.EXIT_OK, helpCode)
        assertTrue(helpOut.contains("Usage:"))
        assertTrue(helpOut.contains("autoshot report"))

        val (verCode, verOut, _) = runCaptured("--version")
        assertEquals(CliMain.EXIT_OK, verCode)
        assertTrue(verOut.startsWith("autoshot "))
    }

    @Test
    fun `invalid arguments and missing paths return exit code 2`() {
        assertEquals(CliMain.EXIT_USAGE, runCaptured().first)
        assertEquals(CliMain.EXIT_USAGE, runCaptured("unknown-cmd").first)
        assertEquals(CliMain.EXIT_USAGE, runCaptured("--unknown-flag").first)
        assertEquals(CliMain.EXIT_USAGE, runCaptured("--sources").first)
        assertEquals(
            CliMain.EXIT_USAGE,
            runCaptured("--sources", "/does/not/exist", "--output", tempFolder.newFolder("o1").absolutePath).first,
        )
        assertEquals(
            CliMain.EXIT_USAGE,
            runCaptured("--metadata", "/does/not/exist.txt", "--output", tempFolder.newFolder("o2").absolutePath).first,
        )

        val src = tempFolder.newFolder("src-conflict")
        val meta = tempFolder.newFile("meta-conflict.txt")
        val out = tempFolder.newFolder("o3")
        assertEquals(
            CliMain.EXIT_USAGE,
            runCaptured("--sources", src.absolutePath, "--metadata", meta.absolutePath, "--output", out.absolutePath).first,
        )
    }

    @Test
    fun `fail-on-private-previews returns exit code 4 and overwrites stale visibility report`() {
        val srcDir = tempFolder.newFolder("src-priv")
        val outDir = tempFolder.newFolder("out-priv")
        val visReport = File(tempFolder.root, "visibility_report.txt")
        val genReport = File(tempFolder.root, "generation_report.json")
        visReport.writeText("/stale/File.kt|OldPrivatePreview")

        val ktFile = File(srcDir, "Card.kt")
        ktFile.writeText(
            """
            package com.example.card
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview

            @Preview
            @Composable
            private fun PrivateCardPreview() {}

            @Preview
            @Composable
            fun PublicCardPreview() {}
            """.trimIndent(),
        )

        val (code, stdout, _) = runCaptured(
            "generate",
            "--sources",
            srcDir.absolutePath,
            "--output",
            outDir.absolutePath,
            "--visibility-report",
            visReport.absolutePath,
            "--report",
            genReport.absolutePath,
            "--format",
            "json",
            "--fail-on-private-previews",
        )

        assertEquals(CliMain.EXIT_POLICY_VIOLATION, code)
        assertTrue(stdout.contains("\"status\": \"policy_violation\""))
        assertTrue(genReport.exists())
        val parsedReport = GenerationReport.fromJsonFile(genReport)
        assertEquals(1, parsedReport.counts.privateViolations)
        assertEquals(1, parsedReport.counts.generatedWrappers)

        // Stale entry from prior run must have been overwritten, not merged
        val visContent = visReport.readText()
        assertFalse(visContent.contains("OldPrivatePreview"))
        assertTrue(visContent.contains("PrivateCardPreview"))

        // After making preview internal, re-running clears visibility report and exits 0
        ktFile.writeText(ktFile.readText().replace("private fun", "internal fun"))
        val (code2, _, _) = runCaptured(
            "generate",
            "--sources",
            srcDir.absolutePath,
            "--output",
            outDir.absolutePath,
            "--visibility-report",
            visReport.absolutePath,
            "--fail-on-private-previews",
        )
        assertEquals(CliMain.EXIT_OK, code2)
        assertEquals("", visReport.readText())
    }

    @Test
    fun `clean removes stale AutoShot wrappers while preserving handwritten files`() {
        val srcDir = tempFolder.newFolder("src-clean")
        val outDir = tempFolder.newFolder("out-clean")
        val reportFile = File(tempFolder.root, "clean_report.json")

        val fileA = File(srcDir, "A.kt")
        fileA.writeText(
            """
            package com.example
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview

            @Preview
            @Composable
            fun PreviewA() {}
            """.trimIndent(),
        )
        val fileB = File(srcDir, "B.kt")
        fileB.writeText(
            """
            package com.example
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview

            @Preview
            @Composable
            fun PreviewB() {}
            """.trimIndent(),
        )

        // Handwritten test without AutoShot marker
        val manualFile = File(outDir, "com/example/ManualScreenshotTest.kt")
        manualFile.parentFile.mkdirs()
        manualFile.writeText("package com.example\n// Handwritten test\nfun ManualTest() {}\n")

        assertEquals(
            CliMain.EXIT_OK,
            runCaptured("--sources", srcDir.absolutePath, "--output", outDir.absolutePath, "--clean").first,
        )
        assertTrue(File(outDir, "com/example/AScreenshotTest.kt").exists())
        assertTrue(File(outDir, "com/example/BScreenshotTest.kt").exists())
        assertTrue(manualFile.exists())

        // Delete B.kt and re-run with --clean
        assertTrue(fileB.delete())
        val (code2, _, _) = runCaptured(
            "--sources",
            srcDir.absolutePath,
            "--output",
            outDir.absolutePath,
            "--clean",
            "--report",
            reportFile.absolutePath,
        )
        assertEquals(CliMain.EXIT_OK, code2)
        assertTrue(File(outDir, "com/example/AScreenshotTest.kt").exists())
        assertFalse(File(outDir, "com/example/BScreenshotTest.kt").exists())
        assertTrue(manualFile.exists())

        val report = GenerationReport.fromJsonFile(reportFile)
        assertEquals(1, report.counts.staleFilesRemoved)
    }

    @Test
    fun `metadata mode avoids same-filename cross-package collisions and propagates violations`() {
        val outDir = tempFolder.newFolder("out-meta")
        val metaFile = tempFolder.newFile("autoshot_metadata.txt")
        val visReport = File(tempFolder.root, "meta_vis.txt")
        val genReport = File(tempFolder.root, "meta_gen.json")

        metaFile.writeText(
            """
            # AUTOSHOT_METADATA_V2
            SCANNED_FILES:2
            FUNC:PreviewA
            PACKAGE:com.example.a
            FILE:Previews
            SOURCE_PATH:/src/a/Previews.kt
            LINE:5
            PRIVATE:false
            INTERNAL:false
            IMPORT:androidx.compose.ui.tooling.preview.Preview
            ANNO:androidx.compose.ui.tooling.preview.Preview|@Preview
            ENDFUNC
            FUNC:PreviewB
            PACKAGE:com.example.b
            FILE:Previews
            SOURCE_PATH:/src/b/Previews.kt
            LINE:8
            PRIVATE:false
            INTERNAL:true
            IMPORT:androidx.compose.ui.tooling.preview.Preview
            ANNO:androidx.compose.ui.tooling.preview.Preview|@Preview
            ENDFUNC
            PRIVATE_VIOLATION:/src/b/Previews.kt|com.example.b|SecretPreview|15
            IGNORED:/src/a/Previews.kt|com.example.a|SkippedPreview|20
            """.trimIndent(),
        )

        val (code, _, _) = runCaptured(
            "--metadata",
            metaFile.absolutePath,
            "--output",
            outDir.absolutePath,
            "--visibility-report",
            visReport.absolutePath,
            "--report",
            genReport.absolutePath,
            "--fail-on-private-previews",
        )

        assertEquals(CliMain.EXIT_POLICY_VIOLATION, code)
        val genA = File(outDir, "com/example/a/PreviewsScreenshotTest.kt")
        val genB = File(outDir, "com/example/b/PreviewsScreenshotTest.kt")
        assertTrue(genA.exists())
        assertTrue(genB.exists())
        assertTrue(genA.readText().contains("package com.example.a"))
        assertTrue(genA.readText().contains("fun TestPreviewA()"))
        assertFalse(genA.readText().contains("TestPreviewB"))
        assertTrue(genB.readText().contains("package com.example.b"))
        assertTrue(genB.readText().contains("internal fun TestPreviewB()"))

        assertTrue(visReport.readText().contains("/src/b/Previews.kt|SecretPreview|15"))
        val report = GenerationReport.fromJsonFile(genReport)
        assertEquals(1, report.counts.privateViolations)
        assertEquals(1, report.counts.ignoredPreviews)
        assertEquals(2, report.counts.generatedFiles)
    }
}
