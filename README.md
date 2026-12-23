# Aegiscope

**Android Application Intelligence & Privacy Firewall**

Aegiscope helps Android users understand what their installed applications may access, review sensitive permissions and powerful special access, and control selected applications' network connectivity through a local VPN-based firewall.

> **Project status:** Early development / source recovery in progress. The first public repository commit establishes the project identity and technical direction. It is not yet a reproducible source release.

## Project goals

- Identify known and probable AI applications using transparent, explainable evidence.
- Audit declared and granted sensitive permissions separately from Android special access.
- Explain privacy exposure without claiming that a permission proves data collection, surveillance, or transmission.
- Provide user-controlled, per-application network blocking through Android's `VpnService`.
- Keep application inventory and privacy assessment local to the device unless a future feature explicitly documents otherwise.

## Core design principles

1. **Evidence over assumptions.** Distinguish verified package identity, heuristic matches, declared permissions, granted permissions, special access, and observed activity.
2. **Explainable assessments.** Every classification or risk indicator should tell users which evidence produced it.
3. **No false malware claims.** A privacy exposure score is not a malware verdict or proof of abuse.
4. **Independent modules.** AI application identification, permission assessment, and network blocking are separate functions.
5. **Local-first privacy.** Do not upload installed-app inventories or permission inventories by default.
6. **User control.** Users decide which applications to restrict and can review Android settings.

## Planned modules

| Module | Responsibility |
|---|---|
| AI application identification | Exact package records, publisher evidence, heuristic matches and confidence levels |
| Permission auditor | Requested permissions and runtime grant states |
| Special-access auditor | Accessibility, notification listener, usage access, overlay, all-files access and other supported capabilities |
| Privacy exposure assessment | Context-aware, explainable indicators; not a malware score |
| Local network firewall | User-selected application blocking through Android `VpnService` |
| Reporting | On-device assessment summary and export |

## Classification terminology

- **Identified AI application:** exact package record supported by maintained identity evidence.
- **Probable AI application:** heuristic indicators match, but identity or AI functionality is not verified.
- **AI functionality unknown:** package metadata does not establish whether the app uses AI.
- **Platform / developer component:** supporting SDK or platform software, not necessarily a user-facing AI app.

## Permission terminology

Aegiscope must distinguish:

1. Permission declared by the application.
2. Permission currently granted by Android.
3. Special access enabled by the user.
4. Resource access observed through an available Android signal.

A granted permission does not prove that the application used it or transmitted the resulting data.

## Network firewall scope

The intended firewall is a local, drop-only application network control. It does not require a remote VPN server and is not intended to forward traffic to a third-party tunnel. VPN implementation details, protocol coverage, lifecycle handling, and blocking guarantees must be documented and tested before a release is described as reliable.

## Development baseline and source recovery

The previously tested application was **AI Privacy Guard 1.0.2** (package `com.aiprivacyguard`, versionCode `9`). Its signed APK is a compiled artifact, not a complete editable Android Studio project.

An earlier prototype archive used the package `com.example.aiprivacyguard` and is not the 1.0.2 source baseline. Source recovery and comparison are therefore required before changes are made to production application code.

No claim is made that this initial repository commit contains the recovered 1.0.2 implementation.

## Planned first development milestone

**Aegiscope 1.0.3 — assessment and detection improvements**

- Recover and preserve the 1.0.2 working baseline.
- Review AI package identification accuracy and false positives.
- Implement evidence-based permission and special-access auditing.
- Introduce transparent privacy exposure indicators.
- Preserve and regression-test the existing VPN firewall behaviour.
- Add local reporting and project documentation.

## Build and contribution status

Build instructions, supported Android versions, test procedures, screenshots, and contribution guidance will be added once the recovered project structure and toolchain are verified.

Until then, this repository is a project home and roadmap, not a release-ready source distribution.

## Security and privacy reporting

Please do not publish private device inventories, personal data, API keys, signing keys, passwords, or sensitive diagnostic output in issues. A security reporting process will be documented before a production release.

## License

No open-source license has been selected yet. Until a license is added, the source and documentation remain subject to applicable copyright law; do not assume they are available for reuse or redistribution.
