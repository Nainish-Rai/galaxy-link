#!/bin/bash
# Isolated Universal Drop with generated image bytes and synthetic JSON only.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/photo-mac.XXXXXX")
swiftc -warnings-as-errors mac/Lime.swift mac/UniversalDrop.swift mac/GalaxyPhotos.swift tests/photo-mac.swift -o "$out/check"
"$out/check" "$out"
