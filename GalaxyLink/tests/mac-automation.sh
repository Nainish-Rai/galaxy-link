#!/bin/bash
# No live Apple events, input events, lock requests, player queries or user defaults.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/mac-automation.XXXXXX")
swiftc -warnings-as-errors mac/Lime.swift mac/ProximityLock.swift mac/CallPause.swift tests/macAutomation.swift -o "$out/check"
"$out/check"
