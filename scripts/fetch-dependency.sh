#!/usr/bin/env bash
# Download the single Java dependency from its official Maven coordinates.
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
destination="${1:-$project_dir/.dependencies/libphonenumber-8.13.55.jar}"
mkdir -p -- "$(dirname -- "$destination")"
curl --fail --show-error --location --retry 2 \
    'https://repo.maven.apache.org/maven2/com/googlecode/libphonenumber/libphonenumber/8.13.55/libphonenumber-8.13.55.jar' \
    --output "$destination"
python3 - "$destination" <<'PY'
import hashlib, pathlib, sys
path = pathlib.Path(sys.argv[1])
expected = '1f740e5fa4a3a53bb05270630cfb6c1a62804ae534146b82de84988ecb2fbe5f'
actual = hashlib.sha256(path.read_bytes()).hexdigest()
if actual != expected:
    raise SystemExit('Dependency checksum mismatch; do not use this file.')
print(f'Verified dependency: {path}')
PY
