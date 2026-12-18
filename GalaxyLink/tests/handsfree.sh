#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/handsfree.XXXXXX")
swiftc -O -warnings-as-errors mac/HandsFree.swift tests/handsfreeTests.swift -o "$out/tests"
"$out/tests"
