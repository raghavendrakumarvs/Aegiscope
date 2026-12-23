# Aegiscope detection methodology

**Status:** Proposed design. This document describes the intended methodology; it does not claim that all capabilities are implemented.

## 1. Objectives

Aegiscope should help users understand:

- Whether an installed package is a known AI application.
- Whether there are weaker indicators that an application may provide AI functionality.
- Which sensitive Android permissions the application declares and which are currently granted.
- Which powerful Android special-access capabilities are enabled.
- Why an application was flagged and what the user can review.

Aegiscope must not claim that package metadata or permissions prove an application is malicious, spying, accessing information, or transmitting data.

## 2. Application identity

The primary identity key is the Android package name, not the display label alone.

A maintained record should support these fields:

| Field | Meaning |
|---|---|
| packageName | Exact Android application package identifier |
| displayName | Known application name |
| publisher | Developer or publisher identity, when verified |
| category | For example chatbot, assistant, image generation, coding assistant |
| identityEvidence | How package ownership was established |
| aiEvidence | Evidence that the product offers AI functionality |
| confidence | Verified, probable, or unknown |
| source | Public source used to maintain the record |
| lastReviewed | Date record was last reviewed |
| notes | Known variants, regional packages, or caveats |

Publisher and signing-certificate evidence may improve identity confidence where it can be obtained and checked reliably. A matching name or keyword alone is not publisher verification.

## 3. AI classification levels

### Identified AI application

Use only when an exact package record has been reviewed and the product's AI functionality and package identity are supported by credible evidence.

### Probable AI application

Use when one or more heuristic indicators match, but exact identity or AI functionality is not sufficiently verified. Show the matching evidence to the user.

### AI functionality unknown

Use when the installed package cannot be confidently identified or its AI functionality cannot be established from available local metadata.

### AI-related platform or developer component

Use as an informational classification for supporting SDKs, runtimes, or developer components. Do not automatically present these as end-user AI applications.

## 4. Heuristic matching safeguards

- Avoid broad substring matching when a precise package match or token-boundary match is available.
- Treat display names as weak evidence because they can be duplicated or changed.
- Avoid classifying an entire publisher as an AI provider merely because one of its products uses AI.
- Keep the evidence and rule responsible for every probable match.
- Include negative tests for common words that overlap with AI-related terms.
- Permit database corrections and record deprecation.
- Do not infer AI functionality merely because an app has network access, camera access, microphone access, or a large binary.

## 5. Permission assessment

Keep separate states for:

1. Permission declared in the installed package.
2. Runtime permission currently granted.
3. App-op or special access currently enabled, where Android exposes the state.
4. Resource access indicated by a supported privacy signal, if available.

A declaration is not a grant. A grant is not proof of use. A recent privacy indicator or access record is not proof of network transmission.

Permission review should account for Android version, target SDK, permission groups, one-time grants, approximate versus precise location, foreground/background distinctions, and permissions unavailable to ordinary third-party apps.

## 6. Special access

Special access must be audited separately from ordinary runtime permissions. Examples include accessibility services, notification listener access, usage access, display-over-other-apps, all-files access, install-unknown-apps access, device administrator state, and user-approved VPN status.

Use the appropriate Android APIs and settings state for each capability. Do not infer that special access is enabled merely because an application declares a related component or permission.

## 7. Privacy exposure indicators

If a score is provided, it should be labelled **Privacy Exposure** or **Sensitive Access Indicator**, not malware risk.

The score should:

- Use granted permissions and verified special-access state, not declarations alone.
- Explain every contributing item.
- Avoid double-counting overlapping permission groups.
- Consider app category and expected functionality where reliable context exists.
- Avoid treating normal permissions for an app's purpose as inherently suspicious.
- Be versioned and documented.
- Be tested against false positives and false negatives.
- Avoid implying that an arbitrary numeric threshold is a validated security standard.

The assessment should allow users to inspect raw evidence even when a score is shown.

## 8. User-facing explanations

Each finding should answer:

- What was detected?
- What evidence supports it?
- What does the evidence mean?
- What does it not prove?
- What can the user do next?

Suggested actions include opening the Android application settings, reviewing a special-access settings page, or choosing to block network access. Do not silently revoke permissions or block applications.

## 9. Test requirements

Maintain unit tests for:

- Exact package matches.
- Package variants and renamed display labels.
- Publisher/signature mismatch.
- Duplicate and misleading application names.
- Keyword boundary conditions.
- Unknown applications.
- Stale or deprecated database records.
- Permission declared but denied.
- Permission granted.
- Permission revoked while the app is running.
- Special access enabled and disabled.
- Android API-level differences.

Use a labelled test corpus of real package records and known negative examples. Record the dataset date and report precision, recall, and false-positive examples when evaluating classification changes.

## 10. Transparency

The app should state that installed-app identification is based on package and metadata evidence. AI functionality embedded inside another app may not be detectable from installed package metadata. Offline checks cannot establish what a remote service does with data after it is transmitted.
