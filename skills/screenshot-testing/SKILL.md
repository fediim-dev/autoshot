---
name: screenshot-testing
description: Guides AI Agents on autonomously generating, running, triaging, and reporting screenshot tests for Android Compose applications using AutoShot (Gradle plugin / KSP / CLI) or manually without the library.
---

# Screenshot Testing Skill for AI Agents

This skill enables AI agents to manage Jetpack Compose screenshot tests **end-to-end without human input**, delivering structured JSON, Markdown, and standalone HTML reports to the user.

---

## Autonomous Agent Decision Loop

When managing screenshot tests autonomously, follow this deterministic loop:

1. **Generate wrappers & inspect coverage**:
   ```bash
   ./gradlew :<module>:generateDebugScreenshotWrappers
   ```
   Read `build/reports/autoshot/debug/generation_report.json` (or invoke CLI with `--format json`).
   - Exit `0`: proceed to validation.
   - Exit `2`: usage/input error — fix command/path arguments.
   - Exit `3`: parse/read/generation error — inspect `diagnostics[]` and report/fix broken Kotlin source.
   - Exit `4`: policy violation (`--fail-on-private-previews` / `strict = true`) — if permitted, run dry-run visibility fix first:
     ```bash
     ./gradlew :<module>:updatePreviewVisibility -Pautoshot.dryRun=true
     ```
     Review `build/reports/autoshot/visibility_fix_report.json`, apply without `-Pautoshot.dryRun=true` if desired, and regenerate.

2. **Run AGP screenshot validation suite** (automatically finalized by `reportDebugScreenshotTestDefaultTestSuite`, even on failure):
   ```bash
   ./gradlew :<module>:testDebugScreenshotTestDefaultTestSuite
   ```
   Read `build/reports/autoshot/debug/default/report.json` and check `overallStatus` & `recommendedAction`:

   | `overallStatus` | `recommendedAction` | Autonomous Agent Action |
   | --- | --- | --- |
   | `PASS` | `NONE` | Deliver `report.md` / `report.html` summary to user. Done. |
   | `MISSING_BASELINES_ONLY` | `RECORD_MISSING_BASELINES` | Safe to bootstrap new previews ONLY: run `recordMissingDebugScreenshotTestDefaultBaselines` (never touches existing goldens), then re-run `testDebugScreenshotTestDefaultTestSuite` to confirm `PASS`. |
   | `VISUAL_REGRESSION` | `REPORT_TO_USER` | **Do NOT overwrite existing baselines.** Deliver `report.md` and standalone `report.html` (embedded Reference / Actual / Diff PNGs) to the user for review. |
   | `ERROR` | `FIX_RENDER_ERRORS` | Inspect `RENDER_ERROR` / `INVALID_IMAGE` / `OTHER_FAILURE` entries in `report.json`, fix or report root cause to user. |

3. **Deliver User Reports**:
   - Human-readable summary: `build/reports/autoshot/<variant>/<target>/report.md`
   - Standalone self-contained visual report (embedded PNGs, filter tabs, lightbox): `build/reports/autoshot/<variant>/<target>/report.html`
   - Machine-readable contract: `build/reports/autoshot/<variant>/<target>/report.json`

---

## 1. Gradle Plugin Setup (KSP or Standalone Mode)

### Prerequisites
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
2. `gradle.properties` enables AGP 9.5+ screenshot test suites:
   ```properties
   android.experimental.enableScreenshotTest=true
   android.experimental.testSuiteSupport=true
   ```
3. `libs.versions.toml` configures AGP 9.5+ and AutoShot:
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
4. Apply the plugin in the module `build.gradle.kts`:
   ```kotlin
   plugins {
       alias(libs.plugins.android.application) // or android.library
       alias(libs.plugins.fediim.autoshot)
   }

   autoshot {
       // KSP mode (default: true when KSP is on classpath). Setting false leaves Room/Hilt KSP untouched.
       useKsp.set(true)
       // Optional: custom preview annotations for Standalone mode
       // customAnnotations.set(listOf("com.example.feature.MyCustomPreview"))
       // Optional AGP suite settings:
       // suiteName.set("screenshotTest")
       // engineVersion.set("0.0.1-alpha18")
       // targetVariants.set(listOf("debug"))
       // imageDifferenceThreshold.set(0.01f)
       // Optional agent/reporting controls:
       // strict.set(false)
       // failOnPrivatePreviews.set(false)
       // writeToSourceSet.set(false) // default: compiles directly from build/generated/autoshot/<variant>/kotlin
       // autoRecordMissingBaselines.set(false) // opt-in: records ONLY MISSING_BASELINE entries
       // embedHtmlImages.set("all") // "all" | "failures" | "none"
   }
   ```

### Preview Rules
- Preview functions must be top-level, non-generic, non-extension `@Composable` functions without un-defaulted non-`@PreviewParameter` arguments.
- Previews must not be `private` so generated wrappers can call them.
- To exclude a preview, make it `private` or annotate it with `@dev.fediim.autoshot.annotation.IgnorePreview`.
- Generated wrappers are wired directly into AGP's `HostJar` generated source directory by default (`writeToSourceSet = false`), keeping `src/screenshotTest/kotlin` clean for hand-written tests and automatically pruning stale wrappers.

---

## 2. Standalone CLI Mode

### Installation / Build
- **Homebrew:** `brew install fediim-dev/autoshot/autoshot`
- **GitHub Releases:** Download `autoshot-processor-<version>-standalone.jar` from https://github.com/fediim-dev/autoshot/releases
- **Build from source:** `./gradlew :autoshot-processor:fatJar`

### CLI Subcommands & Exit Codes

Exit codes: `0` (success), `2` (invalid usage / missing path), `3` (read/parse/generation/I/O error), `4` (policy violation: private previews with `--fail-on-private-previews` / `--strict`), `5` (test failure with `report --fail-on-failure`).

- **Generate wrappers** (`generate`, default subcommand):
  ```bash
  autoshot generate \
    --sources "src/main/kotlin,src/debug/kotlin" \
    --output "build/generated/autoshot/debug/kotlin" \
    --clean \
    --report "build/reports/autoshot/debug/generation_report.json" \
    --visibility-report "build/generated/autoshot/visibility_report.txt" \
    --format json
  ```
  Replace `--sources ...` with `--metadata "build/generated/ksp/debug/resources/autoshot_metadata.txt"` for KSP metadata mode (note: `--custom-annotations` is ignored in `--metadata` mode since KSP resolves meta-annotations via compiler symbols).

- **Aggregate AGP test results into JSON, Markdown, and standalone HTML**:
  ```bash
  autoshot report \
    --results-dir "app/build/intermediates/debug/testDebugScreenshotTestDefaultTestSuite/results" \
    --generation-report "app/build/reports/autoshot/debug/generation_report.json" \
    --project-root "." \
    --json-out "app/build/reports/autoshot/debug/default/report.json" \
    --md-out "app/build/reports/autoshot/debug/default/report.md" \
    --html-out "app/build/reports/autoshot/debug/default/report.html" \
    --embed-images all \
    --module ":app" \
    --variant "debug"
  ```

- **Safely record ONLY missing baselines** (strictly refuses `VISUAL_DIFF` regressions):
  ```bash
  autoshot baseline \
    --report "app/build/reports/autoshot/debug/default/report.json" \
    --record-missing \
    --project-root "." \
    --dry-run \
    --out "app/build/reports/autoshot/debug/default/baseline_report.json"
  ```

- **Token-aware private preview fixer** (supports `visibility_report.txt` or `generation_report.json`):
  ```bash
  autoshot fix-visibility \
    --report "app/build/generated/autoshot/visibility_report.txt" \
    --dry-run \
    --out "app/build/reports/autoshot/visibility_fix_report.json"
  ```

---

## 3. Writing Screenshot Tests Manually (Without AutoShot)

Hand-written tests live in `src/<suiteName>/kotlin/` (default `src/screenshotTest/kotlin/`) and coexist safely with AutoShot-generated tests (AutoShot never deletes files without its `// Generated by AutoShot. Do not edit manually.` header).

Required annotations on a top-level test function:
1. `@com.android.tools.screenshot.PreviewTest`
2. `@androidx.compose.runtime.Composable`
3. A Compose preview annotation (e.g., `@Preview` or `@PreviewLightDark`)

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

---

## 4. Gradle Validation & Baseline Commands

```bash
# Record/update all reference goldens (explicit full baseline refresh)
./gradlew :<module>:updateDebugScreenshotTestDefaultTestSuite

# Validate screenshots (automatically runs reportDebugScreenshotTestDefaultTestSuite via finalizedBy)
./gradlew :<module>:testDebugScreenshotTestDefaultTestSuite

# Safely record ONLY missing baselines from the latest report.json (refuses visual regressions)
./gradlew :<module>:recordMissingDebugScreenshotTestDefaultBaselines
```
