#!/bin/sh
# Pictures of the app on the emulator (used by the GitHub build)
set -u
app=de.tfrog.youtubedownloader.test
mkdir -p screens
shot() { adb exec-out screencap -p > "screens/$1.png"; }
adb shell settings put global window_animation_scale 0
adb shell settings put global hide_error_dialogs 1
adb logcat -c
adb shell am start -W -n $app/de.tfrog.youtubedownloader.MainActivity
sleep 12; shot 1-start
adb shell am start -W -n $app/de.tfrog.youtubedownloader.MainActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://youtu.be/aqz-KE-bpKQ"
sleep 10; shot 2-shared
sleep 35; shot 3-loaded
adb shell input swipe 500 1500 500 600 300
sleep 2; shot 4-scrolled
adb logcat -d -v brief | grep -E 'AndroidRuntime|EngineTest|chromium|tfrog' | tail -150 > screens/log.txt
exit 0
