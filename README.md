# AutoShot

AutoShot automates generating, validating, triaging, and reporting screenshot tests for Android Compose applications using AGP 9.5+'s native Compose Screenshot Test Suites (`android.testOptions.screenshotTests`):
1. A compiler-agnostic **CLI Processor** with strict exit codes and subcommands (`generate`, `report`, `baseline`, `fix-visibility`).
2. A **KSP Processor** that runs during compilation and outputs v2 metadata (`autoshot_metadata.txt`) in `finish()` without out-of-band file writes.
3. A **Gradle Plugin** that configures AGP's screenshot test suite, wires generated wrappers directly into the suite's generated source directory, and automatically produces unified **JSON**, **Markdown**, and **self-contained HTML** reports.

---

## Visual Overview

### Failure Triage & Visual Diff HTML Report
AutoShot's standalone HTML report embeds Reference, Actual, and Pixel Diff PNGs directly (zero external assets), classifies every outcome (`VISUAL_DIFF`, `MISSING_BASELINE`, `RENDER_ERROR`, `PASS`), collapses long stack traces behind a toggle, and surfaces an explicit `Action` recommendation for CI/AI agents:

![AutoShot HTML Report showing visual diff, collapsed render crash, and missing baseline](docs/images/report-failures.png)

### Passing Validation Run
Every `test<Variant>ScreenshotTestDefaultTestSuite` execution is automatically finalized by `report<Variant>ScreenshotTestDefaultTestSuite` with live status filters, search, and generation coverage metrics (discovered, ignored `@IgnorePreview`, and skipped `private` previews):

![AutoShot HTML Report passing validation run](docs/images/report-pass.png)

### Rendered Compose Screenshot Test Samples
AutoShot generates `@PreviewTest` wrappers for `@Preview`, `@PreviewLightDark`, `@PreviewParameter`, custom preview meta-annotations, and `@PreviewWrapper`:

| `@PreviewWrapper` (`SamplePreviewWrapper`) | `@PreviewLightDark` (Light) | `@PreviewLightDark` (Dark) | Pixel Diff Output |
| :---: | :---: | :---: | :---: |
| ![PreviewWrapper render](docs/images/sample-preview-wrapper.png) | ![Light theme preview](docs/images/sample-preview-light.png) | ![Dark theme preview](docs/images/sample-preview-dark.png) | ![Pixel diff render](docs/images/sample-visual-diff.png) |

---

## Dual-Mode Architecture

### 1. KSP Mode (Default, compiler-integrated)
* **How it works**: KSP scans code for `@Preview` and custom meta-annotations during compilation and emits `autoshot_metadata.txt` (including discovered previews, private violations, `@IgnorePreview` entries, and diagnostics). `generate<Variant>ScreenshotWrappers` then reads this metadata to generate top-level `@PreviewTest` wrappers and `generation_report.json`.
* **Benefit**: 100% accurate symbol resolution (including wildcard imports, type aliases, and custom annotations from external libraries).

### 2. Standalone Mode (Independent scan)
* **How it works**: Set `autoshot { useKsp.set(false) }` (or `-Pautoshot.disableKsp=true`). `generate<Variant>ScreenshotWrappers` scans raw Kotlin source files directly using AutoShot's built-in lexer/parser without touching or disabling other KSP processors (such as Room or Hilt) in the module.
* **Benefit**: Fast execution with zero KSP overhead for AutoShot.

---

## Getting Started

### 1. Configure Repositories (`settings.gradle.kts`)
Released versions (`dev.fediim:*` and the `dev.fediim.plugin.autoshot` Gradle plugin) are publicly available from **Fediim Maven** (`https://maven.fediim.dev/releases`, public read, no credentials required). Add it to both `pluginManagement` and `dependencyResolutionManagement`:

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
        // mavenLocal() // Optional: for local development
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
        // mavenLocal() // Optional: for local development
    }
}
```

For `-SNAPSHOT` builds hosted on GitHub Packages (`https://maven.pkg.github.com/fediim-dev/autoshot`), supply credentials via `ORG_GRADLE_PROJECT_GitHubPackagesUsername` and `ORG_GRADLE_PROJECT_GitHubPackagesPassword` (`read:packages` scope):

```kotlin
maven {
    name = "GitHubPackages"
    url = uri("https://maven.pkg.github.com/fediim-dev/autoshot")
    credentials(PasswordCredentials::class)
}
```

### 2. Enable Experimental Screenshot Test Suites (`gradle.properties`)
Add both Android Screenshot Test Suite flags (AGP 9.5+ integrates screenshot testing via native test suites; the standalone `com.android.compose.screenshot` plugin is no longer required):
```properties
android.experimental.enableScreenshotTest=true
android.experimental.testSuiteSupport=true
```

### 3. Configure Version Catalog (`libs.versions.toml`)
Configure AGP 9.5+, the screenshot validation API/engine version, and the AutoShot plugin:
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

### 4. Apply the Plugin

**Module-level `build.gradle.kts`** (no root `com.android.compose.screenshot` plugin needed):
```kotlin
plugins {
    alias(libs.plugins.android.application) // or android.library
    alias(libs.plugins.fediim.autoshot)
}

autoshot {
    // Set to false to use Standalone mode (default is true if KSP is on classpath)
    useKsp.set(true)

    // Optional: Fully qualified class names of custom preview annotations (Standalone mode)
    customAnnotations.set(listOf("com.example.feature.MyCustomPreview"))

    // Optional AGP test suite overrides:
    // suiteName.set("screenshotTest")
    // engineVersion.set("0.0.1-alpha18")
    // targetVariants.set(listOf("debug")) // auto-resolves flavorDebug variants when flavors exist
    // imageDifferenceThreshold.set(0.01f)

    // Optional autonomous agent & reporting controls:
    // strict.set(false)
    // failOnPrivatePreviews.set(false)
    // writeToSourceSet.set(false) // default: compiles directly from build/generated/autoshot/<variant>/kotlin
    // autoRecordMissingBaselines.set(false) // opt-in: promotes ONLY MISSING_BASELINE entries
    // embedHtmlImages.set("all") // "all" | "failures" | "none"
    // reportOutputDir.set(layout.buildDirectory.dir("reports/autoshot"))
}
```

---

## Gradle Tasks & Unified Reports

### 1. Generate Test Wrappers
```bash
./gradlew :<module>:generateDebugScreenshotWrappers
```
Generates `@PreviewTest` wrappers under `build/generated/autoshot/<variant>/kotlin` (pruning stale AutoShot files automatically), writes `build/reports/autoshot/<variant>/generation_report.json`, and cleanly overwrites `build/generated/autoshot/visibility_report.txt`.

By default (`writeToSourceSet = false`), wrappers are registered directly into AGP's `HostJar` generated source directory so `src/screenshotTest/kotlin` stays clean for hand-written tests. If you prefer checking wrappers into source sets, set `writeToSourceSet.set(true)` or run `./gradlew :<module>:copyDebugScreenshotTests` (which prunes stale AutoShot-marked files while preserving hand-written tests).

### 2. Run Validation & Generate Reports
```bash
# Update all reference baselines (goldens into src/screenshotTestDefaultDebug/reference/)
./gradlew :<module>:updateDebugScreenshotTestDefaultTestSuite

# Validate screenshots against reference baselines
./gradlew :<module>:testDebugScreenshotTestDefaultTestSuite
```
Every validation task is automatically finalized by `report<Variant><Suite><Target>TestSuite` (even when tests fail), generating three unified reports under `build/reports/autoshot/<variant>/<target>/`:
- **`report.json`**: Machine-readable contract for AI agents and CI (`overallStatus`: `PASS | MISSING_BASELINES_ONLY | VISUAL_REGRESSION | ERROR`, `recommendedAction`: `NONE | RECORD_MISSING_BASELINES | REPORT_TO_USER | FIX_RENDER_ERRORS`, per-test classifications, and generation coverage counts).
- **`report.md`**: Concise executive Markdown report with summary counts, visual regression links, missing baselines, render errors, and skipped/ignored previews.
- **`report.html`**: Standalone self-contained HTML report with base64-embedded Reference / Actual / Diff PNGs, status filters, live search, dark/light theme support, and click-to-zoom lightbox.

### 3. Safe Missing-Baseline Recording (Agent-Safe)
```bash
# Preview which missing baselines would be recorded without writing files
./gradlew :<module>:recordMissingDebugScreenshotTestDefaultBaselines -Pautoshot.dryRun=true

# Copy rendered previews ONLY for MISSING_BASELINE entries (strictly refuses VISUAL_DIFF regressions)
./gradlew :<module>:recordMissingDebugScreenshotTestDefaultBaselines
```

### 4. Safe Preview Visibility Fix
```bash
# Dry-run preview of token-accurate private -> internal changes
./gradlew :<module>:updatePreviewVisibility -Pautoshot.dryRun=true

# Apply changes and write build/reports/autoshot/visibility_fix_report.json
./gradlew :<module>:updatePreviewVisibility
```

---

## Direct CLI Usage

### Installing the CLI

#### Via Homebrew
```bash
brew install fediim-dev/autoshot/autoshot
```

#### Via Manual Download
Download `autoshot-processor-<version>-standalone.jar` from the [releases page](https://github.com/fediim-dev/autoshot/releases) and execute it with `java -jar`.

### Exit Codes
| Code | Meaning |
|---:|---|
| `0` | Success |
| `2` | CLI usage error, unknown option, missing value, or missing input path |
| `3` | File read, parse, generation, or I/O error |
| `4` | Policy violation (`--fail-on-private-previews` or `--strict` with private previews) |
| `5` | Screenshot validation failures (`report --fail-on-failure`) |

### Subcommands

#### `generate` (default subcommand)
```bash
# Standalone source scan
autoshot generate \
  --sources "src/main/kotlin,src/debug/kotlin" \
  --output "build/generated/autoshot/debug/kotlin" \
  --custom-annotations "com.example.MyCustomPreview" \
  --visibility-report "build/generated/autoshot/visibility_report.txt" \
  --report "build/reports/autoshot/debug/generation_report.json" \
  --clean \
  --format json

# KSP metadata mode
autoshot generate \
  --metadata "build/generated/ksp/debug/resources/autoshot_metadata.txt" \
  --output "build/generated/autoshot/debug/kotlin" \
  --visibility-report "build/generated/autoshot/visibility_report.txt" \
  --report "build/reports/autoshot/debug/generation_report.json" \
  --clean
```

#### `report`
```bash
autoshot report \
  --results-dir "app/build/intermediates/debug/testDebugScreenshotTestDefaultTestSuite/results" \
  --generation-report "app/build/reports/autoshot/debug/generation_report.json" \
  --project-root "." \
  --json-out "app/build/reports/autoshot/debug/default/report.json" \
  --md-out "app/build/reports/autoshot/debug/default/report.md" \
  --html-out "app/build/reports/autoshot/debug/default/report.html" \
  --embed-images all \
  --fail-on-failure
```

#### `baseline`
```bash
autoshot baseline \
  --report "app/build/reports/autoshot/debug/default/report.json" \
  --record-missing \
  --project-root "." \
  --dry-run \
  --out "app/build/reports/autoshot/debug/default/baseline_report.json"
```

#### `fix-visibility`
```bash
autoshot fix-visibility \
  --report "app/build/generated/autoshot/visibility_report.txt" \
  --dry-run \
  --out "app/build/reports/autoshot/visibility_fix_report.json"
```

---

## Writing Composables for AutoShot

The generator searches for top-level `@Composable` functions annotated with `@Preview` or any meta-annotation (like `@PreviewLightDark` or custom annotations).

### Requirements
* **Visibility**: Preview functions must not be `private` so generated wrappers can call them.
* **Top-level non-generic**: Member functions inside classes/objects, extension functions, generic previews, and previews requiring non-`@PreviewParameter` arguments without defaults are skipped with structured diagnostics.
* **`@PreviewWrapper`**: Preserved automatically (along with its `PreviewWrapperProvider` import) in both KSP and Standalone modes when combined with `@Preview` / `@PreviewLightDark` / custom preview annotations.
* **Excluding Previews**: Make the preview `private` or annotate it with `@IgnorePreview`.

```kotlin
@Composable
@PreviewLightDark
fun MyWidgetPreview() {
    MyWidget()
}

// Ignored because it has @IgnorePreview
@Composable
@Preview
@IgnorePreview
fun MyWidgetIgnoredPreview() {
    MyWidget()
}

// Excluded and reported in visibility_report.txt / generation_report.json
@Composable
@Preview
private fun MyWidgetPrivatePreview() {
    MyWidget()
}
```

---

## Publishing

All published artifacts share the `dev.fediim` Maven group (`fediim.dev` namespace) and `VERSION_NAME` in `gradle.properties` and `build-logic/gradle.properties`:

| Artifact | Coordinates |
|---|---|
| Annotations | `dev.fediim:autoshot-annotation:<VERSION_NAME>` |
| KSP & CLI Processor | `dev.fediim:autoshot-processor:<VERSION_NAME>` |
| Gradle Plugin | `dev.fediim:autoshot-plugin:<VERSION_NAME>` (plugin ID `dev.fediim.plugin.autoshot`) |

### Local Publishing
```bash
# Publish all artifacts to mavenLocal (~/.m2)
make publish-local
```

### CI Publishing Workflows
- **Fediim Maven (`https://maven.fediim.dev/releases`)**: Triggered on `v<VERSION_NAME>` tags (or `workflow_dispatch` targeting an existing `v<VERSION_NAME>` tag). Requires a matching Git tag pointing to the released commit, publishes non-SNAPSHOT releases to `https://maven.fediim.dev/releases`, creates the GitHub Release with release JARs, and updates `Formula/autoshot.rb`.
- **Releases (`.github/workflows/publish-release.yml`)**: Triggered on `v<VERSION_NAME>` tags (or `workflow_dispatch`). Verifies formatting, tests, and POM metadata, then publishes signed releases to **Maven Central** (gated by the `maven-central` GitHub environment), mirrors to **GitHub Packages**, creates the GitHub Release, and updates `Formula/autoshot.rb`.
- **Snapshots (`.github/workflows/publish-snapshot.yml`)**: Manual `workflow_dispatch` on `main` when `VERSION_NAME` ends in `-SNAPSHOT`. Publishes unsigned snapshots to **GitHub Packages**.

Configure the following secrets in the `maven-central` GitHub environment:
- `MAVEN_CENTRAL_USERNAME` / `MAVEN_CENTRAL_PASSWORD`
- `SIGNING_IN_MEMORY_KEY` / `SIGNING_IN_MEMORY_KEY_PASSWORD` / `SIGNING_IN_MEMORY_KEY_ID` (optional)
