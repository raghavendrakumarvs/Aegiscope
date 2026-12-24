#!/usr/bin/env bash
set -euo pipefail
# Pin Inter 4.1 at build time and bundle it into the APK. No runtime font download.
FONT_ZIP="${RUNNER_TEMP:-/tmp}/Inter-4.1.zip"
FONT_URL="https://github.com/rsms/inter/releases/download/v4.1/Inter-4.1.zip"
mkdir -p app/src/main/res/font app/src/main/assets/licenses
curl --fail --location --silent --show-error "$FONT_URL" --output "$FONT_ZIP"
FONT_ENTRY="$(unzip -Z1 "$FONT_ZIP" | grep -E '(^|/)InterVariable\.ttf$' | head -n 1 || true)"
if [[ -z "$FONT_ENTRY" ]]; then echo "InterVariable.ttf missing from pinned Inter archive." >&2; exit 1; fi
unzip -p "$FONT_ZIP" "$FONT_ENTRY" > app/src/main/res/font/inter_variable.ttf
test -s app/src/main/res/font/inter_variable.ttf
LICENSE_ENTRY="$(unzip -Z1 "$FONT_ZIP" | grep -Ei '(^|/)(OFL|LICENSE)([-_][^/]*)?\.(txt|md)$' | head -n 1 || true)"
if [[ -z "$LICENSE_ENTRY" ]]; then echo "Inter license missing from pinned Inter archive." >&2; exit 1; fi
unzip -p "$FONT_ZIP" "$LICENSE_ENTRY" > app/src/main/assets/licenses/Inter-Font-License.txt
test -s app/src/main/assets/licenses/Inter-Font-License.txt
echo "Prepared bundled Inter font and license."
