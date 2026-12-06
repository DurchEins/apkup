---
description: Gradle build configuration, debug and release variants, R8 shrinking, Android Lint checks and the automated unit test suites of ApkUp.
icon: hammer
---

# Build System, R8 & Automated Tests

This page documents ApkUp's Gradle build configuration, R8 shrinking, Android Lint checks, and automated unit test suites.

## Gradle & build performance

ApkUp is built with Kotlin, Jetpack Compose and Koin. The Gradle build (`app/build.gradle.kts`) reads the SemVer fields and `VERSION_CODE` from `version.properties`.

| Setting | Purpose |
| --- | --- |
| `kotlin.incremental=true` | Kotlin incremental compilation |
| `org.gradle.caching=true` | Configuration/build caching |
| `org.gradle.parallel=true` | Parallel execution |

### Build variants

{% tabs %}
{% tab title="debug" %}
Fast iteration build without R8.

- `applicationIdSuffix = ".debug"` (`com.apkup.debug`)
- `versionNameSuffix = "-debug"`
- Isolated Compose `@Preview`s under `app/src/debug/kotlin/` (`AboutVersionBadgePreview.kt`)
{% endtab %}

{% tab title="release" %}
Full R8 code shrinking/obfuscation and resource shrinking.

- Signed via release keystore (`local.properties` locally or CI secrets in `release.yml`)
- `debug`-only previews are excluded
{% endtab %}
{% endtabs %}

## Automated test suite

The suite runs with `testDebugUnitTest` and contains 416+ unit tests.

<details>
<summary>Test classes and what they verify</summary>

| Test | Verifies |
| --- | --- |
| `SelfUpdateRepositoryTest` & `SelfUpdateTest` | SemVer 2.0.0 precedence (`alpha < beta < rc < stable`), ignoring `+` build metadata, legacy `(...)` tie-breakers, and `-build<N>` release APK asset matching |
| `PrefsTest` | `PrefSlot` defaults, persistence across backend re-instantiation, and reactive `StateFlow` emissions |
| `ChangelogBottomSheetTest` | Parses monthly accordion sections (`## Month Year`), release headers (`### Date \| Version \| Badge`), pill types (`Feature`, `Patch`, `Major`), and mandatory `> [Banner]` blocks on `.0` feature releases. Enforces formatting rules on production assets (`1.47_de.md`, `1.47_en.md`): no trailing colons on entry titles and no inline backticks in descriptions |
| `AccessibilityAuditTest` | Localization completeness across all 9 locales for accessibility strings (`theme_a11y`, `a11y_accessible_ui_*`, `a11y_sun_*`, `onboarding_mode_*`, etc.) |
| Repository, integrity & state tests | `ApkIntegrityVerifier`, `UpdatesUiState`, `SolarScheduleCalculator`, source parsers, and backup serialization |

</details>

## Static analysis & website verification

- **`lintDebug`** enforces Android resource/layout/API safety, including `UnusedResources` (preventing dead strings across 9 locales) and `RemoteViewLayout` (ensuring widget XMLs only use `RemoteViews`-supported views).
- **`website/scripts/check-a11y.mjs`** runs as part of website validation to check all 90 built HTML pages for AA/AAA contrast tokens and ARIA compliance.
