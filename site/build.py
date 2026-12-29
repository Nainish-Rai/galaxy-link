"""Writes the website into docs/, which GitHub Pages serves. Run: python3 site/build.py"""
import html
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / 'docs'
URL = 'https://nainish-rai.github.io/galaxy-link/'
REPO = 'https://github.com/Nainish-Rai/galaxy-link'
VERSION = '2.0.0-beta.1'
UPDATED = '2026-12-29'
INSTALL = 'curl -fsSL https://raw.githubusercontent.com/Nainish-Rai/galaxy-link/main/install.sh | bash'


def plain(text):
    return html.unescape(re.sub(r'<[^>]+>', '', text))


def faq(items):
    shown = ''.join(f'<h3>{q}</h3>\n<p>{a}</p>\n' for q, a in items)
    data = {'@type': 'FAQPage', 'mainEntity': [
        {'@type': 'Question', 'name': plain(q), 'acceptedAnswer': {'@type': 'Answer', 'text': plain(a)}} for q, a in items]}
    return shown, data


def page(name, title, description, body, data):
    address = URL + ('' if name == 'index.html' else name)
    graph = json.dumps({'@context': 'https://schema.org', '@graph': data}, ensure_ascii=False, indent=1).replace('</', '<\\/')
    (ROOT / name).write_text(f'''<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
<meta name="description" content="{description}">
<link rel="canonical" href="{address}">
<link rel="icon" href="icon.png">
<link rel="stylesheet" href="style.css">
<meta property="og:type" content="website">
<meta property="og:title" content="{title}">
<meta property="og:description" content="{description}">
<meta property="og:url" content="{address}">
<meta property="og:image" content="{URL}social-preview.jpg">
<meta name="twitter:card" content="summary_large_image">
<script type="application/ld+json">
{graph}
</script>
</head>
<body>
<header><a class="brand" href="./"><img src="icon.png" width="32" height="32" alt="">Galaxy Link</a>
<nav><a href="copy-paste-samsung-mac.html">Copy and paste</a> <a href="android-mac-apps.html">Compare apps</a> <a href="{REPO}">GitHub</a></nav></header>
<main>
{body}
</main>
<footer>
<p>Galaxy Link is free under the Apache 2.0 licence. <a href="{REPO}">Source code</a> · <a href="{REPO}/blob/main/SECURITY.md">Security</a> · <a href="{REPO}/issues/new/choose">Report a problem</a></p>
<p>An independent project, not affiliated with Samsung or Apple. Updated <time datetime="{UPDATED}">29 December 2026</time>.</p>
</footer>
</body>
</html>
''')
    return address


ACTIONS = f'<p class="actions"><a class="button" href="{REPO}#install">Install Galaxy Link</a> <a class="button quiet" href="{REPO}">See it on GitHub</a></p>'
SOFTWARE = {
    '@type': 'SoftwareApplication', '@id': URL + '#app', 'name': 'Galaxy Link', 'url': URL,
    'description': 'Free, open-source app that shares clipboard, notifications, files, web pages and calls between a Samsung Galaxy phone and a Mac.',
    'applicationCategory': 'UtilitiesApplication', 'operatingSystem': 'macOS 15 or newer on Apple silicon; Android 11 or newer',
    'softwareVersion': VERSION, 'datePublished': '2026-12-29', 'license': 'https://www.apache.org/licenses/LICENSE-2.0',
    'downloadUrl': REPO + '/releases', 'sameAs': REPO, 'image': URL + 'social-preview.jpg', 'screenshot': URL + 'screens-dark.png',
    'offers': {'@type': 'Offer', 'price': '0', 'priceCurrency': 'USD'},
    'author': {'@type': 'Person', 'name': 'Nainish Rai', 'url': 'https://github.com/Nainish-Rai'},
}

questions, questions_data = faq([
    ('Does Samsung have Phone Link or Link to Windows for Mac?', 'No. Link to Windows connects Galaxy phones to Windows PCs. Galaxy Link is an independent app that offers similar features on a Mac.'),
    ('Can I get Apple’s ecosystem features with a Samsung phone?', 'Many of them. Galaxy Link brings a shared clipboard, tab Handoff, notifications with replies, calls on the Mac, phone-as-camera and Find My Phone to a Galaxy and a Mac. It can’t bring iMessage, FaceTime or iPhone Mirroring.'),
    ('Does it work without Wi-Fi?', 'Yes, after pairing. It uses Bluetooth when the devices are near each other, and mobile data when they are apart. Pairing itself needs both on the same Wi-Fi.'),
    ('Does it work with Pixel, OnePlus or other Android phones?', 'It might, but nobody has tested it. Galaxy Link is made for Samsung Galaxy phones.'),
    ('Is my data sent to a server?', 'Your clipboard, messages and files go straight from one device to the other over TLS 1.3. For the mobile data connection, the public services PeerJS and Google STUN help the devices find each other. They can see connection details such as IP addresses, but not what you send.'),
    ('Why does Google Play Protect block Galaxy Link?', 'In many countries, India included, Play Protect blocks any app downloaded in a browser that can ask for notification or accessibility access. Galaxy Link needs notification access to show phone alerts on the Mac. You can <a href="' + REPO + '#play-protect-blocks-the-app">install it from the Mac over USB</a> with Play Protect left on.'),
    ('Is Galaxy Link free?', 'Yes. It is open source under the Apache 2.0 licence, with no paid version, account, ads or tracking.'),
    ('What is Galaxy Link written in?', 'About 74% <a href="https://blood-lang.org">Blood</a>, a programming language from Anomaly, with Java for Android’s screens and some C. The Mac app is 3.8 MB.'),
])
home = page('index.html', 'Galaxy Link: use a Samsung Galaxy with your Mac', 'Free, open-source app that shares clipboard, notifications, files, tabs and calls between a Samsung Galaxy phone and a Mac. No account. Written in Blood.', f'''
<section class="hero"><div>
<h1>Apple’s ecosystem. Samsung phone.</h1>
<p class="lead">Galaxy Link is a free, open-source app that shares your clipboard, notifications, files, tabs and calls between a Samsung Galaxy phone and a Mac.</p>
{ACTIONS}
<p class="small">Beta. Needs a Mac with Apple silicon on macOS 15 or newer, and a Galaxy with Android 11 or newer.</p></div>
<img src="preview.webp" width="720" height="405" alt="Copying a photo on a Galaxy phone and pasting it on a Mac">
</section>
<h2>What it does</h2>
<div class="grid">
<div><h3>Shared clipboard</h3><p>Copy text or a picture on the phone and paste it on the Mac. Text also goes the other way.</p></div>
<div><h3>Notifications and replies</h3><p>See phone alerts on the Mac, answer them, and clear them on both.</p></div>
<div><h3>Files</h3><p>Send up to 256 MB per file in both directions, from Finder or the Android share menu.</p></div>
<div><h3>Tabs</h3><p>Send the page you are reading to the other device.</p></div>
<div><h3>Calls</h3><p>Answer on the Mac with its microphone and speakers.</p></div>
<div><h3>Camera</h3><p>Take a photo with the phone and it lands in the Finder folder you chose.</p></div>
<div><h3>Find my phone</h3><p>Make it ring from the Mac.</p></div>
<div><h3>Auto lock</h3><p>The Mac locks when you walk away with your phone.</p></div>
<div><h3>Clipboard history</h3><p>Press ⌥V to search what you copied in the last hour.</p></div>
</div>
<p><img src="screens-dark.png" width="1885" height="1096" loading="lazy" alt="Galaxy Link on a Galaxy phone, its menu bar panel on a Mac, and its settings"></p>
<h2>How to connect a Samsung Galaxy to a Mac</h2>
<ol>
<li>On the Mac, paste this into Terminal: <pre><code>{INSTALL}</code></pre></li>
<li>On the phone, download the APK from <a href="{REPO}/releases">Releases</a> and open it.</li>
<li>Put both on the same Wi-Fi and scan the QR code the Mac shows.</li>
<li>Check that both show the same six digits, then click <b>Pair</b> on the Mac.</li>
</ol>
<p>The <a href="{REPO}#install">full instructions</a> cover the disk image, Samsung’s Auto Blocker and Android’s restricted settings. If Google says <b>App blocked to protect your device</b>, <a href="{REPO}#play-protect-blocks-the-app">install it from the Mac instead</a>.</p>
<h2>Questions</h2>
{questions}
''', [SOFTWARE, questions_data, {'@type': 'WebSite', 'name': 'Galaxy Link', 'url': URL}])

copy_questions, copy_data = faq([
    ('Why doesn’t text I copy on the phone appear on the Mac by itself?', 'Android stops apps from reading the clipboard in the background. Tap <b>Copy to Mac</b> in Quick Settings after copying, or turn on Galaxy Link’s copy detection in Accessibility settings.'),
    ('Can I copy a picture from a Samsung phone to a Mac?', 'Yes. Copy the picture and tap <b>Copy to Mac</b>, or open it in Gallery and choose <b>Share</b>, then <b>Send to Mac</b>. Press ⌘V on the Mac.'),
    ('Is there a size limit?', 'Text can be up to 16 KB. Pictures are made smaller to fit 8 MB over Wi-Fi. For originals and large files, send a file instead.'),
    ('Are passwords copied too?', 'Galaxy Link skips items marked as sensitive and text that looks like a common code or password. It can miss some, so pause sync before you copy something secret.'),
    ('Can I do this without installing an app?', 'Not as a shared clipboard. On Galaxy phones where Quick Share supports Apple devices, you can send files with AirDrop. For text, you can also message yourself or use a shared note.'),
])
copy = page('copy-paste-samsung-mac.html', 'How to copy and paste between a Samsung phone and a Mac', 'Share one clipboard between a Samsung Galaxy and a Mac, for text and pictures. Three steps, free and without an account.', f'''
<h1>How to copy and paste between a Samsung phone and a Mac</h1>
<p class="lead">Install Galaxy Link on both and pair them with a QR code. After that, text you copy on the Mac can be pasted on the phone, and one tap sends what you copied on the phone to the Mac.</p>
<ol>
<li><b>Install it on both.</b> Follow the <a href="{REPO}#install">install steps</a>. It is free.</li>
<li><b>Pair once.</b> With both on the same Wi-Fi, scan the code on the Mac and compare the six digits.</li>
<li><b>Mac to phone:</b> copy with ⌘C, then paste on the phone.</li>
<li><b>Phone to Mac:</b> copy, tap <b>Copy to Mac</b> in Quick Settings, then press ⌘V on the Mac.</li>
</ol>
<p><img src="copy.jpg" width="800" height="450" alt="A photo copied on a Galaxy phone, pasted into a document on a Mac"></p>
<p>To add the tile, open Quick Settings on the phone, tap the edit button and drag in <b>Copy to Mac</b>.</p>
{ACTIONS}
<h2>Questions</h2>
{copy_questions}
''', [copy_data, {**SOFTWARE}, {'@type': 'BreadcrumbList', 'itemListElement': [
    {'@type': 'ListItem', 'position': 1, 'name': 'Galaxy Link', 'item': URL}, {'@type': 'ListItem', 'position': 2, 'name': 'Copy and paste between Samsung and Mac'}]}])

APPS = [
    ('Galaxy Link', URL, 'A Samsung Galaxy and a Mac that should feel like one set', 'Free, open source', 'Clipboard, notifications and replies, files, tabs, calls, camera, auto lock. Falls back to Bluetooth and mobile data.', 'New beta. One phone and one Mac. No screen mirroring. Not notarized by Apple.'),
    ('KDE Connect', 'https://kdeconnect.kde.org', 'Any Android phone, and people who also use Linux or Windows', 'Free, open source', 'Files, links, notifications and replies, media control, remote input, commands.', 'Also runs on Linux and Windows.'),
    ('NectarLink', 'https://nectarlink.org', 'Any Android phone, mostly with a Windows or Linux PC', 'Free, open source', 'Notifications and replies, calls, clipboard, files, photos, screen mirroring, phone apps in windows.', 'The Mac version is a preview. Needs macOS 14.4 or newer.'),
    ('TwinDesk', 'https://github.com/InukaAsith/TwinDesk', 'Several computers and phones, including iPhone', 'Free, open source', 'One mouse and keyboard for every computer, plus clipboard, files, notifications, calls, camera and phone apps in windows.', 'Runs on Mac, Windows, Linux, Android and in a browser.'),
    ('AirSync', 'https://sameerasw.com/airsync', 'Screen mirroring and any Android phone', 'Free, with a paid AirSync+', 'Notifications and replies, clipboard, files, and mirroring in the paid tier.', 'Works over your local network or a private network such as Tailscale.'),
    ('Droppy', 'https://getdroppy.app', 'A notch or Dynamic Island on the Mac', 'Paid once, free trial', 'File and clipboard sharing with Android and iPhone, plus many Mac extras.', 'Not open source as far as we could find.'),
    ('LocalSend', 'https://localsend.org', 'Sending files between any devices now and then', 'Free, open source', 'Files and text over the local network.', 'Made for sending things, not for a shared clipboard or notifications.'),
]
rows = ''.join(f'<tr><th scope="row"><a href="{u}">{n}</a></th><td>{b}</td><td>{p}</td><td>{d}</td><td>{l}</td></tr>\n' for n, u, b, p, d, l in APPS)
apps_questions, apps_data = faq([
    ('What is the best app to connect a Samsung phone to a Mac?', 'For one Galaxy and one Mac, Galaxy Link covers much of what an iPhone does with a Mac, for free. We make it, and it is a beta. For an established app that works with any Android phone, choose KDE Connect. For screen mirroring, look at NectarLink, or at AirSync’s paid tier. To share one mouse and keyboard between computers, choose TwinDesk.'),
    ('Is there an AirDrop for Android and Mac?', 'Many recent Android phones, including Samsung ones, can use AirDrop through Quick Share. For other phones, LocalSend and Galaxy Link send files between Android and a Mac.'),
    ('Which of these are open source?', 'Galaxy Link, KDE Connect, NectarLink, TwinDesk, AirSync and LocalSend publish their source code.'),
])
apps = page('android-mac-apps.html', 'Best apps to connect an Android phone to a Mac (2026)', 'Galaxy Link, KDE Connect, NectarLink, TwinDesk, AirSync, Droppy and LocalSend compared: what each does, what it costs, and which to choose.', f'''
<h1>Apps that connect an Android phone to a Mac</h1>
<p class="lead">For a Samsung Galaxy and a Mac, try Galaxy Link. For any Android phone, KDE Connect is the established free choice. For screen mirroring, look at NectarLink or AirSync. To share a mouse and keyboard between several computers, look at TwinDesk. To send a file now and then, LocalSend is enough.</p>
<p class="small">We make Galaxy Link, so read this with that in mind. The rest comes from each project’s own website on 29 December 2026.</p>
<div class="scroll"><table>
<thead><tr><th>App</th><th>Best for</th><th>Price</th><th>What it does</th><th>Good to know</th></tr></thead>
<tbody>
{rows}</tbody></table></div>
<p>Did we get something wrong? <a href="{REPO}/issues/new/choose">Tell us</a> and we’ll fix it.</p>
{ACTIONS}
<h2>Questions</h2>
{apps_questions}
''', [apps_data, {'@type': 'ItemList', 'name': 'Apps that connect an Android phone to a Mac', 'itemListElement': [
    {'@type': 'ListItem', 'position': i + 1, 'name': a[0], 'url': a[1]} for i, a in enumerate(APPS)]}])

(ROOT / 'sitemap.xml').write_text('<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' + ''.join(
    f'<url><loc>{u}</loc><lastmod>{UPDATED}</lastmod></url>\n' for u in (home, copy, apps)) + '</urlset>\n')
