#!/bin/bash
set -euo pipefail
umask 077
config="$HOME/Library/Application Support/Galaxy Link"
mkdir -p "$config"
cd "$config"
if [[ ! -f mac.key ]]; then
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 3650 -subj '/CN=Galaxy Link Mac' -keyout mac.key -out mac.pem
fi
openssl x509 -in mac.pem -outform der -out mac.der
if [[ ! -f signing.p12 ]]; then
  openssl rand -hex 32 > signing.pass
  /opt/homebrew/opt/openjdk@17/bin/keytool -genkeypair -alias galaxy -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Galaxy Link Local' -keystore signing.p12 -storepass:file signing.pass
fi
