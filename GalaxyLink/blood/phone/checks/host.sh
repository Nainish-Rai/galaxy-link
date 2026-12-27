#!/bin/bash
# Loads the Blood library into the Mac's JVM and calls it through the app's own Core.java.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$HOME/.blood/bin:$JAVA_HOME/bin:$PATH"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
bash checks/library.sh "$out"
javac -encoding UTF-8 -d "$out" java/local/galaxylink/Core.java checks/HostChecks.java
java -Xcheck:jni -Djava.library.path="$out" -cp "$out" local.galaxylink.HostChecks
