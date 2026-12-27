"""Check the actual signed Android package with no connected phone required."""
import pathlib
import re
import subprocess

apk = pathlib.Path(__file__).resolve().parents[1] / 'build/GalaxyLink.apk'
aapt = '/opt/homebrew/share/android-commandlinetools/build-tools/34.0.0/aapt2'
tree = subprocess.check_output([aapt, 'dump', 'xmltree', apk, '--file', 'AndroidManifest.xml'], text=True)
resources = subprocess.check_output([aapt, 'dump', 'resources', apk], text=True)
activities = re.split(r'^ +E: (?:activity|service|receiver) ', tree, flags=re.M)[1:]
targets = [
    ('.ShareImage', 'image/*', 'send_mac', 'Send to Mac'),
    ('.DropShare', '*/*', 'drop_mac', 'Drop to Mac'),
    ('.HandoffShare', 'text/plain', 'continue_mac', 'Continue on Mac'),
]
assert len([part for part in activities if '"android.intent.action.SEND"' in part]) == len(targets)
assert 'android.intent.action.SEND_MULTIPLE' not in tree
for activity, mime, key, label in targets:
    part, = [part for part in activities if f'="{activity}"' in part]
    assert re.search(r':exported\(0x[0-9a-f]+\)=true',part)
    assert '"android.intent.action.SEND"' in part and '"android.intent.category.DEFAULT"' in part
    assert re.findall(r':mimeType\(0x[0-9a-f]+\)="([^"]+)"', part) == [mime]
    resource, = re.findall(r'resource (0x[0-9a-f]+) string/'+key+r'\s+\(\) "'+re.escape(label)+r'"', resources)
    assert f'=@{resource}' in part
    print(f'{activity} → {label} ({mime})')
private, = [part for part in activities if '=".HandoffPage"' in part]
assert re.search(r':exported\(0x[0-9a-f]+\)=false', private)
assert 'android.permission.MANAGE_EXTERNAL_STORAGE' not in tree
print('Signed app declares a private Handoff review activity and no broad file access')

def component(kind, name):
    blocks = re.split(r'^ +E: ', tree, flags=re.M)
    match, = [entry for entry in blocks if entry.startswith(kind + ' ') and f'="{name}"' in entry]
    return re.sub(r'\(0x[0-9a-f]+\)', '', match)

for name in ('.PhotoActivity', '.WebcamActivity', '.HotspotActivity'):
    entry = component('activity', name)
    assert ':exported=false' in entry and ':excludeFromRecents=true' in entry
output = component('provider', '.PhotoOutput')
assert ':exported=false' in output and ':grantUriPermissions=true' in output
assert ':authorities="local.galaxylink.photo"' in output
for feature in ('camera', 'camera.any', 'camera.autofocus'):
    assert ':required=false' in component('uses-feature', 'android.hardware.' + feature)
assert ':maxSdkVersion=32' in component('uses-permission', 'android.permission.READ_EXTERNAL_STORAGE')
permissions = set(re.findall(r'="android\.permission\.([A-Z_]+)"', tree))
assert {'CAMERA', 'READ_MEDIA_IMAGES', 'READ_MEDIA_VISUAL_USER_SELECTED'} <= permissions
assert not permissions.intersection({'READ_MEDIA_VIDEO', 'READ_MEDIA_AUDIO', 'RECORD_AUDIO',
                                    'WRITE_SETTINGS', 'TETHER_PRIVILEGED', 'READ_SMS', 'SEND_SMS'})
print('Camera, photo and hotspot screens are private. Camera hardware is optional. No mic or tether privileges.')
