#!/bin/bash
# Runs on GitHub (smoke.yml, check = chat): shows Zengram's themes in a chat. There is no real account: a made-up user
# is written into the settings of the app after the network is turned off, so nothing is sent anywhere.
. tools/phone.sh
DATA=/data/data/$P
ID=777123

open_app() { adb shell am start -W -n $P/org.telegram.messenger.DefaultIcon > /dev/null; sleep "${1:-6}"; }
said() {
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    echo "SCREEN $(adb exec-out cat /sdcard/ui.xml | grep -oE '(text|content-desc)="[^"]+"' | sort -u | tr '\n' ' ' | cut -c1-900)"
}
setting() { # file, type, name, value: written while the app is stopped
    adb shell am force-stop $P; sleep 1
    # a copy left by an unfinished write would replace the new file
    adb shell "[ -f $DATA/shared_prefs/$1.xml.bak ] && mv $DATA/shared_prefs/$1.xml.bak $DATA/shared_prefs/$1.xml"
    adb exec-out cat "$DATA/shared_prefs/$1.xml" > prefs.xml 2> /dev/null
    python3 - "$2" "$3" "$4" <<'PY'
import sys, xml.etree.ElementTree as xml
kind, name, value = sys.argv[1:]
try:
    root = xml.parse('prefs.xml').getroot()
except xml.ParseError:
    root = xml.Element('map')
for node in [n for n in root if n.get('name') == name]:
    root.remove(node)
node = xml.SubElement(root, kind, name=name)
if kind == 'string':
    node.text = value
else:
    node.set('value', value)
xml.ElementTree(root).write('prefs.xml', encoding='utf-8', xml_declaration=True)
PY
    adb push prefs.xml /data/local/tmp/prefs.xml > /dev/null
    adb shell "cat /data/local/tmp/prefs.xml > $DATA/shared_prefs/$1.xml; chown \$(stat -c %u:%g $DATA) $DATA/shared_prefs/$1.xml; restorecon $DATA/shared_prefs/$1.xml"
    echo "SETTING $3: running before the write was over: '$(adb shell pidof $P)'"
    adb shell am force-stop $P # it could have been started again meanwhile, with the old settings
    adb shell "grep -c 'name=.$3' $DATA/shared_prefs/$1.xml"
}
chat() {
    open_app 5
    adb shell am start -W -n $P/org.telegram.messenger.DefaultIcon -a com.tmessages.openchat0 --el userId $ID > /dev/null; sleep 5
}

adb root; sleep 3; adb wait-for-device
adb shell settings put global hide_error_dialogs 1
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
adb install -g app.apk || exit 1
adb logcat -c
open_app 10
tap 'start messaging'; sleep 20 # the app drops a user when it has no key of the server yet
adb shell svc wifi disable; adb shell svc data disable
adb shell cmd connectivity airplane-mode enable
setting userconfing string user "$(python3 - $ID <<'PY'
import base64, struct, sys
def text(value):
    data = bytes([len(value)]) + value.encode()
    return data + b'\0' * (-len(data) % 4)
# user of layer 132: access_hash, first_name, phone, self
print(base64.b64encode(struct.pack('<IIiq', 0x938458c1, 1 | 2 | 16 | 1024, int(sys.argv[1]), 1) + text('Zen') + text('10000000000')).decode())
PY
)"
adb exec-out cat $DATA/shared_prefs/userconfing.xml | grep 'name=.user'
adb shell ls -lZ $DATA/shared_prefs
chat
adb exec-out cat $DATA/shared_prefs/userconfing.xml | grep 'name=.user'
adb logcat -d --pid="$(adb shell pidof $P | tr -d '\r')" | grep -iE 'exception|userconf|SharedPref|at org.telegram' | head -20
said
shot first
tap '^message$'; sleep 1
for text in Hello Rain%sfalls%sbehind%sthe%smessages Quiet; do
    adb shell input text "$text"; sleep 1
    tap '^send$'; sleep 2
done
adb shell input keyevent BACK; sleep 2
said
shot chat
adb shell "grep -E 'theme|lite_mode' $DATA/shared_prefs/mainconfig.xml"
theme() { # name of the theme, name of the picture
    setting mainconfig string theme "$1"
    chat
    shot "$2"
}
theme 'ZEN' zen
setting zengram int zen_background 1
theme 'ZEN' waves
theme 'ZEN Depth' waves_depth
setting zengram int zen_background 0
theme 'ZEN Obsidian' obsidian
theme 'ZEN Depth' depth
theme 'Zengram Rain' rain
sleep 2
shot rain2
echo '--- crashes'
adb logcat -d -b crash | tail -80
echo '--- log of the app'
adb logcat -d --pid="$(adb shell pidof $P | tr -d '\r')" '*:W' | tail -40
