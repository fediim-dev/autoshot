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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinParserEdgeCasesTest {

    @Test
    fun `skips non-top-level, extension, generic, and required-arg previews with diagnostics`() {
        val content = """
            package com.example.edge

            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview
            import androidx.compose.ui.tooling.preview.PreviewParameter

            class Holder {
                @Preview
                @Composable
                fun MemberPreview() {}
            }

            @Preview
            @Composable
            fun String.ExtensionPreview() {}

            @Preview
            @Composable
            fun <T> GenericPreview() {}

            @Preview
            @Composable
            fun RequiredArgPreview(title: String) {}

            @Preview
            @Composable
            fun MultiplePreviewParams(
                @PreviewParameter(P1::class) a: String,
                @PreviewParameter(P2::class) b: Int,
            ) {}

            @Preview
            @Composable
            fun ValidDefaultAndPreviewParam(
                flag: Boolean = true,
                @PreviewParameter(P1::class) item: List<String>?,
            ) {}
        """.trimIndent()

        val parser = KotlinParser(content, "Edge.kt")
        parser.parse(emptySet())

        assertEquals(1, parser.previewFunctions.size)
        val valid = parser.previewFunctions[0]
        assertEquals("ValidDefaultAndPreviewParam", valid.name)
        assertNotNull(valid.previewParameter)
        val param = requireNotNull(valid.previewParameter)
        assertEquals("item", param.name)
        assertEquals("List<String>?", param.type)
        assertTrue(param.useNamedArg)

        val diagCodes = parser.diagnostics.map { it.code }.toSet()
        assertTrue(diagCodes.contains("NON_TOP_LEVEL_PREVIEW"))
        assertTrue(diagCodes.contains("EXTENSION_PREVIEW_UNSUPPORTED"))
        assertTrue(diagCodes.contains("GENERIC_PREVIEW_UNSUPPORTED"))
        assertTrue(diagCodes.contains("REQUIRED_PARAMETER_UNSUPPORTED"))
        assertTrue(diagCodes.contains("MULTIPLE_PREVIEW_PARAMETERS_UNSUPPORTED"))
    }

    @Test
    fun `ignores unrelated Preview import and supports aliased Compose Preview`() {
        val unrelated = """
            package com.example.unrelated

            import androidx.compose.runtime.Composable
            import com.other.framework.Preview

            @Preview
            @Composable
            fun NotAComposePreview() {}
        """.trimIndent()

        val p1 = KotlinParser(unrelated, "Unrelated.kt")
        p1.parse(emptySet())
        assertEquals(0, p1.previewFunctions.size)

        val aliased = """
            package com.example.aliased

            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview as ComposePreview

            @ComposePreview(name = "Aliased")
            @Composable
            fun AliasedPreview() {}
        """.trimIndent()

        val p2 = KotlinParser(aliased, "Aliased.kt")
        p2.parse(emptySet())
        assertEquals(1, p2.previewFunctions.size)
        assertEquals("AliasedPreview", p2.previewFunctions[0].name)
    }

    @Test
    fun `handles private modifier before annotations, nested block comments, and ignored preview tracking`() {
        val content = """
            package com.example.modifiers

            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview
            import dev.fediim.autoshot.annotation.IgnorePreview

            /* outer /* nested comment */
            @Preview
            @Composable
            fun CommentedOutPreview() {}
            */

            private @Preview @Composable fun PrivateBeforeAnnotations() {}

            @Preview
            @Composable
            @IgnorePreview
            fun ExplicitlyIgnored() {}
        """.trimIndent()

        val parser = KotlinParser(content, "Modifiers.kt")
        parser.parse(emptySet())

        assertEquals(1, parser.previewFunctions.size)
        val fn = parser.previewFunctions[0]
        assertEquals("PrivateBeforeAnnotations", fn.name)
        assertTrue(fn.isPrivate)
        assertNotNull(fn.privateModifierStartOffset)
        assertEquals("private", content.substring(fn.privateModifierStartOffset!!, fn.privateModifierEndOffset!!))

        assertEquals(1, parser.ignoredPreviews.size)
        assertEquals("ExplicitlyIgnored", parser.ignoredPreviews[0].functionName)
    }

    @Test
    fun `preserves PreviewWrapper annotation and ignores standalone PreviewWrapper without Preview`() {
        val content = """
            package com.example.wrapper

            import androidx.compose.runtime.Composable
            import androidx.compose.ui.tooling.preview.Preview
            import androidx.compose.ui.tooling.preview.PreviewWrapper
            import com.example.theme.ThemeWrapper

            @Preview
            @PreviewWrapper(ThemeWrapper::class)
            @Composable
            fun WrappedPreview() {}

            @PreviewWrapper(ThemeWrapper::class)
            @Composable
            fun NotAPreview() {}
        """.trimIndent()

        val parser = KotlinParser(content, "Wrapper.kt")
        parser.parse(emptySet())

        assertEquals(1, parser.previewFunctions.size)
        val fn = parser.previewFunctions[0]
        assertEquals("WrappedPreview", fn.name)
        assertEquals(2, fn.previewAnnotations.size)
        assertTrue(fn.previewAnnotations.any { it.fullText == "@PreviewWrapper(ThemeWrapper::class)" })

        val outDir = java.nio.file.Files.createTempDirectory("autoshot-wrapper-test").toFile()
        try {
            val generated = Generator.generate(
                packageName = parser.packageName,
                sourceFileName = "Wrapper",
                imports = parser.imports,
                previewFunctions = parser.previewFunctions,
                outputDir = outDir,
            )
            val text = generated.readText()
            assertTrue(text.contains("import androidx.compose.ui.tooling.preview.PreviewWrapper"))
            assertTrue(text.contains("import com.example.theme.ThemeWrapper"))
            assertTrue(text.contains("@PreviewWrapper(ThemeWrapper::class)"))
        } finally {
            outDir.deleteRecursively()
        }
    }
}
