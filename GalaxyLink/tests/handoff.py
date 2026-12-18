"""Exercise the installed app's 20-second Bluetooth fallback without changing network settings."""
import json
from pathlib import Path
import os
import subprocess
import time

status = Path.home() / "Library/Application Support/Galaxy Link/status.json"
start = time.monotonic()

def read():
    return json.loads(status.read_text())

def wait_for(label, check, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        state = read()
        if check(state):
            fields = ["medium", "nearby", "tests", "bluetoothTests", "handoffs", "testingFallback",
                      "notificationsAccepted", "delivered"]
            print(json.dumps(dict(step=label, elapsed=round(time.monotonic()-start,2),
                                  **{k:state[k] for k in fields})), flush=True)
            return state
        time.sleep(.2)
    raise RuntimeError("Timed out waiting for " + label)

first = wait_for("Wi-Fi preferred", lambda s: s["medium"]=="wifi" and s["nearby"]
                 and not s["testingFallback"], 15)
subprocess.run(["launchctl","kill","SIGUSR1",f"gui/{os.getuid()}/local.galaxylink.mac"],check=True)
ble = wait_for("Bluetooth round trip",lambda s: s["medium"]=="bluetooth" and s["nearby"]
               and s["bluetoothTests"]>first["bluetoothTests"] and s["testingFallback"], 12)
if os.getenv("TEST_NOTIFICATION") == "1":
    subprocess.run(["adb","-d","shell",'cmd notification post -t "Galaxy Link" galaxylink-ble "Bluetooth test from your Galaxy"'],
                   check=True,stdout=subprocess.DEVNULL,timeout=5)
    wait_for("Bluetooth alert", lambda s: s["medium"]=="bluetooth" and s["notificationsAccepted"]>ble["notificationsAccepted"] and s["delivered"]>0, 7)
wait_for("Wi-Fi restored",lambda s: s["medium"]=="wifi" and s["nearby"] and not s["testingFallback"]
         and s["handoffs"]>=first["handoffs"]+2 and s["tests"]>ble["tests"], 45)
