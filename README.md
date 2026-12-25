# Aegiscope

**Aegiscope by 0sn1s.in**  
**Created by Raghavendra Kumar VS**

A local-first Android application intelligence, privacy assessment and network protection app.

## Version 2.1.0 release candidate

This branch is the 2.1.0 release candidate, based on the 1.1 feature set and the 2.0 network-monitoring implementation. It includes selected-app forwarding and explicit VPN lifecycle validation. It is not a stable release until the emulator instrumentation suite passes and physical-device connectivity, app attribution, VPN revocation and network-transition checks are completed.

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
- **Monitor mode (2.1.0 RC):** routes selected applications through Firestack and forwards their traffic while recording connection and visible DNS metadata.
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
- The default no-key feeds are CERT Polska's Warning List of phishing domains, Feodo Tracker's recommended botnet C2 IP blocklist and Spamhaus DROP IPv4/IPv6 network ranges. They are downloaded directly from the providers; no Aegiscope backend or user account is involved.
- CERT Polska domains and their subdomains are matched locally according to the source's published rules; parent domains are not matched. Its Warning List is refreshed on a separate 15-minute best-effort WorkManager schedule, matching CERT Polska's recommendation as closely as Android permits.
- Spamhaus DROP ranges are matched locally using CIDR prefix matching. Its source timestamp and copyright/attribution text are retained with the local feed revision; downloads are throttled to no more than once per day.
- Feodo Tracker's recommended IP list is downloaded directly and refreshed by the configured WorkManager schedule. The feed is provided by abuse.ch under CC0 terms; its published timestamp is validated, snapshots older than 48 hours are rejected, and indicator expiry is based on the source timestamp.
- CERT Polska's Warning List is publicly available for any purpose, including commercial use. Aegiscope identifies the source without implying endorsement or partnership.
- WorkManager queues an initial feed download on first launch when network connectivity is available, then schedules network-constrained refreshes at the selected interval. Android battery/network policies can delay background execution.
- Optional ThreatFox and URLhaus sources remain available for advanced users who provide their own abuse.ch key. The key is encrypted with AES-GCM using an Android Keystore-generated key. These providers have separate authentication, fair-use and commercial-use conditions.
- The matcher supports exact domain/IP indicators and IPv4/IPv6 CIDR ranges. URL paths, file hashes and IP:port values are not matched by the current network monitor.
- Each provider is updated independently. Failed, malformed or empty responses do not replace the previous valid indicator data. Feed status and last successful update are shown in the Threat Protection screen.
- Provider credits and links are displayed in the app. Spamhaus DROP requires attribution to The Spamhaus Project and must not be downloaded more than once per day.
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

The GitHub Actions artifact is named `Aegiscope-2.1.0-rc1-debug` for this build.


### Stable CI debug signing
GitHub Actions installable APKs use a persistent project development signing key. Configure the four repository Actions secrets described in [CI debug signing](docs/CI-DEBUG-SIGNING.md). Existing APKs signed by earlier ephemeral runners require a one-time uninstall before installing the first APK signed with the persistent key.

## Third-party software

The 2.0 proof of concept includes Firestack, pinned to `com.celzero:firestack:d56e399fd5@aar`, under the Mozilla Public License 2.0. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [LICENSES/MPL-2.0.txt](LICENSES/MPL-2.0.txt). No Firestack source files have been modified.

## Internet connectivity and privacy
- An internet connection is required to download and update the default Feodo Tracker and Spamhaus DROP threat feeds. No account or API key is required for these feeds. Optional ThreatFox and URLhaus updates require a personal abuse.ch key.
- Feed updates are the app's intended internet dependency. Application intelligence, privacy assessment, network monitoring, matching against indicators already downloaded, and network protection are processed locally on the Android device. Previously downloaded indicators remain available for offline matching.
- Feed providers may receive standard connection metadata when Aegiscope requests updates, such as the public IP address, request time and client information exposed by the connection. The exact metadata depends on the network and HTTP client behaviour.
- Aegiscope does not upload installed-app inventory, monitored network traffic, DNS queries, observed destination IPs, IOC matches or device activity to Aegiscope or feed-provider servers.
- Aegiscope does not operate a remote VPN server and does not use analytics, advertising trackers or telemetry.
- Do not submit signing keys, passwords, API tokens or sensitive device diagnostics to public issues. Report security concerns privately to the repository maintainer.

## Licence
No open-source licence has been selected for Aegiscope itself. The Firestack component remains separately governed by MPL-2.0.


## 2.0.10 development changes

- Set the physical underlying Android network on the VPN Builder before establishing the VPN interface. The prior ordering set this after establish and therefore did not configure the created VPN's underlay.
- Record receipt of Monitor-start and Stop service actions, plus VPN interface establishment, in the local diagnostics log.
- Diagnostics export now includes app version, Monitor active state, mode and last service error, even when no lifecycle log file exists. This helps distinguish an old installation from a service-start or logging failure.

## 2.0.9 development changes

- Removed the synchronous wait for Android's VPN-network disappearance from inside the VPN service. Stop now completes after Firestack, the TUN descriptor and local worker resources are released; Android can tear down the VPN network as the service exits, avoiding a service/network-release wait cycle.
- Added local stop-stage diagnostics to distinguish Firestack disconnect timeout, TUN descriptor closure and worker cleanup.
- Increased summary metric tile height and reserved two lines for metric labels so “Apps · special access” is fully visible.
- Added additional bottom content spacing and bounded app-name/subtitle wrapping to prevent text from being hidden near the fixed navigation bar.

## 2.0.8 development changes
- Adds local-only Monitor forwarding diagnostics export from Settings. The report records VPN lifecycle and socket/network binding outcomes without recording packet contents, DNS names, destination addresses or application names.
- Improves upstream socket handling: a successfully protected socket can continue using Android's default underlying network if explicit network binding fails.
- Stops Monitor automatically when both socket protection and explicit upstream binding fail, then attempts to release the VPN to restore normal connectivity.
- Declares the selected physical underlay to Android's VPN service and records Monitor startup and shutdown outcomes.
- This build remains subject to physical-device validation; CI success does not establish that all device/network combinations forward traffic correctly.
