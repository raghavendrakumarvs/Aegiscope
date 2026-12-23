# Aegiscope engineering roadmap

This roadmap is provisional. Work should be implemented only after the recovered 1.0.2 project is available and verified.

## Milestone 0 — Preserve and recover the baseline

- [ ] Preserve the signed AI Privacy Guard 1.0.2 APK and its SHA-256 fingerprint.
- [ ] Recover the complete editable Android project or reconstruct it from source and compiled artifacts with recovered files clearly identified.
- [ ] Verify package name, version code, version name, signing identity, manifest, resources, and Gradle configuration.
- [ ] Build the recovered project without functional changes.
- [ ] Install and regression-test on the reference Android device.
- [ ] Keep the original application identity and release signing key secure; never commit keystores or credentials.

## Milestone 1 — Application identification

- [ ] Extract AI detection logic into an independent module.
- [ ] Build a structured, versioned package database.
- [ ] Separate identified, probable, unknown, and platform/developer component classifications.
- [ ] Record evidence and last-reviewed dates.
- [ ] Add positive and negative test cases and false-positive review.
- [ ] Keep the database usable offline.

## Milestone 2 — Permission and special-access audit

- [ ] Inventory declared permissions.
- [ ] Resolve current runtime grant state.
- [ ] Inspect supported app-op and special-access state.
- [ ] Account for Android version and permission model differences.
- [ ] Explain evidence, limitations, and user remediation actions.
- [ ] Test grant/revoke and settings-change refresh behaviour.

## Milestone 3 — Privacy exposure assessment

- [ ] Define a documented and versioned scoring model.
- [ ] Score only evidence actually available to the app.
- [ ] Avoid double-counting overlapping capabilities.
- [ ] Add application-purpose context where it can be supported.
- [ ] Label it as privacy exposure, not malware detection.
- [ ] Validate with test cases and publish limitations.

## Milestone 4 — Local network firewall reliability

- [ ] Preserve the intended local-only, user-controlled firewall design.
- [ ] Audit VPN permission flow and service lifecycle.
- [ ] Audit foreground-service and Android background restrictions.
- [ ] Verify IPv4 and IPv6 routing and leakage behaviour.
- [ ] Verify per-application selection and actual drop behaviour.
- [ ] Verify service recovery, reboot, process death, app update, and user stop.
- [ ] Handle establish failures and display accurate service states.
- [ ] Add device tests for allowed and blocked applications.
- [ ] Do not claim a packet is blocked unless the implementation and tests establish it.

## Milestone 5 — Reporting and usability

- [ ] Add application-level assessment details.
- [ ] Add a local privacy summary export.
- [ ] Clearly explain why each application was flagged.
- [ ] Improve search, sorting, and filtering.
- [ ] Add permission-change review/alerts where Android provides reliable signals.
- [ ] Review accessibility, contrast, and touch targets.

## Milestone 6 — Publication

- [ ] Select and add an open-source licence.
- [ ] Add build instructions and supported Android versions.
- [ ] Add architecture and privacy documentation.
- [ ] Add test instructions and reproducible release process.
- [ ] Remove secrets, signing keys, local paths, and personal device data.
- [ ] Publish checksums and release notes.
- [ ] Review dependency licences and third-party notices.
