"""Verify One UI's shortcut registry without launching an action or reading a clipboard."""
import pathlib
import re
import subprocess
import xml.etree.ElementTree as ET

base = pathlib.Path(__file__).resolve().parents[1]
package = 'local.galaxylink'
namespace = '{http://schemas.android.com/apk/res/android}'

def phone(command):
    return subprocess.check_output(['adb', '-d', 'shell', command], text=True).strip()

assert phone('getprop ro.product.model') == 'SM-S931B'
apk = phone('pm path --user 0 ' + package).splitlines()[0].removeprefix('package:')
assert re.fullmatch(r'/data/app/[^\s]+/base\.apk', apk)
assert subprocess.check_output(['adb','-d','exec-out','cat',apk]) == (base/'build/GalaxyLink.apk').read_bytes()
print('Installed APK matches the signed local build')
launcher = phone('cmd shortcut get-default-launcher --user 0')
assert 'com.sec.android.app.launcher/' in launcher
assert 'true' in phone('cmd shortcut has-shortcut-access --user 0 com.sec.android.app.launcher').splitlines()
print('One UI Home is the active launcher and has shortcut access')

manifest = ET.parse(base/'android/AndroidManifest.xml')
activities = {node.get(namespace+'name'):node for node in manifest.findall('./application/activity')}
shortcuts = ET.parse(base/'android/res/xml/shortcuts.xml').getroot()
strings = {node.get('name'):node.text for node in ET.parse(base/'android/res/values/style.xml').findall('./string')}
live = phone('cmd shortcut get-shortcuts --user 0 --flags 15 ' + package).split('ShortcutInfo {')[1:]
assert len(live) == len(shortcuts) == 3
expected = [('copy_to_mac','.Send','COPY_TO_MAC'),('send_photo','.ShortcutAction','PICK_PHOTO'),('mac_status','.ShortcutAction','MAC_STATUS')]
for rank, (node, (identifier, target, action)) in enumerate(zip(shortcuts, expected)):
    intent = node.find('intent')
    assert node.get(namespace+'shortcutId') == identifier
    assert intent.get(namespace+'targetClass') == package + target
    assert intent.get(namespace+'targetPackage') == package
    assert intent.get(namespace+'action') == package + '.' + action
    assert activities[target].get(namespace+'exported') == 'false'
    label = node.get(namespace+'shortcutShortLabel').removeprefix('@string/')
    row, = [item for item in live if '['+label+']' in item]
    assert 'rank='+str(rank)+',' in row and 'disabledReason=[Not disabled]' in row
    assert 'activity=ComponentInfo{local.galaxylink/local.galaxylink.Main}' in row
    assert '[drawable/'+label+']' in row and 'intents=size:1' in row
    print(strings[label], 'registered and enabled with its own icon and a private target')
picker = phone('cmd package resolve-activity --brief --user 0 -a android.provider.action.PICK_IMAGES -t "image/*"')
assert 'Activity' in picker
print('Android photo picker available')
