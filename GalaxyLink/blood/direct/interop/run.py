#!/usr/bin/env python3
"""Runs the Blood helper against the Go one in both roles, over real ICE, DTLS and SCTP.

Usage: run.py WORK_DIR BLOOD_BIN [--android-roots]
Both helpers are test copies built by run.sh: signalling goes to a local server with a throwaway CA,
and the Mac's loopback port moves off the live app's. Address policy is untouched, so this Mac needs
a public IPv6 address on an en* interface."""
import atexit, base64, hashlib, json, os, re, socket, subprocess, sys, threading, time

work, blood = sys.argv[1], sys.argv[2]
go = f"{work}/go/galaxyp2p"
MAC_PORT, SIGNAL_PORT = 39389, 18443
sh = lambda c: subprocess.run(c, shell=True, check=True, capture_output=True, cwd=work).stdout

def identities():
    sh("openssl ecparam -name prime256v1 -genkey -noout | openssl pkcs8 -topk8 -nocrypt -out mac.key")
    sh("openssl req -x509 -key mac.key -days 30 -subj '/CN=Interop Mac' -out mac.pem")
    sh("openssl ecparam -name prime256v1 -genkey -noout -out phone.key")
    sh("openssl pkey -in phone.key -pubout -outform DER -out discovery.der")
    sh("openssl pkey -in mac.key -pubout -out mac.pub")
    return sh("openssl pkeyutl -derive -inkey phone.key -peerkey mac.pub")

def public_v6():
    out = subprocess.run(["ifconfig"], capture_output=True, text=True).stdout
    for block in re.split(r"\n(?=\w)", out):
        if block.startswith("en"):
            for a in re.findall(r"inet6 (2[0-9a-f]{3}:\S+)", block): return a
    sys.exit("SKIP: no public IPv6 address on an en* interface")

children = []
atexit.register(lambda: [c.kill() for c in children if c.poll() is None])

class Server:
    def __init__(self, cert="good", tamper=False):
        self.log = f"{work}/signal.log"
        self.p = subprocess.Popen([f"{work}/go/server", str(SIGNAL_PORT), f"{work}/{cert}.pem", f"{work}/{cert}.key", self.log],
                                  env={**os.environ, "TAMPER": "1" if tamper else "0"}, stderr=subprocess.DEVNULL)
        children.append(self.p)
        for _ in range(100):
            try: socket.create_connection(("127.0.0.1", SIGNAL_PORT), 1).close(); return
            except OSError: time.sleep(.05)
    def stop(self): self.p.kill(); self.p.wait()

class Helper:
    def __init__(self, exe, role, secret, ip=None):
        self.listen = socket.socket(); self.listen.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.listen.bind(("127.0.0.1", MAC_PORT if role == "mac" else 0)); self.listen.listen(1); self.listen.settimeout(45)
        self.p = subprocess.Popen([exe] + ([work] if role == "mac" else []), stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
        children.append(self.p)
        self.states = []
        threading.Thread(target=lambda: [self.states.append((round(time.time() - t0, 2), l.strip())) for l in self.p.stdout], daemon=True).start()
        if role == "phone":
            self.p.stdin.write(json.dumps({"net": "0", "port": self.listen.getsockname()[1], "ips": [ip], "signal": ["127.0.0.1"],
                                           "stun": [], "key": base64.b64encode(secret).decode()}) + "\n")
    def names(self): return [s for _, s in self.states]
    def wait(self, name, limit):
        end = time.time() + limit
        while time.time() < end:
            if name in self.names(): return True
            time.sleep(.02)
        return False
    def rss(self): return int(subprocess.run(["ps", "-o", "rss=", "-p", str(self.p.pid)], capture_output=True, text=True).stdout or 0)
    def footprint(self):
        out = subprocess.run(["footprint", str(self.p.pid)], capture_output=True, text=True).stdout
        m = re.search(r"phys_footprint: (.*)", out); return m[1] if m else "?"
    def cpu(self): return subprocess.run(["ps", "-o", "time=", "-p", str(self.p.pid)], capture_output=True, text=True).stdout.strip()
    def stop(self):
        t = time.time()
        try: self.p.stdin.close()
        except OSError: pass
        try: code = self.p.wait(10)
        except subprocess.TimeoutExpired: self.p.kill(); return None
        self.listen.close(); return round(time.time() - t, 2), code
    def kill(self): self.p.kill(); self.p.wait(); self.listen.close()

def transfer(a, b, size):
    data = os.urandom(size); got = hashlib.sha256(); start = time.time()
    t = threading.Thread(target=a.sendall, args=(data,)); t.start()
    n = 0
    while n < size:
        c = b.recv(65536)
        if not c: break
        got.update(c); n += len(c)
    t.join()
    assert n == size and got.digest() == hashlib.sha256(data).digest(), f"corrupt or short: {n} of {size}"
    return size / (time.time() - start) / 1e6

def candidates():
    return [c for line in open(f"{work}/signal.log") for c in re.findall(r"candidate:[^\\]*", line)]

def pair(mac_exe, phone_exe, secret, ip):
    global t0
    t0 = time.time()
    s = Server(); mac = Helper(mac_exe, "mac", secret)
    assert mac.wait("looking", 10), mac.states
    time.sleep(1); idle = (mac.footprint(), mac.rss())
    phone = Helper(phone_exe, "phone", secret, ip)
    m, _ = mac.listen.accept(); p, _ = phone.listen.accept(); m.settimeout(60); p.settimeout(60)
    assert mac.wait("direct", 5) and mac.names() == ["looking", "connecting", "direct"], mac.states
    assert phone.wait("direct", 5) and phone.names() == ["looking", "connecting", "direct"], phone.states
    small = b"\x16\x03\x01hello"; m.sendall(small); assert p.recv(99) == small
    up = transfer(p, m, 24_000_000); down = transfer(m, p, 24_000_000)
    print(f"  phone to Mac {up:.0f} MB/s, Mac to phone {down:.0f} MB/s, 24 MB each, SHA-256 equal")
    print(f"  Mac footprint idle {idle[0]} (rss {idle[1]} KB), active {mac.footprint()}; phone active {phone.footprint()}")
    print(f"  Mac states {mac.states}")
    priv = [c for c in candidates() if re.search(r" (10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|fe80|f[cd])", c) or "relay" in c]
    assert candidates() and not priv, priv
    result = phone.stop(); assert result, "phone ignored stdin EOF"
    t = time.time(); m.settimeout(40)
    try: left = m.recv(1)
    except socket.timeout: left = None
    assert left == b"", "Mac kept the loopback socket"
    print(f"  phone exit after stdin EOF {result}; Mac noticed after {time.time() - t:.1f} s; private or relay candidates signalled: 0")
    assert mac.wait("looking", 1)
    result = mac.stop(); assert result, "Mac ignored stdin EOF"
    print(f"  Mac exit {result}")
    s.stop()

secret, ip = identities(), public_v6()
for name, m, p in [("Blood Mac, Go phone", blood, go), ("Go Mac, Blood phone", go, blood), ("Blood both", blood, blood), ("Go both (baseline)", go, go)]:
    print(name); pair(m, p, secret, ip); print("  PASS")

t0 = time.time()
for cert, why in [("stranger", "untrusted CA"), ("wrongname", "wrong hostname"), ("expired", "expired certificate")]:
    s = Server(cert); h = Helper(blood, "mac", secret)
    assert h.wait("offline", 15) and "looking" not in h.names(), (why, h.states)
    assert not open(s.log).read(), "joined through a bad certificate"
    h.kill(); s.stop(); print(f"{why}: refused, PASS")

s = Server(tamper=True); mac = Helper(blood, "mac", secret); mac.wait("looking", 10); phone = Helper(blood, "phone", secret, ip)
time.sleep(6); assert "connecting" not in mac.names(), "accepted a tampered offer"
mac.kill(); phone.kill(); s.stop(); print("tampered offer: ignored, PASS")

s = Server(); mac = Helper(blood, "mac", secret); mac.wait("looking", 10); phone = Helper(blood, "phone", os.urandom(32), ip)
time.sleep(3); assert mac.names() == ["looking"]; mac.kill(); phone.kill(); s.stop(); print("different secret: never meets, PASS")

s = Server(); mac = Helper(blood, "mac", secret); mac.wait("looking", 10)
before = mac.cpu(); time.sleep(20); print(f"idle signalling 20 s: CPU {before} to {mac.cpu()}, heartbeats {open(s.log).read().count('HEARTBEAT')}")
mac.p.kill(); s.stop()
print("ALL PASS")
