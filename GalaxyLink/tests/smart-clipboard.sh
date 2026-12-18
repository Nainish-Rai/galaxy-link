#!/bin/bash
# Only isolated pasteboards, synthetic entries, and an offscreen picker.
# No shortcut registration, default preference writes or real clipboard reads.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/smart-clipboard.XXXXXX")
{
    sed -n '/^private let maxText =/p; /^private enum ClipboardFilter {/,/^}/p' mac/Agent.swift
    cat mac/SmartClipboard.swift tests/smart-clipboard.swift
} > "$out/Checks.swift"
swiftc -parse-as-library -warnings-as-errors -O mac/Lime.swift "$out/Checks.swift" -o "$out/check"
"$out/check" "$out"
