#!/bin/bash
# Common parts of the checks on a virtual phone (smoke.yml).
P=lol.zentrix.zengram

shot() {
    adb exec-out screencap -p > "$1.png"
    python3 - "$1" <<'PY'
import base64, sys
from PIL import Image
name = sys.argv[1]
image = Image.open(name + '.png').convert('RGB')
image.thumbnail((540, 1200))
image.save(name + '.jpg', quality=70)
data = base64.b64encode(open(name + '.jpg', 'rb').read()).decode()
print('SHOT-BEGIN', name)
for i in range(0, len(data), 4000):
    print('SHOT', data[i:i + 4000])
print('SHOT-END', name)
PY
}

tap() { # taps the element whose text or description matches
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb exec-out cat /sdcard/ui.xml > ui.xml
    python3 - "$1" <<'PY'
import re, subprocess, sys
for node in re.findall(r'<node [^>]*>', open('ui.xml', encoding='utf-8', errors='replace').read()):
    said = ' '.join(re.findall(r'(?:text|content-desc)="([^"]*)"', node)).strip()
    if re.search(sys.argv[1], said, re.I):
        a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
        subprocess.run(['adb', 'shell', 'input', 'tap', str((a + c) // 2), str((b + d) // 2)])
        print('TAP', said)
        break
else:
    print('NOT FOUND', sys.argv[1])
PY
}

services() {
    adb shell dumpsys activity services $P | grep -E 'ServiceRecord|isForeground|startRequested|crashCount|createTime' | sed 's/^/SERVICE /' | cut -c1-200
}

