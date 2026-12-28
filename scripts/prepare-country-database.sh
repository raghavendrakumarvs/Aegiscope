#!/usr/bin/env bash
set -euo pipefail

# PDDL-licensed server-country IPv4 ranges from sapics/ip-location-db.
# This runs only on the CI build host. No device IPs or traffic are sent to this source.
base="https://github.com/sapics/ip-location-db/releases/download"
source_url="$base/latest/server-country-ipv4-num.csv"
checksum_url="$base/checksum/server-country-ipv4-num.csv.sha256"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

curl --fail --location --retry 3 --connect-timeout 20 "$source_url" -o "$tmp/country.csv"
curl --fail --location --retry 3 --connect-timeout 20 "$checksum_url" -o "$tmp/country.csv.sha256"
expected="$(awk '{print $1}' "$tmp/country.csv.sha256")"
actual="$(sha256sum "$tmp/country.csv" | awk '{print $1}')"
if [[ -z "$expected" || "$expected" != "$actual" ]]; then
  echo "::error::Country database checksum validation failed."
  exit 1
fi

python3 - "$tmp/country.csv" <<'PY'
import sys
path = sys.argv[1]
count = 0
previous_start = -1
with open(path, encoding="utf-8") as source:
    for number, line in enumerate(source, 1):
        fields = line.strip().split(",")
        if len(fields) < 3:
            raise SystemExit(f"Invalid country row {number}")
        start, end = int(fields[0]), int(fields[1])
        code = fields[2].strip()
        if start < 0 or end < start or end > 4294967295 or len(code) != 2:
            raise SystemExit(f"Invalid country range at row {number}")
        if start < previous_start:
            raise SystemExit(f"Country ranges are not sorted at row {number}")
        previous_start = start
        count += 1
if count < 10000:
    raise SystemExit(f"Country database unexpectedly small: {count} rows")
print(f"Validated {count} IPv4 country ranges.")
PY

mkdir -p app/src/main/assets
gzip -n -9 -c "$tmp/country.csv" > app/src/main/assets/server-country-ipv4-num.csv.gz
test -s app/src/main/assets/server-country-ipv4-num.csv.gz
echo "Bundled verified offline country database ($(du -h app/src/main/assets/server-country-ipv4-num.csv.gz | cut -f1))."
