#!/bin/bash
# Build test copies of both helpers in a temp directory and run them against each other.
# Usage: run.sh WORK_DIR   (needs Go, OpenSSL and `build-deps.sh macos` first)
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
work=${1:?work directory}
export PATH="$HOME/.blood/bin:$PATH"
rm -rf "$work"; mkdir -p "$work/go/srv" "$work/ws"
cd "$work"

openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 30 -subj '/CN=Interop CA' -keyout ca.key -out ca.pem 2>/dev/null
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 30 -subj '/CN=Stranger CA' -keyout other.key -out other.pem 2>/dev/null
leaf() { # name host ca days
  openssl req -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -subj "/CN=$2" -keyout "$1.key" -out "$1.csr" 2>/dev/null
  openssl x509 -req -in "$1.csr" -CA "$3.pem" -CAkey "$3.key" -CAcreateserial $4 -extfile <(printf 'subjectAltName=DNS:%s\nextendedKeyUsage=serverAuth\n' "$2") -out "$1.pem" 2>/dev/null
}
leaf good 0.peerjs.com ca "-days 30"
leaf stranger 0.peerjs.com other "-days 30"
leaf wrongname evil.example ca "-days 30"
leaf expired 0.peerjs.com ca "-not_before 20200101000000Z -not_after 20210101000000Z"

# Each edit must apply exactly once, so a silent mismatch cannot leave a live endpoint in a test.
python3 - "$here" "$work" <<'PY'
import shutil, sys
here, work = sys.argv[1:]
def edit(path, pairs):
    s = open(path).read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, a, s.count(a))
        s = s.replace(a, b)
    open(path, "w").write(s)
shutil.copytree(f"{here}/../../direct", f"{work}/go", dirs_exist_ok=True)
shutil.copy(f"{here}/interop/server.go.txt", f"{work}/go/srv/main.go")
edit(f"{work}/go/main.go", [("Port: 49389", "Port: 39389")])
edit(f"{work}/go/signal.go", [("\tq := url.Values{", '''\troots := x509.NewCertPool()
\tca, _ := os.ReadFile("%s/ca.pem")
\troots.AppendCertsFromPEM(ca)
\topts.HTTPClient = &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{RootCAs: roots},
\t\tDialContext: func(dc context.Context, _, _ string) (net.Conn, error) { return net.Dial("tcp", "127.0.0.1:18443") }}}
\tq := url.Values{''' % work), ('\t"crypto/sha256"\n', '\t"crypto/sha256"\n\t"crypto/tls"\n\t"crypto/x509"\n'), ('\t"net/url"\n', '\t"net/url"\n\t"os"\n')])
shutil.copytree(f"{here}/../state", f"{work}/ws/state")
shutil.copytree(here, f"{work}/ws/direct", ignore=shutil.ignore_patterns("src", "work-*", "interop"))
edit(f"{work}/ws/direct/main.blood", [("port: 49389", "port: 39389")])
edit(f"{work}/ws/direct/glue.c", [("/etc/ssl/cert.pem", f"{work}/ca.pem"),
    ("\t\treturn getaddrinfo(host, port, hints, out);", '\t\treturn getaddrinfo("127.0.0.1", "18443", hints, out);'),
    ("getaddrinfo(pinned[i], port, &numeric, tail)", 'getaddrinfo(pinned[i], "18443", &numeric, tail)')])
open(f"{work}/ws/workspace.blood", "w").write('Workspace { members: ["state", "direct"], toolchain: "0.0.25" }\n')
PY
(cd go && go build -trimpath -ldflags="-s -w" -o galaxyp2p . && go build -o server ./srv)
(cd ws && blood pkg lock >/dev/null && blood --db "$work/store.db" build direct.main -o "$work/galaxyp2p")

# A peer that joined through the signalling server but lacks the signed certificate gets nothing.
mkdir -p go/att && cp "$here/interop/attacker.go.txt" go/att/main.go
(cd go && go build -o attacker ./att)
clang -O1 -DRTC_STATIC -DRTC_ENABLE_MEDIA=0 -I"$here/vendor/include" "$here/interop/victim.c" -L"$here/vendor/macos/lib" \
  -ldatachannel-static -ljuice-static -lusrsctp -lmbedtls -lmbedx509 -lmbedcrypto -lc++ -o victim
for cert in "" wrong; do
  rm -rf dtls; mkdir dtls
  (cd dtls && { ../go/attacker $cert > attacker.log 2>&1 & ../victim 2> victim.log; wait; })
  grep -q "ICE up" dtls/attacker.log || { echo "FAIL: the attacker never connected"; cat dtls/*.log; exit 1; }
  if grep -q "DATA CHANNEL OPEN\|received" dtls/victim.log; then echo "FAIL: unsigned DTLS peer accepted (${cert:-no} certificate)"; exit 1; fi
  echo "refused a DTLS peer with ${cert:-no} certificate"
done
exec python3 -u "$here/interop/run.py" "$work" "$work/galaxyp2p"
