#!/bin/bash
# Installs Galaxy Link for Mac, or updates it, in your home Applications folder. No password needed.
#   curl -fsSL https://raw.githubusercontent.com/Nainish-Rai/galaxy-link/main/install.sh | bash
# To remove it again, add: -s -- --uninstall
# GALAXY_LINK_NO_START=1 leaves out opening at login and starting the app.
set -euo pipefail

main() {
  version=2.0.0-beta.1
  # The certificate every release is signed with. An app signed by anyone else is refused.
  signer=560BD3B4A9FB75B69B306FCCF544DF6EC5A938D5
  label=local.galaxylink.mac
  url="${GALAXY_LINK_URL:-https://github.com/Nainish-Rai/galaxy-link/releases/download/v$version/GalaxyLink-$version-mac.zip}"
  app="$HOME/Applications/Galaxy Link.app"
  agent="$HOME/Library/LaunchAgents/$label.plist"
  domain="gui/$(id -u)"
  start=1
  [[ "${GALAXY_LINK_NO_START:-0}" != 1 ]] || start=0

  fail() { echo "Galaxy Link: $1" >&2; exit 1; }
  stop() {
    [[ $start == 1 ]] || return 0
    if launchctl print "$domain/$label" >/dev/null 2>&1; then launchctl bootout "$domain/$label" || true; fi
  }

  [[ "$(uname -s)" == Darwin ]] || fail "This installer is for a Mac. On your phone, install the APK."
  if [[ -e "$app" ]]; then
    [[ "$(plutil -extract CFBundleIdentifier raw "$app/Contents/Info.plist" 2>/dev/null)" == "$label" ]] ||
      fail "Another app is at $app. Move it first."
  fi
  if [[ "${1:-}" == --uninstall ]]; then
    stop
    rm -f "$agent"
    rm -rf "$app"
    echo "Removed Galaxy Link. Your pairing is still in ~/Library/Application Support/Galaxy Link."
    return
  fi
  [[ "$(uname -m)" == arm64 ]] || fail "This needs a Mac with Apple silicon (M1 or newer)."
  [[ "$(sw_vers -productVersion | cut -d. -f1)" -ge 15 ]] || fail "This needs macOS 15 or newer."

  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT
  echo "Downloading Galaxy Link ${version}…"
  curl -fsSL -o "$work/app.zip" "$url" || fail "The download failed. Check your connection and try again."
  ditto -x -k "$work/app.zip" "$work/new"
  codesign --verify --strict --deep -R="identifier \"$label\" and certificate leaf = H\"$signer\"" "$work/new/Galaxy Link.app" 2>/dev/null ||
    fail "The download isn't signed by Galaxy Link, so nothing was installed."

  mkdir -p "$HOME/Applications" "$HOME/Library/LaunchAgents"
  stop
  if [[ -e "$app" ]]; then mv "$app" "$work/old.app"; fi
  if ! ditto "$work/new/Galaxy Link.app" "$app"; then
    rm -rf "$app"
    if [[ -e "$work/old.app" ]]; then mv "$work/old.app" "$app"; fi
    fail "Couldn't copy the app to $HOME/Applications."
  fi
  if [[ $start == 1 ]]; then
    cat > "$agent" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>Label</key><string>$label</string>
<key>ProgramArguments</key><array><string>$app/Contents/MacOS/GalaxyLink</string></array>
<key>RunAtLoad</key><true/>
<key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
<key>LimitLoadToSessionType</key><string>Aqua</string>
</dict></plist>
PLIST
    launchctl bootstrap "$domain" "$agent"
  fi
  echo "Installed $app"
  echo "Look for the link icon in the menu bar. Next, install the app on your Galaxy and scan the code on this Mac."
}

# The whole script arrives before any of it runs.
main "$@"
