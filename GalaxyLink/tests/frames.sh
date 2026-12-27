#!/bin/bash
# Pure Java frame checks. Pass --benchmark for an in-memory comparison on the host.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
mkdir -p build
out=$(mktemp -d "$PWD/build/frames.XXXXXX")
javac --release 8 -encoding UTF-8 -d "$out" \
    android/src/local/galaxylink/BoundedFrameReader.java tests/FrameReaderChecks.java
java -cp "$out" local.galaxylink.FrameReaderChecks "$@"
