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
