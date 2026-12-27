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

import com.google.devtools.ksp.isInternal
import com.google.devtools.ksp.isPrivate
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Origin
import com.google.devtools.ksp.validate
import java.io.File
import java.io.OutputStreamWriter

/**
 * `ScreenshotProcessor` is a Kotlin Symbol Processor (KSP) class responsible for identifying functions
 * annotated with Compose preview annotations during compilation and outputting structured metadata
 * (`autoshot_metadata.txt`) for deterministic wrapper generation and reporting.
 */
class ScreenshotProcessor(
    private val environment: SymbolEnvironmentProxy,
    private val config: ProcessorConfig,
) : SymbolProcessor {

    constructor(environment: SymbolProcessorEnvironment, config: ProcessorConfig) : this(
        SymbolEnvironmentProxy.Real(environment),
        config,
    )

    private val isPreviewCache = mutableMapOf<String, Boolean>().apply {
        put(AnnotationImports.PREVIEW, true)
        put(AnnotationImports.PREVIEW_LIGHT_DARK, true)
        put(AnnotationImports.KMP_PREVIEW, true)
    }

    private val collectedFunctions = mutableListOf<KspFunctionInfo>()
    private val privatePreviewViolations = mutableListOf<PrivateViolationEntry>()
    private val ignoredPreviews = mutableListOf<IgnoredPreviewEntry>()
    private val diagnostics = mutableListOf<Diagnostic>()
    private val originatingFiles = linkedSetOf<KSFile>()
    private val processedFilePaths = mutableSetOf<String>()
    private var metadataWritten = false

    override fun process(resolver: Resolver): List<KSAnnotated> {
        listOf(AnnotationImports.PREVIEW, AnnotationImports.KMP_PREVIEW).forEach { previewFqn ->
            resolver.getSymbolsWithAnnotation(previewFqn)
                .filterIsInstance<KSClassDeclaration>()
                .forEach { metaAnnotation ->
                    metaAnnotation.qualifiedName?.asString()?.let { qName ->
                        isPreviewCache[qName] = true
                    }
                }
        }

        resolver.getNewFiles()
            .filter { it.origin == Origin.KOTLIN || it.origin == Origin.JAVA }
            .filter { file ->
                val normalizedPath = file.filePath.replace('\\', '/')
                config.excludedPaths().none { path ->
                    normalizedPath.contains(path, ignoreCase = true)
                }
            }
            .forEach { sourceFile ->
                if (processedFilePaths.add(sourceFile.filePath)) {
                    originatingFiles.add(sourceFile)
                    processSourceFile(sourceFile)
                }
            }

        return emptyList()
    }

    override fun finish() {
        if (metadataWritten) return
        metadataWritten = true
        writeMetadataFile()
    }

    private fun processSourceFile(sourceFile: KSFile) {
        val packageName = sourceFile.packageName.asString()
        val sourceFileName = sourceFile.fileName.removeSuffix(".kt")
        val allFunctions = sourceFile.declarations.filterIsInstance<KSFunctionDeclaration>().toList()

        // Warn about non-top-level preview functions inside classes/objects
        sourceFile.declarations
            .filterIsInstance<KSClassDeclaration>()
            .forEach { classDecl ->
                inspectNestedDeclarations(classDecl, sourceFile.filePath)
            }

        val validFunctions = mutableListOf<Pair<KSFunctionDeclaration, List<KSAnnotation>>>()

        allFunctions.forEach { func ->
            val previewAnnos = func.annotations.filter { annotation ->
                val annotationType = annotation.annotationType.resolve().declaration as? KSClassDeclaration
                annotationType != null && isPreview(annotationType)
            }.toList()

            if (previewAnnos.isEmpty()) return@forEach

            val hasComposable = func.annotations.any { annotation ->
                annotation.annotationType.resolve().declaration.qualifiedName?.asString() == AnnotationImports.COMPOSABLE_FQN ||
                    annotation.shortName.asString() == AnnotationNames.COMPOSABLE
            }
            if (!hasComposable) return@forEach

            val line = (func.location as? FileLocation)?.lineNumber
            val funcName = func.simpleName.asString()

            val hasIgnore = func.annotations.any { annotation ->
                annotation.annotationType.resolve().declaration.qualifiedName?.asString() == AnnotationImports.IGNORE_PREVIEW
            }
            if (hasIgnore) {
                ignoredPreviews.add(
                    IgnoredPreviewEntry(
                        file = sourceFile.filePath,
                        packageName = packageName,
                        functionName = funcName,
                        line = line,
                    ),
                )
                return@forEach
            }

            if (func.isPrivate()) {
                privatePreviewViolations.add(
                    PrivateViolationEntry(
                        file = sourceFile.filePath,
                        packageName = packageName,
                        functionName = funcName,
                        line = line,
                    ),
                )
                return@forEach
            }

            if (!func.validate()) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "UNRESOLVED_PREVIEW_SYMBOL",
                        file = sourceFile.filePath,
                        line = line,
                        message = "Preview function '$funcName' could not be validated by KSP and was skipped.",
                    ),
                )
                return@forEach
            }

            if (func.extensionReceiver != null) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "EXTENSION_PREVIEW_UNSUPPORTED",
                        file = sourceFile.filePath,
                        line = line,
                        message = "Extension preview function '$funcName' is not supported for screenshot wrapper generation.",
                    ),
                )
                return@forEach
            }

            if (func.typeParameters.isNotEmpty()) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "GENERIC_PREVIEW_UNSUPPORTED",
                        file = sourceFile.filePath,
                        line = line,
                        message = "Generic preview function '$funcName' is not supported for screenshot wrapper generation.",
                    ),
                )
                return@forEach
            }

            val previewParams = func.parameters.mapIndexedNotNull { idx, param ->
                val isPreviewParam = param.annotations.any { it.shortName.asString() == AnnotationNames.PREVIEW_PARAMETER }
                if (isPreviewParam) idx to param else null
            }
            if (previewParams.size > 1) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "MULTIPLE_PREVIEW_PARAMETERS_UNSUPPORTED",
                        file = sourceFile.filePath,
                        line = line,
                        message = "Preview function '$funcName' declares multiple @PreviewParameter arguments, which is not supported.",
                    ),
                )
                return@forEach
            }

            val hasUnsupportedRequiredParam = func.parameters.any { param ->
                val isPreviewParam = param.annotations.any { it.shortName.asString() == AnnotationNames.PREVIEW_PARAMETER }
                !isPreviewParam && !param.hasDefault
            }
            if (hasUnsupportedRequiredParam) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "REQUIRED_PARAMETER_UNSUPPORTED",
                        file = sourceFile.filePath,
                        line = line,
                        message = "Preview function '$funcName' has a required non-@PreviewParameter argument and cannot be wrapped.",
                    ),
                )
                return@forEach
            }

            val wrapperAnnos = func.annotations.filter { annotation ->
                val qName = annotation.annotationType.resolve().declaration.qualifiedName?.asString()
                qName == AnnotationImports.PREVIEW_WRAPPER || qName == AnnotationImports.KMP_PREVIEW_WRAPPER
            }.toList()

            validFunctions.add(func to (previewAnnos + wrapperAnnos))
        }

        if (validFunctions.isNotEmpty()) {
            val fileContent = try {
                File(sourceFile.filePath).readText()
            } catch (_: Exception) {
                ""
            }
            val imports = if (fileContent.isNotEmpty()) {
                val parser = KotlinParser(fileContent, sourceFile.filePath)
                try {
                    parser.parse(emptySet())
                    parser.imports
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }

            validFunctions.forEach { (func, previewAnnos) ->
                val functionName = func.simpleName.asString()
                val line = (func.location as? FileLocation)?.lineNumber ?: 1
                val extraImports = mutableSetOf<String>()
                val annoInfos = previewAnnos.map { formatAnnotation(it, extraImports) }

                val previewParamPair = func.parameters.mapIndexedNotNull { idx, param ->
                    val isPreviewParam = param.annotations.any { it.shortName.asString() == AnnotationNames.PREVIEW_PARAMETER }
                    if (isPreviewParam) idx to param else null
                }.firstOrNull()

                val paramInfo = if (previewParamPair != null) {
                    val (paramIdx, previewParameter) = previewParamPair
                    val paramName = previewParameter.name!!.asString()
                    val resolvedType = previewParameter.type.resolve()
                    val paramTypeQName = resolvedType.declaration.qualifiedName?.asString()
                        ?: resolvedType.declaration.simpleName.asString()
                    val paramTypeDisplay = formatResolvedType(resolvedType, extraImports)
                    val annotation = previewParameter.annotations.first {
                        it.shortName.asString() == AnnotationNames.PREVIEW_PARAMETER
                    }
                    val annoInfo = formatAnnotation(annotation, extraImports)
                    KspParameterInfo(
                        name = paramName,
                        typeQualifiedName = paramTypeQName,
                        typeDisplay = paramTypeDisplay,
                        annotationText = annoInfo.fullText,
                        useNamedArg = paramIdx > 0,
                    )
                } else {
                    null
                }

                collectedFunctions.add(
                    KspFunctionInfo(
                        name = functionName,
                        packageName = packageName,
                        sourceFileName = sourceFileName,
                        sourceFilePath = sourceFile.filePath,
                        line = line,
                        imports = imports + extraImports.toList(),
                        annotations = annoInfos,
                        previewParameter = paramInfo,
                        isPrivate = func.isPrivate(),
                        isInternal = func.isInternal(),
                    ),
                )
            }
        }
    }

    private fun inspectNestedDeclarations(classDecl: KSClassDeclaration, filePath: String) {
        classDecl.declarations.filterIsInstance<KSFunctionDeclaration>().forEach { func ->
            val hasPreview = func.annotations.any { annotation ->
                val annotationType = annotation.annotationType.resolve().declaration as? KSClassDeclaration
                annotationType != null && isPreview(annotationType)
            }
            val hasComposable = func.annotations.any { annotation ->
                annotation.annotationType.resolve().declaration.qualifiedName?.asString() == AnnotationImports.COMPOSABLE_FQN ||
                    annotation.shortName.asString() == AnnotationNames.COMPOSABLE
            }
            val hasIgnore = func.annotations.any { annotation ->
                annotation.annotationType.resolve().declaration.qualifiedName?.asString() == AnnotationImports.IGNORE_PREVIEW
            }
            if (hasPreview && hasComposable && !hasIgnore) {
                diagnostics.add(
                    Diagnostic(
                        severity = DiagnosticSeverity.WARNING,
                        code = "NON_TOP_LEVEL_PREVIEW",
                        file = filePath,
                        line = (func.location as? FileLocation)?.lineNumber,
                        message = "Preview function '${func.simpleName.asString()}' inside '${classDecl.simpleName.asString()}' is not top-level and cannot be wrapped.",
                    ),
                )
            }
        }
        classDecl.declarations.filterIsInstance<KSClassDeclaration>().forEach { nested ->
            inspectNestedDeclarations(nested, filePath)
        }
    }

    private fun formatResolvedType(type: KSType, extraImports: MutableSet<String>): String {
        val decl = type.declaration
        val qName = decl.qualifiedName?.asString()
        if (qName != null) {
            extraImports.add(qName)
        }
        val baseShort = if (qName != null) {
            qName.split('.')
                .dropWhile { it.firstOrNull()?.isUpperCase() != true }
                .joinToString(".")
                .ifEmpty { qName.substringAfterLast('.') }
        } else {
            decl.simpleName.asString()
        }
        val args = if (type.arguments.isNotEmpty()) {
            type.arguments.joinToString(", ", prefix = "<", postfix = ">") { arg ->
                arg.type?.resolve()?.let { formatResolvedType(it, extraImports) } ?: "*"
            }
        } else {
            ""
        }
        val nullableSuffix = if (type.isMarkedNullable) "?" else ""
        return "$baseShort$args$nullableSuffix"
    }

    private fun isPreview(declaration: KSClassDeclaration): Boolean {
        val qName = declaration.qualifiedName?.asString() ?: return false

        if (isPreviewCache.containsKey(qName)) {
            return isPreviewCache[qName]!!
        }

        isPreviewCache[qName] = false

        val result = declaration.annotations.any { metaAnnotation ->
            val metaType = metaAnnotation.annotationType.resolve().declaration as? KSClassDeclaration
            metaType != null && isPreview(metaType)
        }

        isPreviewCache[qName] = result
        return result
    }

    private fun formatAnnotation(annotation: KSAnnotation, extraImports: MutableSet<String>? = null): KspAnnotationInfo {
        val declaration = annotation.annotationType.resolve().declaration
        val qualifiedName = declaration.qualifiedName?.asString() ?: annotation.shortName.asString()
        extraImports?.add(qualifiedName)

        val defaultArguments = annotation.defaultArguments.associate { it.name?.asString() to it.value }
        val filteredArguments = annotation.arguments.filter { arg ->
            val name = arg.name?.asString()
            val value = arg.value
            val defaultValue = defaultArguments[name]
            name == null || defaultValue == null || value != defaultValue
        }

        val argsStr = if (filteredArguments.isNotEmpty()) {
            filteredArguments.joinToString(", ") { arg ->
                val argName = arg.name?.asString()
                val argVal = formatValue(arg.value, extraImports)
                if (argName != null) "$argName = $argVal" else argVal
            }
        } else {
            ""
        }

        val fullText = "@${annotation.shortName.asString()}${if (argsStr.isNotEmpty()) "($argsStr)" else ""}"
        return KspAnnotationInfo(qualifiedName, fullText)
    }

    private fun formatValue(value: Any?, extraImports: MutableSet<String>? = null): String {
        if (value == null) return "null"
        return when (value) {
            is String -> "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

            is Boolean, is Number -> value.toString()

            is KSType -> {
                val decl = value.declaration
                val qName = decl.qualifiedName?.asString() ?: decl.simpleName.asString()
                extraImports?.add(qName)
                val shortName = qName.split('.')
                    .dropWhile { it.firstOrNull()?.isUpperCase() != true }
                    .joinToString(".")
                    .ifEmpty { qName.substringAfterLast('.') }
                "$shortName::class"
            }

            is KSAnnotation -> {
                val info = formatAnnotation(value, extraImports)
                info.fullText
            }

            is List<*> -> {
                value.joinToString(", ", prefix = "[", postfix = "]") { formatValue(it, extraImports) }
            }

            is Array<*> -> {
                value.joinToString(", ", prefix = "[", postfix = "]") { formatValue(it, extraImports) }
            }

            else -> value.toString()
        }
    }

    private fun writeMetadataFile() {
        val file = environment.createNewFile(
            dependencies = Dependencies(aggregating = true, *originatingFiles.toTypedArray()),
            packageName = "",
            fileName = "autoshot_metadata",
            extensionName = "txt",
        )

        OutputStreamWriter(file, Charsets.UTF_8).use { writer ->
            writer.write("# AUTOSHOT_METADATA_V2\n")
            writer.write("SCANNED_FILES:${originatingFiles.size}\n")
            collectedFunctions.forEach { func ->
                writer.write("FUNC:${func.name}\n")
                writer.write("PACKAGE:${func.packageName}\n")
                writer.write("FILE:${func.sourceFileName}\n")
                writer.write("SOURCE_PATH:${func.sourceFilePath}\n")
                writer.write("LINE:${func.line}\n")
                writer.write("PRIVATE:${func.isPrivate}\n")
                writer.write("INTERNAL:${func.isInternal}\n")
                func.imports.distinct().forEach { imp ->
                    writer.write("IMPORT:$imp\n")
                }
                func.annotations.forEach { ann ->
                    writer.write("ANNO:${ann.qualifiedName}|${ann.fullText}\n")
                }
                if (func.previewParameter != null) {
                    val p = func.previewParameter
                    writer.write("PARAM:${p.name}|${p.typeDisplay}|${p.annotationText}|${p.useNamedArg}\n")
                }
                writer.write("ENDFUNC\n")
            }
            privatePreviewViolations.distinct().forEach { v ->
                writer.write("PRIVATE_VIOLATION:${v.file}|${v.packageName}|${v.functionName}|${v.line ?: ""}\n")
            }
            ignoredPreviews.distinct().forEach { ig ->
                writer.write("IGNORED:${ig.file}|${ig.packageName}|${ig.functionName}|${ig.line ?: ""}\n")
            }
            diagnostics.forEach { d ->
                val safeMsg = d.message.replace('\n', ' ').replace('\r', ' ')
                writer.write("DIAG:${d.severity.name}|${d.code}|${d.file.orEmpty()}|${d.line ?: ""}|$safeMsg\n")
            }
        }
        collectedFunctions.clear()
        privatePreviewViolations.clear()
        ignoredPreviews.clear()
        diagnostics.clear()
    }
}

interface SymbolEnvironmentProxy {
    fun createNewFile(
        dependencies: Dependencies,
        packageName: String,
        fileName: String,
        extensionName: String,
    ): java.io.OutputStream

    class Real(private val env: SymbolProcessorEnvironment) : SymbolEnvironmentProxy {
        override fun createNewFile(
            dependencies: Dependencies,
            packageName: String,
            fileName: String,
            extensionName: String,
        ): java.io.OutputStream {
            return env.codeGenerator.createNewFile(dependencies, packageName, fileName, extensionName)
        }
    }
}

class KspFunctionInfo(
    val name: String,
    val packageName: String,
    val sourceFileName: String,
    val sourceFilePath: String,
    val line: Int,
    val imports: List<String>,
    val annotations: List<KspAnnotationInfo>,
    val previewParameter: KspParameterInfo?,
    val isPrivate: Boolean,
    val isInternal: Boolean,
)

class KspAnnotationInfo(
    val qualifiedName: String,
    val fullText: String,
)

class KspParameterInfo(
    val name: String,
    val typeQualifiedName: String,
    val typeDisplay: String,
    val annotationText: String,
    val useNamedArg: Boolean = false,
)
