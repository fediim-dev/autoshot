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

import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

class AutoshotDocsGfmPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            tasks.register("generateScreenshotDocs", GenerateScreenshotMarkdownTask::class.java) {
                val srcDir = layout.projectDirectory.dir("src")
                val screenshotFiles = srcDir.asFileTree.matching {
                    include("*/reference/**/*.png")
                }
                inputFiles.from(screenshotFiles)
                outputDir.set(layout.buildDirectory.dir("docs/autoshot-docs/gfm"))
                moduleName.set(project.name)
            }
        }
    }
}

abstract class GenerateScreenshotMarkdownTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputFiles: ConfigurableFileCollection

    @get:Input
    abstract val moduleName: Property<String>

    @TaskAction
    fun generate() {
        val outDir = outputDir.get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()

        val componentScreenshots = mutableMapOf<String, MutableList<File>>()

        inputFiles.forEach { file ->
            var current = file.parentFile
            val pathParts = mutableListOf<String>()
            var foundReference = false

            while (current != null) {
                if (current.name == "reference") {
                    foundReference = true
                    break
                }
                pathParts.add(0, current.name)
                current = current.parentFile
            }

            if (foundReference) {
                // Key by full package+class relative path under reference/ to avoid collisions across packages
                val key = if (pathParts.isEmpty()) "root" else pathParts.joinToString(".")
                componentScreenshots.computeIfAbsent(key) { mutableListOf() }.add(file)
            }
        }

        val componentFiles = linkedMapOf<String, StringBuilder>()
        val root = StringBuilder().apply {
            append("# Module ${moduleName.get()}\n\n")
        }
        componentFiles["screenshot-index"] = root

        componentScreenshots.toSortedMap().forEach { (componentKey, screenshots) ->
            val safeDirName = componentKey.replace('.', '_')
            val sb = componentFiles.getOrPut(componentKey) { StringBuilder() }
            sb.append("## Screenshot Tests - $componentKey\n\n")

            screenshots.sortedBy { it.name }.forEach { img ->
                val uniqueImageName = img.name
                val destImg = File(File(outDir, safeDirName), uniqueImageName)
                destImg.parentFile?.mkdirs()

                img.copyTo(destImg, overwrite = true)

                sb.append("### ${img.nameWithoutExtension}\n")
                sb.append("![${img.nameWithoutExtension}]($safeDirName/$uniqueImageName)\n\n")
            }
            sb.append("---\n\n")
        }

        componentFiles.keys.forEach { key ->
            if (key != "screenshot-index") {
                val safeFileName = key.replace('.', '_').lowercase()
                root.append("[$key]($safeFileName.md)\n\n")
            }
        }

        componentFiles.forEach { (key, value) ->
            val fileName = if (key == "screenshot-index") {
                "screenshot-index.md"
            } else {
                "${key.replace('.', '_').lowercase()}.md"
            }
            val indexFile = File(outDir, fileName)
            indexFile.writeText(value.toString())
        }
    }
}
