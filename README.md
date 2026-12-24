# Aegiscope

**Aegiscope by 0sn1s.in**  
**Created by Raghavendra Kumar VS**

A local-first Android application intelligence, privacy assessment and network protection app.

## Version 2.0 development baseline

This branch is the 2.0 working line, based on the 1.1 feature set. It adds a proof-of-concept selected-app network monitoring mode using the Firestack userspace TUN engine. It is not yet a release candidate and has not passed physical-device validation.

### Application intelligence
- Inventories installed applications using Android PackageManager.
- Classifies applications into Known AI package, Probable AI, AI/ML components and Not identified.
- Uses an exact-package catalogue, conservative app-name/package heuristics and exposed manifest component indicators.
- Provides search and classification filters.

### Privacy intelligence
- Reviews sensitive declared/granted permissions and Android special access.
- Provides an explainable access-footprint indicator. This is not a malware verdict and does not prove that an app used a permission or transmitted data.

### Per-app data usage
- Displays Android-reported Wi-Fi and mobile data totals for an individual app over the last 30 days.
- Requires user-granted Usage Access.
- Values may be delayed or rounded. They show traffic volume attributed to an app, not destinations, payload contents or sensitive-data transmission.

### Network protection
- **Firewall mode:** local drop-only VPN that blocks selected apps or all routed applications in emergency mode.
- **Monitor mode (2.0 POC):** routes selected applications through Firestack and forwards their traffic while recording connection and visible DNS metadata.
- Only one Android VPN can be active per user/profile; firewall and monitor modes replace one another.
- Upstream sockets are protected and bound to the active Android Network to avoid VPN routing loops.
- A bounded in-memory event timeline is shown in the Network Protection screen.

### Network monitoring event model
- DNS query and response callbacks where the query passes through the monitor.
- Destination IP and port metadata.
- TCP connection attempts; an established event is emitted only when Firestack reports positive TCP SYN/ACK round-trip evidence.
- UDP is recorded as datagrams, not as an established connection.
- App UID/package attribution is used when available. Ambiguous attribution remains unknown or selected-app-group.

### Threat intelligence and local IOC feeds
- ThreatFox and URLhaus community feeds are downloaded directly by the Android app; observed device traffic, app inventory and network events are never uploaded to providers.
- A personal free abuse.ch Auth-Key is required for these authenticated community APIs. The user enters the key once in the IOC Feed Manager; Aegiscope encrypts it with AES-GCM using an Android Keystore-generated key. No shared credential is embedded in the APK or repository.
- WorkManager schedules a network-constrained refresh every 6 hours and supports a manual Update Now action. Android battery/network policies can delay background execution.
- ThreatFox uses its rolling 7-day recent-IOC API. Indicators are merged incrementally and retain a source-derived 180-day expiry boundary; expired records are pruned from the local database.
- URLhaus uses its authenticated recent CSV export. Aegiscope extracts hostnames/IPs only from currently online malware-distribution URLs and applies the export's 30-day recency window.
- Only exact-match domain, IPv4 and IPv6 indicators are imported. URL paths, hashes, IP:port values and other unsupported indicator types are not matched by the current network monitor.
- Each provider is updated independently. Failed, malformed or empty responses do not replace the previous valid indicator data. Feed status, last successful update and errors are shown in the IOC Feed Manager.
- Community source credits and provider links are displayed in the app. ThreatFox is operated by abuse.ch; URLhaus is operated by abuse.ch in partnership with Spamhaus. Feodo Tracker is acknowledged as an additional community source but is not an active ingestion source in this build.
- Community API access is subject to provider fair-use terms; commercial or for-profit usage may require an enhanced subscription. Review provider terms before public/commercial distribution.
- CSV import remains available as an advanced/manual option; it is not required for normal feed operation.

## Important visibility and accuracy limits
- DNS names are visible only when the query passes through the monitor. DNS over HTTPS, DNS over TLS and DNS over QUIC conceal query names.
- TLS payloads are not decrypted and no TLS man-in-the-middle is performed.
- IP fragmentation and TCP stream reassembly are not fully implemented in the standalone packet/DNS parsing utilities.
- A TCP attempt is not labelled established without handshake evidence.
- AI package classification is not publisher-signature verification or proof of active AI use.
- Permission grants and usage totals do not prove access or data transmission.
- Firestack integration, app attribution, DNS routing, IPv4/IPv6, QUIC, network transitions, VPN revocation, battery impact and throughput still require physical-device validation.
- This branch produces a debug APK only. It is not a production-signed Play Store package.

## Technical baseline
- Kotlin Android application with native Android views.
- Android PackageManager, supported permission/AppOps/settings APIs and NetworkStatsManager.
- Android VpnService with Firestack `d56e399fd5` for the 2.0 forwarding proof of concept.
- Bounded in-memory network event journal, SQLite-backed IOC database, CSV importer and exact-match IOC engine.
- JUnit tests for access footprint, packet/DNS parsing, IOC normalization and TCP handshake state.
- GitHub Actions runs unit tests, assembles a debug APK and publishes the APK plus SHA-256 checksum.

## Build

Requirements: Java 17, Android SDK 35, Gradle 8.9.

```bash
gradle --no-daemon clean testDebugUnitTest assembleDebug
```

APK output:

```
app/build/outputs/apk/debug/app-debug.apk
```

The GitHub Actions artifact is named `Aegiscope-2.0-debug`.


### Stable CI debug signing
GitHub Actions installable APKs use a persistent project development signing key. Configure the four repository Actions secrets described in [CI debug signing](docs/CI-DEBUG-SIGNING.md). Existing APKs signed by earlier ephemeral runners require a one-time uninstall before installing the first APK signed with the persistent key.

## Third-party software

The 2.0 proof of concept includes Firestack, pinned to `com.celzero:firestack:d56e399fd5@aar`, under the Mozilla Public License 2.0. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [LICENSES/MPL-2.0.txt](LICENSES/MPL-2.0.txt). No Firestack source files have been modified.

## Internet connectivity and privacy
- An internet connection is required to download and update supported threat-intelligence feeds (currently ThreatFox and URLhaus). A personal abuse.ch Auth-Key is required for these provider APIs.
- Feed updates are the app's intended internet dependency. Application intelligence, privacy assessment, network monitoring, matching against indicators already downloaded, and network protection are processed locally on the Android device. Previously downloaded indicators remain available for offline matching.
- Feed providers may receive standard connection metadata when Aegiscope requests updates, such as the public IP address, request time and client information exposed by the connection. The exact metadata depends on the network and HTTP client behaviour.
- Aegiscope does not upload installed-app inventory, monitored network traffic, DNS queries, observed destination IPs, IOC matches or device activity to Aegiscope or feed-provider servers.
- Aegiscope does not operate a remote VPN server and does not use analytics, advertising trackers or telemetry.
- Do not submit signing keys, passwords, API tokens or sensitive device diagnostics to public issues. Report security concerns privately to the repository maintainer.

## Licence
No open-source licence has been selected for Aegiscope itself. The Firestack component remains separately governed by MPL-2.0.
