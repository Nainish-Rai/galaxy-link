#!/bin/bash
# Exercise production filters on generated text without accessing either clipboard.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out=$(mktemp -d "$PWD/build/test.XXXXXX")
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
sed '/^\/\/ A single reader/,$d' mac/Agent.swift > "$out/Filter.swift"
cat >> "$out/Filter.swift" <<'SWIFT'
let privateBoard = NSPasteboard.withUniqueName()
defer { privateBoard.releaseGlobally() }
for text in ["Galaxy link check", "hello 🌎", "line one\nline two"] {
    precondition(ClipboardFilter.allowed(text))
    privateBoard.clearContents()
    precondition(privateBoard.setString(text, forType: .string))
    precondition(privateBoard.string(forType: .string) == text)
}
for text in ["", "   ", "verification code 123456", "password: sample","Authorization: sample","https://sample:sample@example.invalid", String(repeating:"★",count:6000)] {
    precondition(!ClipboardFilter.allowed(text))
}
print("Mac isolated pasteboard and filters passed")
SWIFT
echo 'import java.nio.charset.StandardCharsets; class Filter {' > "$out/Filter.java"
sed -n '/static boolean allowed(String text)/,/^    }/p' android/src/local/galaxylink/Bridge.java >> "$out/Filter.java"
cat >> "$out/Filter.java" <<'JAVA'
    public static void main(String[] args) {
        for(String value:new String[]{"Galaxy link check","hello 🌎","line one\nline two"})
            if(!allowed(value)) throw new AssertionError();
        for(String value:new String[]{null,"","   ","verification code 123456","password: sample","Authorization: sample","https://sample:sample@example.invalid","★".repeat(6000)})
            if(allowed(value)) throw new AssertionError();
        System.out.println("Android text filter passed");
    }
}
JAVA
swift "$out/Filter.swift"
java "$out/Filter.java"
