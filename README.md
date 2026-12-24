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

### IOC correlation status
- The local exact-match matcher supports normalized domain, IPv4 and IPv6 indicators with expiry handling.
- A local SQLite IOC database stores normalized domain, IPv4 and IPv6 indicators with source metadata and expiry handling.
- Users can manually import a validated CSV file from Settings or Network Protection. Required columns: `type,value`; optional columns: `category,severity,confidence,source,expires_at_epoch`.
- CSV import is bounded to 4 MB / 100,000 indicators, rejects malformed or invalid rows, and replaces the previous user-import snapshot transactionally so failed imports do not destroy the last known-good data.
- The monitor loads active local indicators when it starts and performs exact local matches. The database is empty until the user imports a feed.
- Automated provider ingestion, secure API-key storage, scheduled refresh and STIX import are not implemented yet. Do not interpret the current POC as providing automatically refreshed threat intelligence.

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

## Third-party software

The 2.0 proof of concept includes Firestack, pinned to `com.celzero:firestack:d56e399fd5@aar`, under the Mozilla Public License 2.0. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [LICENSES/MPL-2.0.txt](LICENSES/MPL-2.0.txt). No Firestack source files have been modified.

## Privacy and security
- App inventory, network events and IOC matching remain local in the current implementation.
- No observed domains, destination IPs or application inventory are sent to threat-intelligence providers.
- Feed update networking will be added separately and must not upload observed traffic.
- Do not submit signing keys, passwords, API tokens or sensitive device diagnostics to public issues. Report security concerns privately to the repository maintainer.

## Licence
No open-source licence has been selected for Aegiscope itself. The Firestack component remains separately governed by MPL-2.0.
