#!/bin/bash
# Runs on GitHub (smoke.yml, check = chat): logs in to Telegram's test servers with a throwaway test number
# (99966XYYYY, the code is the digit X five times) and shows Zengram's themes in a chat.
. tools/phone.sh
DATA=/data/data/$P
DC=2
NUMBER=66$DC$(printf '%04d' $((RANDOM % 10000)))

open_app() { adb shell am start -W -n $P/org.telegram.messenger.DefaultIcon > /dev/null; sleep "${1:-6}"; }
said() {
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    echo "SCREEN $(adb exec-out cat /sdcard/ui.xml | grep -oE '(text|content-desc)="[^"]+"' | sort -u | tr '\n' ' ' | cut -c1-900)"
}
until_said() { # words, seconds
    for ((n = 0; n < $2; n += 4)); do
        adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
        adb exec-out cat /sdcard/ui.xml | grep -qiE "$1" && return
        sleep 3
    done
    echo "NEVER SAID $1"
}
kill_app() { adb shell am force-stop $P; sleep 2; }

adb root; sleep 3; adb wait-for-device
adb shell settings put global hide_error_dialogs 1
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher
adb install -g app.apk || exit 1
adb logcat -c
open_app 15
kill_app
# The first flag of the file is "test servers". The switch on the login page is shown only when it is on.
adb shell ls -l $DATA/files | grep tgnet
adb pull $DATA/files/tgnet.dat tgnet.dat
python3 - <<'PY'
data = open('tgnet.dat', 'rb').read()
false, true = (0xbc799737).to_bytes(4, 'little'), (0x997275b5).to_bytes(4, 'little')
print('FLAG at', data.find(false))
open('tgnet.dat', 'wb').write(data.replace(false, true, 1))
PY
adb push tgnet.dat /data/local/tmp/tgnet.dat
adb shell "cat /data/local/tmp/tgnet.dat > $DATA/files/tgnet.dat"
open_app 10
tap 'start messaging'; sleep 5
said
tap 'test'; sleep 3; tap 'test'; sleep 6 # off and on again: the addresses of the test servers
shot login
tap '^[0-9]* *country code$'; sleep 1; adb shell input keyevent KEYCODE_MOVE_END
for i in 1 2 3 4; do adb shell input keyevent DEL; done
# No country has this code, so the page leaves one digit in the first field and moves the others to the second one,
# before the digits of the example that stays there.
adb shell input text 99966; sleep 2
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
EXTRA=$(adb exec-out cat /sdcard/ui.xml | python3 -c "import re,sys; f=[re.sub(r'\D','',t) for t in re.findall(r'text=\"(9966[0-9 ]*)\"', sys.stdin.read())]; print(len(f[0]) - 4 if f else 0)")
echo "EXTRA digits: $EXTRA"
adb shell input keyevent KEYCODE_MOVE_END
for ((i = 0; i < EXTRA; i++)); do adb shell input keyevent DEL; done
adb shell input text ${NUMBER#66}; sleep 2
said
shot number
adb shell input keyevent ENTER
until_said '"yes"|enter code' 60
tap '^yes$'
until_said 'enter code' 90
said
shot code
sleep 3
for i in 1 2 3; do adb shell input tap 540 1822; sleep 1; done # "2" on the keyboard of the app, the code is 22222
shot digits
for i in 1 2; do adb shell input tap 540 1822; sleep 1; done
sleep 2
shot sent
until_said 'first name|"settings"|"chats"' 60
said
shot name
if adb exec-out cat /sdcard/ui.xml | grep -qi 'first name'; then
    tap 'first name'; sleep 1
    adb shell input text Rain; sleep 1
    adb shell input keyevent ENTER; sleep 1; adb shell input keyevent ENTER; sleep 4
    said
    tap '^(done|next)$'; sleep 4
    said
    tap '^(accept|agree.*|ok)$'
    until_said '"settings"|"chats"' 60
fi
shot inside
said

chat() {
    adb shell am start -W -a android.intent.action.VIEW -d "tg://resolve?phone=999$NUMBER" $P > /dev/null; sleep 6
}
chat
tap '^message$'; sleep 1
for text in Hello The%srain%sshould%sfall%sbehind%sthese%smessages; do
    adb shell input text "$text"; sleep 1
    tap '^send$'; sleep 2
done
shot chat
said
PREFS=$DATA/shared_prefs/mainconfig.xml
adb shell "grep -E 'theme|lite_mode' $PREFS"
theme() { # name of the theme, name of the picture
    kill_app
    adb pull $PREFS prefs.xml > /dev/null
    python3 - "$1" <<'PY'
import sys, xml.etree.ElementTree as xml
tree = xml.parse('prefs.xml')
for node in [n for n in tree.getroot() if n.get('name') == 'theme']:
    tree.getroot().remove(node)
xml.SubElement(tree.getroot(), 'string', name='theme').text = sys.argv[1]
tree.write('prefs.xml', encoding='utf-8', xml_declaration=True)
PY
    adb push prefs.xml /data/local/tmp/prefs.xml > /dev/null
    adb shell "cat /data/local/tmp/prefs.xml > $PREFS"
    open_app 5
    chat
    shot "$2"
}
theme 'ZEN' zen
adb pull $DATA/shared_prefs/zengram.xml zengram.xml > /dev/null 2>&1 || echo '<map />' > zengram.xml
adb shell am force-stop $P
sed 's#</map>#<int name="zen_background" value="1" /></map>#; s#<map />#<map><int name="zen_background" value="1" /></map>#' zengram.xml > waves.xml
adb push waves.xml /data/local/tmp/waves.xml > /dev/null
adb shell "cat /data/local/tmp/waves.xml > $DATA/shared_prefs/zengram.xml"
theme 'ZEN' waves
adb push zengram.xml /data/local/tmp/waves.xml > /dev/null
adb shell am force-stop $P
adb shell "cat /data/local/tmp/waves.xml > $DATA/shared_prefs/zengram.xml"
theme 'ZEN Obsidian' obsidian
theme 'ZEN Depth' depth
theme 'Zengram Rain' rain
sleep 2
shot rain2
echo '--- crashes'
adb logcat -d -b crash | tail -80
echo '--- log of the app'
adb logcat -d --pid="$(adb shell pidof $P | tr -d '\r')" '*:W' | tail -40
