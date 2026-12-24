# Stable CI debug signing

Aegiscope's installable development APKs must use one persistent signing identity. GitHub-hosted runners are ephemeral, so the Android-generated default debug keystore changes between runs and Android rejects later APKs as updates.

## One-time repository setup

Create the following four **repository Actions secrets**:

- `AEGISCOPE_DEBUG_KEYSTORE_BASE64`: Base64-encoded contents of the project development keystore.
- `AEGISCOPE_DEBUG_STORE_PASSWORD`: keystore password.
- `AEGISCOPE_DEBUG_KEY_ALIAS`: `aegiscope-development`.
- `AEGISCOPE_DEBUG_KEY_PASSWORD`: private-key password.

In Windows PowerShell, after downloading the project development keystore:

```powershell
$bytes = [System.IO.File]::ReadAllBytes(".\Aegiscope-development-signing.jks")
[Convert]::ToBase64String($bytes) | Set-Clipboard
```

Paste the clipboard value into the `AEGISCOPE_DEBUG_KEYSTORE_BASE64` secret.

Add the remaining three secrets from the separately supplied credentials file and alias above. Configure these at GitHub repository **Settings → Secrets and variables → Actions → New repository secret**.

The Android workflow now fails early if these secrets are missing. When present, it decodes the keystore into the runner's temporary directory, uses it only for the debug build, and does not upload the keystore as an artifact.

## Important

- Back up the keystore and credentials securely. Losing them means a signing-key rotation and another uninstall/reinstall for installed development builds.
- This is a development/debug signing key only. Do not reuse it for a Play Store or production release. Production signing must use a separately controlled release key.
- APKs already installed from earlier CI runs used runner-generated debug keys. Android cannot update those installations with the new certificate. **Uninstall the old Aegiscope development build once**, install the first APK produced after these secrets are configured, and subsequent CI builds signed with this same key will install as normal updates.
- Uninstalling removes app-local data. Export or preserve anything needed before the one-time migration.
