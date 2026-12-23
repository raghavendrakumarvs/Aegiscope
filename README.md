# Aegiscope

**Android Application Intelligence & Privacy Firewall**

Aegiscope is an Android application that helps users identify known and probable AI apps, review sensitive permissions and Android special access, and optionally block selected apps' network traffic through a local VPN-based firewall.

> **Current status:** Initial rebuild in progress. The `rebuild/android-foundation` branch contains the first implementation of the app inventory, AI package classification, permission assessment, privacy exposure indicator, and local drop-only VPN service. It requires successful CI build and hands-on Android testing before it can be considered a release.

## Features in the current implementation

- Installed application inventory using Android PackageManager, with application icons, search and classification filters.
- Known AI package catalogue and probable AI name/package-token matching.
- Separate system-app and user-app identification.
- Sensitive permission review, showing declared permissions separately from currently granted permissions.
- Special-access indicators for accessibility, notification access, usage access, overlays and all-files access, where Android exposes the state.
- Explainable privacy exposure indicator based on granted permissions and enabled special access.
- User-selected per-application network blocking through Android `VpnService`.
- Redesigned dark navy and teal interface with dashboard cards, app-level assessment views and bottom navigation.
- Aegiscope-branded launcher icon.
- Local-only, drop-only packet handling: packets routed into the tunnel are discarded rather than forwarded to a remote VPN server.
- Local preferences for selected applications; no analytics or remote inventory upload in this initial build.

## Important interpretation notes

- A package in the known AI catalogue is a package-identifier match. The current implementation does not verify the publisher's signing certificate.
- A probable AI classification is heuristic and may produce false positives or miss AI functionality embedded in unrelated apps.
- A declared permission is not necessarily granted.
- A granted permission or enabled special access does not prove that an application used it or transmitted data.
- The privacy access-footprint score is an illustrative indicator, not a validated malware score or proof of malicious activity. System applications may legitimately request broad access; a high score is not evidence of malicious activity.
- Special-access visibility differs by Android version and OEM.
- Firewall behaviour, including IPv4/IPv6 handling, selected-app routing, lifecycle recovery and leakage resistance, must be validated on physical devices before relying on it.

## Architecture

| Component | Responsibility |
|---|---|
| `AppScanner.kt` | Installed-app inventory, AI classification, permission and special-access inspection |
| `AppInfo.kt` | Application assessment model and privacy exposure calculation |
| `MainActivity.kt` | Dashboard, application assessment, settings and firewall controls |
| `OfflineVpnService.kt` | Local VPN lifecycle and drop-only packet loop |

## Build

The project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Gradle 8.9, Java 17 and Android SDK 35.

To build locally with Gradle 8.9 installed:

```powershell
gradle --no-daemon clean testDebugUnitTest assembleDebug
```

The installable debug APK is generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions builds the APK and uploads it as a workflow artifact. See the [Android build workflow](.github/workflows/android-build.yml).

## Project branches

- `main`: project identity, methodology and roadmap.
- `rebuild/android-foundation`: initial Android implementation under active development.

## Planned work

1. Build and resolve compiler/test issues.
2. Improve AI catalogue coverage, evidence and false-positive testing.
3. Refine permission and special-access interpretation.
4. Improve application filters, detail explanations and report export.
5. Thoroughly test VPN lifecycle, IPv4/IPv6, app selection and network leakage on physical devices.
6. Add screenshots, release notes, dependency notices and a selected open-source licence.

## Privacy and security

Aegiscope is designed to process installed-app inventory and permission information locally. Do not submit personal device inventories, signing keys, passwords, API tokens or sensitive diagnostic output to public issues.

## License

No open-source licence has been selected yet. Until one is added, do not assume that the code is licensed for reuse or redistribution.
