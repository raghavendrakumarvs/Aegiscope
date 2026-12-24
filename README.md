# Aegiscope

**Aegiscope by 0sn1s.in**  
**Created by Raghavendra Kumar VS**

An Android application intelligence and privacy platform with three equally important capabilities:

- **Application Intelligence** — discover installed applications and identify known or probable AI-related packages.
- **Privacy Intelligence** — review sensitive declared/granted permissions and Android special access, with explainable access-footprint indicators.
- **Network Protection** — selectively restrict network connectivity for user-selected applications through a local Android VPN firewall.

## Product principles

- Local-first processing; no account or cloud dependency.
- Application classification, privacy assessment and network protection are independent capabilities.
- AI classification is evidence-based and explicitly communicates uncertainty.
- Permission grants are not treated as proof of access or data transmission.
- Network blocking is opt-in and requires explicit user selection.
- No analytics or remote application-inventory upload in this build.

## Current implementation

- Installed application inventory through Android PackageManager.
- Real installed application icons, package names and system/user classification.
- Search and filters for known AI, probable AI and not-identified applications.
- Maintained exact-package AI catalogue plus conservative package/name heuristics.
- Sensitive permission review, distinguishing declared and granted permissions.
- Special-access indicators for accessibility, notification access, usage access, overlays and all-files access where exposed by Android.
- Explainable access-footprint indicator; not a malware score.
- Dedicated Privacy Intelligence screen for applications with reviewed sensitive access.
- Dedicated Network Protection screen for selecting applications to block. Block selection is not part of the general app inventory.
- Local selected-app state and Android VpnService drop-only packet handling.
- Explicitly confirmed emergency mode that routes all applications (except the VPN-owning app, as enforced by Android) into the drop-only tunnel.
- Verified exact-package classification for Indus by Sarvam (ai.sarvam.indus), plus expanded probable-AI name/package indicators.
- Adaptive Aegis Mark launcher icon.
- Product attribution: Aegiscope by 0sn1s.in; Created by Raghavendra Kumar VS.

## Important limitations

- A known AI classification is a package identifier match, not cryptographic publisher verification.
- Probable AI classification is heuristic and can produce false positives or miss embedded AI functionality.
- A declared permission is not necessarily granted. A granted permission does not prove that it was used.
- Special-access visibility and semantics vary by Android version and device manufacturer.
- The firewall is a local, drop-only VPN tunnel. It does not inspect encrypted traffic or forward packets to a remote VPN server.
- The current firewall implementation requires physical-device validation for IPv4, IPv6, DNS, VPN revocation, lifecycle recovery, app exclusions and OEM background restrictions. Do not rely on it as a safety-critical kill switch until those tests pass.
- This repository build is a debug APK for evaluation. It is not a production-signed release.

## Technical baseline

- Kotlin and Android native UI components.
- Android PackageManager and supported permission/AppOps/settings APIs.
- Android VpnService for local selected-application packet dropping.
- SharedPreferences for selected-app and firewall state in the current implementation.
- JUnit unit tests for exposure-footprint calculation.
- GitHub Actions builds and tests the debug APK and publishes an APK plus SHA-256 checksum.

The current UI implementation uses native Android views. A Jetpack Compose migration is a planned architecture improvement, not a claim about the current build.

## Build

Requirements: Java 17, Android SDK 35, Gradle 8.9.

```bash
gradle --no-daemon clean testDebugUnitTest assembleDebug
```

APK output:

```
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions uploads the APK and checksum as the `Aegiscope-0.3.2-debug` artifact.

## Development and validation priorities

1. Validate app inventory coverage and package visibility across Android versions.
2. Expand the AI catalogue with documented evidence and regression tests.
3. Verify permission and special-access accuracy across supported OEMs.
4. Test VPN selection, update/stop, revocation and recovery.
5. Verify IPv4, IPv6 and DNS behaviour and confirm that unselected apps retain connectivity.
6. Improve automated UI, accessibility and device-compatibility tests.
7. Migrate the presentation layer to Jetpack Compose after behaviour is covered by tests.
8. Prepare a separately signed release build after physical-device validation.

## Privacy and security

Do not submit personal device inventories, signing keys, passwords, API tokens or sensitive diagnostic output to public issues. Report security concerns privately to the repository maintainer.

## Licence

No open-source licence has been selected. Until one is added, do not assume the code is licensed for reuse or redistribution.
