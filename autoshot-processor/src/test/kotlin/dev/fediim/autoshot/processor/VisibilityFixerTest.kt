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
import java.io.File

class VisibilityFixerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `safely fixes private previews without corrupting comments, strings, or prefix-similar names`() {
        val ktFile = tempFolder.newFile("Buttons.kt")
        val original = """
            package com.example.ui

            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview

            // private fun ButtonPreview() should remain untouched
            private const val DOC = "private fun ButtonPreview()"

            private fun ButtonPreviewHelper() {}

            @Preview
            @Composable
            private fun ButtonPreviewExtra() {}

            @Preview
            @Composable
            private fun ButtonPreview() {}

            private @Preview @Composable fun ReorderedPrivatePreview() {}
        """.trimIndent()
        ktFile.writeText(original)

        val reportFile = tempFolder.newFile("visibility_report.txt")
        reportFile.writeText(
            """
            ${ktFile.absolutePath}|ButtonPreview
            ${ktFile.absolutePath}|ReorderedPrivatePreview
            ${ktFile.absolutePath}|DoesNotExist
            """.trimIndent(),
        )

        // Dry run should not modify file
        val dryResult = VisibilityFixer.fix(reportFile, dryRun = true)
        assertEquals(2, dryResult.fixedCount)
        assertEquals(1, dryResult.notFoundCount)
        assertEquals(original, ktFile.readText())

        // Real run updates only targeted @Composable functions and keeps unresolved entry in report
        val realResult = VisibilityFixer.fix(reportFile, dryRun = false)
        assertEquals(2, realResult.fixedCount)
        assertEquals(1, realResult.notFoundCount)

        val updated = ktFile.readText()
        assertTrue(updated.contains("// private fun ButtonPreview() should remain untouched"))
        assertTrue(updated.contains("""private const val DOC = "private fun ButtonPreview()""""))
        assertTrue(updated.contains("private fun ButtonPreviewHelper()"))
        assertTrue(updated.contains("private fun ButtonPreviewExtra()"))
        assertTrue(updated.contains("internal fun ButtonPreview()"))
        assertTrue(updated.contains("internal @Preview @Composable fun ReorderedPrivatePreview()"))

        val remainingReport = reportFile.readText()
        assertFalse(remainingReport.contains("ButtonPreview"))
        assertTrue(remainingReport.contains("DoesNotExist"))
    }
}
