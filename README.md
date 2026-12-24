# Aegiscope

**Aegiscope by 0sn1s.in**  
**Created by Raghavendra Kumar VS**

A local-first Android application intelligence, privacy assessment and network protection app.

## Capabilities in 1.1

### Application intelligence
- Inventories installed applications using Android PackageManager.
- Classifies applications into Known AI package, Probable AI, AI/ML components and Not identified.
- Uses an exact-package catalogue, conservative app-name/package heuristics and exposed manifest component indicators.
- Provides search and classification filters.

### Privacy intelligence
- Reviews selected sensitive permissions and distinguishes declared permissions from granted permissions.
- Displays supported Android special-access indicators, including accessibility, notification access, usage access, overlays and all-files access where available.
- Provides an explainable access-footprint indicator. This is not a malware verdict and does not prove that an app used a permission or transmitted data.

### Per-app data usage
- Displays Android-reported Wi-Fi and mobile data totals for an individual app over the last 30 days.
- Requires the user to grant Usage Access in Android Settings.
- Values may be delayed or rounded by Android. They show traffic volume attributed to an app, not destinations, payload contents or sensitive-data transmission.

### Network protection
- Lets the user select applications whose network traffic should be blocked.
- Includes an explicitly confirmed emergency mode.
- Uses Android VpnService as a local drop-only firewall. It does not forward traffic through a remote VPN server and does not currently provide passive connection monitoring, DNS inspection or IOC detection.
- The firewall can interrupt connectivity for selected applications while active. It must not be treated as a safety-critical kill switch until physical-device validation is complete.

## Product and privacy principles
- Local-first operation; no account or cloud dependency is required for the implemented features.
- No analytics or remote application-inventory upload in this build.
- App classification is evidence-based and communicates uncertainty.
- A permission grant is not treated as proof of access or data transmission.
- Network blocking is opt-in and requires explicit user selection.

## Important limitations
- Known AI classification is a package identifier match, not cryptographic publisher verification.
- Probable AI classification is heuristic and can produce false positives or miss AI functionality embedded in an app.
- Manifest ML indicators suggest a possible capability; they do not prove active use or establish that an app is an AI product.
- Android permission, special-access and usage-statistics visibility varies by OS version and device manufacturer.
- Data usage depends on Android's NetworkStats reporting and Usage Access permission.
- The current VPN is a drop-only firewall, not a traffic-forwarding monitor. It does not inspect encrypted traffic or identify DNS queries.
- The repository currently produces a debug APK. It is not a production-signed Play Store package.

## Technical baseline
- Kotlin Android application with native Android views.
- Android PackageManager, supported permission/AppOps/settings APIs and NetworkStatsManager.
- Android VpnService for selected-application packet dropping.
- SharedPreferences for selected-app and firewall state.
- JUnit unit tests.
- GitHub Actions runs unit tests, assembles a debug APK and publishes the APK with a SHA-256 checksum.

## Build

Requirements: Java 17, Android SDK 35, Gradle 8.9.

```bash
gradle --no-daemon clean testDebugUnitTest assembleDebug
```

APK output:

```
app/build/outputs/apk/debug/app-debug.apk
```

The GitHub Actions artifact for this version is named `Aegiscope-1.1-debug`. It contains the installable debug APK and its SHA-256 checksum.

## Validation and next development phase

Version 1.1 is the current feature baseline. Physical-device validation is still required, particularly for VPN lifecycle, selected and unselected app connectivity, IPv4/IPv6, DNS behaviour, revocation, OEM background restrictions and Usage Access reporting.

The planned 2.0 working base will introduce a proper VPN traffic-forwarding architecture, per-app network observation, visible DNS metadata where technically available, local IOC matching and in-app IOC feed updates. Those capabilities are not included in 1.1.

## Privacy and security
Do not submit personal device inventories, signing keys, passwords, API tokens or sensitive diagnostic output to public issues. Report security concerns privately to the repository maintainer.

## Licence
No open-source licence has been selected. Until one is added, do not assume the code is licensed for reuse or redistribution.
