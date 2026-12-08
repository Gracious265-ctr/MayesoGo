# Android dependencies

Pinned in `gradle/libs.versions.toml`. This is the stack the app actually
builds with, not just an intention.

| Area | Library | Version |
| --- | --- | --- |
| Build | AGP | 9.5.3 |
| Build | Gradle wrapper | 9.6.0 |
| Build | Kotlin / Compose compiler | 2.2.10 |
| Build | KSP | 2.2.10-2.0.2 (pinned by AGP 9.5) |
| Compose | BOM | 2026.02.01 |
| Compose | Material 3, UI, tooling | from the BOM |
| Navigation | `navigation-compose` | 2.8.0 |
| Lifecycle | `lifecycle-viewmodel-compose` | 2.8.4 |
| DI | Hilt | 2.60.1 |
| DI | `hilt-navigation-compose` | 1.2.0 |
| Local data | Room | 2.7.2 |
| Background | WorkManager | 2.9.1 |
| Location | Play Services Location | 21.3.0 |
| QR | ML Kit barcode scanning | 17.3.0 |
| QR | CameraX | 1.3.4 |
| Network | Retrofit / converter-gson | 2.11.0 |
| Network | OkHttp logging interceptor | 4.12.0 |

Package name: `com.mayesogo.app` | minSdk 26 | compileSdk 37.

Permissions: `INTERNET`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`
(Android 12+ requires coarse and fine together), `CAMERA`. Backups are disabled
(`android:allowBackup="false"`). Use `window.setFlags(FLAG_SECURE)` on the exam
screen.

## Build notes

- AGP 9 uses built-in Kotlin. KSP 2.2.10-2.0.2 still registers generated
  sources through `kotlin.sourceSets`, so `gradle.properties` keeps
  `android.disallowKotlinSourceSets=false`. Remove it after moving to a KSP
  release that supports AGP 9 built-in Kotlin directly.
- Room 2.6.1 cannot run under the KSP2 compiler that AGP 9.5 requires
  (`unexpected jvm signature V`). Room 2.7.2 is the first KSP2-compatible
  release and is the version used here.
- Versions are not upgraded without a build reason; see `AGENTS.md`.
