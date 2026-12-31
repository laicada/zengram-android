#!/bin/bash
# Runs on GitHub (smoke.yml): opens the installed app and prints screenshots and crashes into the log.
. tools/phone.sh

adb install -g app.apk || exit 1
adb shell settings put global hide_error_dialogs 1
adb logcat -c
adb shell am start -W -n $P/org.telegram.messenger.DefaultIcon
sleep 20
shot start
services
tap 'start messaging'
sleep 8
shot login
tap '^(continue|allow|ok)$'
sleep 3
shot login2
adb shell input keyevent BACK
adb shell input keyevent HOME
sleep 5
echo "PID after going home: $(adb shell pidof $P)"
services
adb shell am start -W -n $P/org.telegram.messenger.DefaultIcon
sleep 4
shot again
echo '--- crashes'
adb logcat -d -b crash | tail -80
echo '--- services in the system log'
adb logcat -d -b system,events | grep -iE 'NotificationsService|foreground.?service|am_.*service.*zengram' | tail -30
echo '--- log of the app'
adb logcat -d --pid="$(adb shell pidof $P | tr -d '\r')" '*:W' | tail -60
