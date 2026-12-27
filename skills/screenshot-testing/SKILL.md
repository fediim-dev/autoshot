---
name: screenshot-testing
description: Guides AI Agents on generating and running screenshot tests for Android Compose applications using KSP, CLI, or manually without the library.
---

# Screenshot Testing Skill for AI Agents

This skill enables AI agents to generate, manage, and execute screenshot tests in Jetpack Compose applications. It supports KSP-based automation, standalone CLI invocation, and writing tests manually without relying on the AutoShot library.

---

## 1. KSP Mode (Compiler-integrated Automation)

In KSP mode, AutoShot automatically scans the source files during compilation for Composable preview annotations and generates screenshot test wrappers.

### Gradle Setup
Ensure the following configurations exist:
1. `settings.gradle.kts` adds Fediim Maven (`https://maven.fediim.dev/releases`, public read, no credentials required):
   ```kotlin
   pluginManagement {
       repositories {
           maven("https://maven.fediim.dev/releases") {
               content {
                   includeGroup("dev.fediim")
                   includeGroup("dev.fediim.plugin.autoshot")
               }
           }
           google()
           mavenCentral()
           gradlePluginPortal()
       }
   }

   dependencyResolutionManagement {
       repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
       repositories {
           maven("https://maven.fediim.dev/releases") {
               content { includeGroup("dev.fediim") }
           }
           google()
           mavenCentral()
       }
   }
   ```
2. `gradle.properties` enables AGP screenshot test suites:
   ```properties
   android.experimental.enableScreenshotTest=true
   android.experimental.testSuiteSupport=true
   ```
3. `libs.versions.toml` contains AGP 9.5+ and AutoShot (no standalone `com.android.compose.screenshot` plugin is needed):
   ```toml
   [versions]
   agp = "9.5.3"
   screenshot = "0.0.1-alpha18"
   screenshot-validation-api = "0.0.1-alpha18"

   [libraries]
   screenshot-validation-api = { group = "com.android.tools.screenshot", name = "screenshot-validation-api", version.ref = "screenshot-validation-api" }

   [plugins]
   android-application = { id = "com.android.application", version.ref = "agp" }
   android-library = { id = "com.android.library", version.ref = "agp" }
   fediim-autoshot = { id = "dev.fediim.plugin.autoshot", version = "1.0.0-alpha02" }
   ```
4. The plugin is applied to the module-level `build.gradle.kts`:
   ```kotlin
   plugins {
       alias(libs.plugins.android.application) // or android.library
       alias(libs.plugins.fediim.autoshot)
   }
   ```
5. KSP (default) or Standalone mode and optional suite settings are configured:
   ```kotlin
   autoshot {
       // Set to false to scan raw Kotlin sources without KSP
       useKsp.set(true)
       // Optional: custom preview annotations to scan for
       // customAnnotations.set(listOf("com.example.feature.MyCustomPreview"))
       // Optional AGP test suite settings:
       // suiteName.set("screenshotTest")
       // engineVersion.set("0.0.1-alpha18")
       // targetVariants.set(listOf("debug"))
       // imageDifferenceThreshold.set(0.01f)
   }
   ```

### Preview Rules
- Previews must not be `private` so generated wrappers can call them.
- To exclude a preview, make it `private` or annotate it with `@dev.fediim.autoshot.annotation.IgnorePreview`.
- To convert reported private previews to `internal`, run `./gradlew updatePreviewVisibility`.

### Execution Steps
To generate test wrappers and run them:
1. Run the wrapper generation task:
   ```bash
   ./gradlew generateDebugScreenshotWrappers
   ```
2. Copy the generated files to the screenshot test source set (also runs automatically before suite compilation):
   ```bash
   ./gradlew copyDebugScreenshotTests
   ```
3. Run the validation checks (see [Section 4](#4-running-and-validating-screenshot-tests)).

---

## 2. Standalone CLI Mode (Direct Command Line Scan)

When you want to scan source code without compiler overhead or compile-time dependencies, use the standalone CLI tool.

### Installation / Build Options
- **Homebrew:**
  ```bash
  brew install fediim-dev/autoshot/autoshot
  ```
- **GitHub Releases:** Download `autoshot-processor-1.0.0-alpha02-standalone.jar` from https://github.com/fediim-dev/autoshot/releases.
- **Build from source:**
  ```bash
  ./gradlew :autoshot-processor:fatJar
  ```

### Execution Steps
Scan Kotlin source files directly (`--sources`) or generate from KSP metadata (`--metadata`):
```bash
autoshot \
  --sources "path/to/src/main/kotlin,path/to/src/debug/kotlin" \
  --output "src/screenshotTest/kotlin" \
  --custom-annotations "com.example.MyCustomPreview" \
  --visibility-report "build/generated/autoshot/visibility_report.txt"
```
Or run the standalone JAR directly:
```bash
java -jar autoshot-processor/build/libs/autoshot-processor-1.0.0-alpha02-standalone.jar \
  --sources "path/to/src/main/kotlin,path/to/src/debug/kotlin" \
  --output "src/screenshotTest/kotlin"
```
To parse KSP output instead of scanning raw sources, replace `--sources ...` with `--metadata "build/generated/ksp/debug/resources/autoshot_metadata.txt"`.
*Note: Specify the output directory directly as `src/screenshotTest/kotlin` to bypass copying. `--custom-annotations` and `--visibility-report` are optional.*

---

## 3. Writing Screenshot Tests Manually (Without AutoShot)

If you do not want to use AutoShot to generate the test wrappers, you can write them manually. AGP's Compose Screenshot Test Suite (`android.testOptions.screenshotTests`) scans the suite source set (`src/<suiteName>/kotlin/`, by default `src/screenshotTest/kotlin/`) for tests using specific annotations.

### Annotation Requirements
For the test runner to pick up and execute a test method, it must meet these criteria:
1. Located in the screenshot test suite source set (`src/<suiteName>/kotlin/`, default `src/screenshotTest/kotlin/`), with `com.android.tools.screenshot:screenshot-validation-api` added to the suite's `dependencies.implementation` (or configured automatically by `dev.fediim.plugin.autoshot`).
2. Annotated with `@com.android.tools.screenshot.PreviewTest`.
3. Annotated with `@androidx.compose.runtime.Composable`.
4. Annotated with a Compose preview annotation (e.g., `@androidx.compose.ui.tooling.preview.Preview` or `@androidx.compose.ui.tooling.preview.PreviewLightDark`).

### How to Generate Manual Tests (AI Agent Instructions)
When asked to write screenshot tests manually:
1. **Locate Previews**: Search the codebase for non-private `@Composable` preview functions (e.g. `fun MyButtonPreview()`). Note their package names and imports.
2. **Create Test File**: Create a new test file under `src/screenshotTest/kotlin/` matching the package structure (e.g., `src/screenshotTest/kotlin/com/example/MyButtonScreenshotTest.kt`).
3. **Declare Top-Level Test Function**: Write a top-level test function for each preview function:
   ```kotlin
   package com.example

   import androidx.compose.runtime.Composable
   import androidx.compose.ui.tooling.preview.Preview
   import com.android.tools.screenshot.PreviewTest

   @PreviewTest
   @Composable
   @Preview
   fun TestMyButtonPreview() {
       MyButtonPreview()
   }
   ```
4. **Parameter Handling**: If the preview uses `@PreviewParameter`, declare the parameter in the test function signature matching the original preview function.

---

## 4. Running and Validating Screenshot Tests

Once the tests are generated (either by AutoShot or manually), use the AGP test suite Gradle commands (`update<Variant><SuiteName><Target>TestSuite` and `test<Variant><SuiteName><Target>TestSuite`) to manage reference baselines (goldens) and run validations:

### Update Goldens (Record Reference Images)
Generate or update the baseline images for visual comparison (saved under `src/screenshotTestDefaultDebug/reference/`):
```bash
./gradlew updateDebugScreenshotTestDefaultTestSuite
```

### Validate Screenshot Tests (Run Verification)
Compare current layouts against the baseline images:
```bash
./gradlew testDebugScreenshotTestDefaultTestSuite
```
Reports are generated at `build/reports/tests/testDebugScreenshotTestDefaultTestSuite/index.html`.
