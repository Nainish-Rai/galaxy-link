#!/bin/bash
# Builds the Blood library for the Mac's JVM. Usage: library.sh OUTPUT_DIR
set -euo pipefail
cd "$(dirname "$0")/.."
out=$1
# Blood clears C_INCLUDE_PATH, so a wrapper adds the JVM's headers.
printf '#!/bin/sh\nexec /usr/bin/clang -I"%s/include" -I"%s/include/darwin" "$@"\n' "$JAVA_HOME" "$JAVA_HOME" > "$out/clang"
chmod +x "$out/clang"
(cd "${WORKSPACE:-..}" && BLOOD_CC="$out/clang" blood ${BLOOD_DB_FILE:+--db "$BLOOD_DB_FILE"} build phone --emit cdylib --opt z -o "$out/libgalaxy.dylib")
