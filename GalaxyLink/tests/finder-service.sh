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
for selector, label, kind in [('sendToGalaxy','Send to Galaxy','public.data'),
                              ('takePhotoWithGalaxy','Take Photo with Galaxy','public.directory')]:
    matches = [entry for entry in services.split('NSBundleIdentifier = ') if entry.startswith('"local.galaxylink.mac";')
               and 'NSMessage = '+selector+';' in entry]
    assert len(matches) == 1, 'Expected one registered '+label+' service'
    for phrase in ['NSBundlePath = "'+str(app)+'";', 'default = "'+label+'";',
                   'NSApplicationIdentifier = "com.apple.finder";', 'NSRestricted = 1;', '"'+kind+'"']:
        assert phrase in matches[0], 'Missing registration detail: '+phrase
    print('macOS registered '+label+' from the installed Galaxy Link app')
PY
fi
