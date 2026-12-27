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

import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSName
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeReference
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Origin
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

class ScreenshotProcessorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingSymbolEnvironment : SymbolEnvironmentProxy {
        var createCount: Int = 0
        val output = ByteArrayOutputStream()

        override fun createNewFile(
            dependencies: Dependencies,
            packageName: String,
            fileName: String,
            extensionName: String,
        ): OutputStream {
            createCount++
            return output
        }
    }

    private fun mockName(value: String): KSName = mockk {
        every { asString() } returns value
    }

    private fun mockAnnotation(shortName: String, fqn: String): KSAnnotation {
        val decl = mockk<KSClassDeclaration>(relaxed = true) {
            every { qualifiedName } returns mockName(fqn)
            every { simpleName } returns mockName(shortName)
            every { annotations } returns emptySequence()
        }
        val resolvedType = mockk<KSType>(relaxed = true) {
            every { declaration } returns decl
        }
        val typeRef = mockk<KSTypeReference>(relaxed = true) {
            every { resolve() } returns resolvedType
        }
        return mockk(relaxed = true) {
            every { this@mockk.shortName } returns mockName(shortName)
            every { annotationType } returns typeRef
            every { arguments } returns emptyList()
            every { defaultArguments } returns emptyList()
        }
    }

    private fun mockFunction(
        name: String,
        line: Int,
        modifiers: Set<Modifier> = emptySet(),
        annotations: List<KSAnnotation>,
        hasExtensionReceiver: Boolean = false,
        hasTypeParameters: Boolean = false,
    ): KSFunctionDeclaration = mockk(relaxed = true) {
        every { simpleName } returns mockName(name)
        every { this@mockk.modifiers } returns modifiers
        every { this@mockk.annotations } returns annotations.asSequence()
        every { parameters } returns emptyList()
        every { extensionReceiver } returns if (hasExtensionReceiver) mockk(relaxed = true) else null
        every { typeParameters } returns if (hasTypeParameters) listOf(mockk(relaxed = true)) else emptyList()
        every { location } returns FileLocation("/tmp/Test.kt", line)
        every { accept<Boolean, Any?>(any(), any()) } returns true
    }

    @Test
    fun `finish writes v2 metadata once across multi-round processing with no out-of-band disk writes`() {
        val env = RecordingSymbolEnvironment()
        val processor = ScreenshotProcessor(env, ProcessorConfig())

        val fakeModuleRoot = tempFolder.newFolder("module")
        val srcFile = File(fakeModuleRoot, "src/main/kotlin/com/example/Sample.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.example
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.tooling.preview.Preview
                """.trimIndent(),
            )
        }

        val previewAnno = mockAnnotation("Preview", AnnotationImports.PREVIEW)
        val wrapperAnno = mockAnnotation("PreviewWrapper", AnnotationImports.PREVIEW_WRAPPER)
        val composableAnno = mockAnnotation("Composable", AnnotationImports.COMPOSABLE_FQN)
        val ignoreAnno = mockAnnotation("IgnorePreview", AnnotationImports.IGNORE_PREVIEW)

        val publicFn = mockFunction("PublicPreview", 10, emptySet(), listOf(previewAnno, wrapperAnno, composableAnno))
        val privateFn = mockFunction("SecretPreview", 20, setOf(Modifier.PRIVATE), listOf(previewAnno, composableAnno))
        val ignoredPrivateFn = mockFunction(
            "IgnoredPrivatePreview",
            30,
            setOf(Modifier.PRIVATE),
            listOf(previewAnno, composableAnno, ignoreAnno),
        )
        val extFn = mockFunction(
            "ExtPreview",
            40,
            emptySet(),
            listOf(previewAnno, composableAnno),
            hasExtensionReceiver = true,
        )

        val ksFile = mockk<KSFile>(relaxed = true) {
            every { origin } returns Origin.KOTLIN
            every { filePath } returns srcFile.absolutePath
            every { fileName } returns srcFile.name
            every { packageName } returns mockName("com.example")
            every { declarations } returns sequenceOf(publicFn, privateFn, ignoredPrivateFn, extFn)
        }

        val round1Resolver = mockk<Resolver>(relaxed = true) {
            every { getSymbolsWithAnnotation(any(), any()) } returns emptySequence()
            every { getNewFiles() } returns sequenceOf(ksFile)
        }
        val round2Resolver = mockk<Resolver>(relaxed = true) {
            every { getSymbolsWithAnnotation(any(), any()) } returns emptySequence()
            every { getNewFiles() } returns emptySequence()
        }

        processor.process(round1Resolver)
        processor.process(round2Resolver)
        assertEquals("Metadata should not be written before finish()", 0, env.createCount)

        processor.finish()
        processor.finish() // idempotent guard
        assertEquals("Metadata should be written exactly once in finish()", 1, env.createCount)

        // Verify NO out-of-band visibility report was written to module build dir by KSP
        val outOfBandReport = File(fakeModuleRoot, "build/generated/autoshot/visibility_report.txt")
        assertFalse(outOfBandReport.exists())

        val metadata = env.output.toString("UTF-8")
        assertTrue(metadata.contains("# AUTOSHOT_METADATA_V2"))
        assertTrue(metadata.contains("FUNC:PublicPreview"))
        assertTrue(metadata.contains("ANNO:androidx.compose.ui.tooling.preview.PreviewWrapper|@PreviewWrapper"))
        assertTrue(metadata.contains("PRIVATE_VIOLATION:${srcFile.absolutePath}|com.example|SecretPreview|20"))
        assertFalse("Private + @IgnorePreview should be ignored, not a violation", metadata.contains("PRIVATE_VIOLATION:${srcFile.absolutePath}|com.example|IgnoredPrivatePreview"))
        assertTrue(metadata.contains("IGNORED:${srcFile.absolutePath}|com.example|IgnoredPrivatePreview|30"))
        assertTrue(metadata.contains("DIAG:WARNING|EXTENSION_PREVIEW_UNSUPPORTED|${srcFile.absolutePath}|40|"))
    }
}
