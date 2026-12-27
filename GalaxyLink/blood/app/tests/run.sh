#!/bin/bash
# Drives the whole Mac app from a Go phone. The app uses throwaway identities and its own ports,
# downloads, preferences and pasteboard. Two test windows appear for a moment.
# Needs a private IPv4 address. Extra arguments go to go test.
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$HOME/.blood/bin:$PATH"
out=${SMOKE_OUT:-$(mktemp -d)}
mkdir -p "$out"
(cd ../.. && blood --db "$out/db" build app.smoke.main -o "$out/smoke")
swiftc -O board.swift -o "$out/board"
cd phone
go vet .
SMOKE="$out/smoke" BOARD="$out/board" go test -count=1 -timeout 180s "$@" .
