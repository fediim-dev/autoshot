# Repository Rules

## Release Policy (Mandatory)

Every non-SNAPSHOT release of AutoShot (published to `https://maven.fediim.dev/releases`, Maven Central, or GitHub Packages) MUST have:

1. **Matching version metadata**: `VERSION_NAME` in `gradle.properties` and `build-logic/gradle.properties` (and `DEFAULT_PROCESSOR` / `DEFAULT_ANNOTATION` in `AutoShotConventionPlugin.kt`) must match the release version and must not end with `-SNAPSHOT`.
2. **Matching Git tag**: An annotated Git tag `v<VERSION_NAME>` pushed to GitHub pointing to the exact commit being released. Never trigger production publishing (`target=prod`) from an untagged commit.
3. **GitHub Release**: A corresponding GitHub Release for `v<VERSION_NAME>` containing the release JARs (including `autoshot-processor-<VERSION_NAME>-standalone.jar`), marked as pre-release for `-alpha` / `-beta` / `-rc` versions, with `Formula/autoshot.rb` updated to match.

## Public Documentation Policy

- Public documentation (`README.md`, skills, examples) must reference `https://maven.fediim.dev/releases` as the Fediim Maven repository.
- Never expose internal Reposilite hostnames, Tailscale addresses, or internal dev snapshot URLs in public documentation.
