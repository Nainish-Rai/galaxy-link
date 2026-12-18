#!/bin/bash
# Use private selection boards, temporary files and a second in-memory peer.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/finder-service.XXXXXX")
swiftc -warnings-as-errors mac/UniversalDrop.swift mac/FinderService.swift tests/finder-service.swift -o "$out/check"
"$out/check" "$out"
if [[ "$#" -eq 1 && "$1" == "--installed" ]]; then
    python3 - <<'PY'
import pathlib, plistlib, subprocess
app = pathlib.Path.home() / 'Applications/Galaxy Link.app'
with (app / 'Contents/Info.plist').open('rb') as stream:
    assert plistlib.load(stream)['NSServices'] == plistlib.loads(pathlib.Path('mac/Info.plist').read_bytes())['NSServices']
services = subprocess.check_output(['/System/Library/CoreServices/pbs','-dump'],text=True)
matches = [entry for entry in services.split('NSBundleIdentifier = ') if entry.startswith('"local.galaxylink.mac";')
           and 'NSMessage = sendToGalaxy;' in entry]
assert len(matches) == 1, 'Expected a single registered Send to Galaxy service'
for phrase in ['NSBundlePath = "'+str(app)+'";', 'default = "Send to Galaxy";',
               'NSApplicationIdentifier = "com.apple.finder";', 'NSRestricted = 1;', '"public.data"']:
    assert phrase in matches[0], 'Missing registration detail: '+phrase
print('macOS registered one Finder file service from the installed Galaxy Link app')
PY
fi
