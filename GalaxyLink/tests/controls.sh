#!/bin/bash
# Isolated, in-process Mac tests only. No transport or notification service.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/controls.XXXXXX")
swiftc -warnings-as-errors mac/PhoneControls.swift tests/controls.swift -o "$out/tests"
"$out/tests"
