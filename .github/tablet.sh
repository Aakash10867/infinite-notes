#!/bin/bash
# Runs the whole session on the emulator and always brings back pictures, logs and, if it hangs, a thread dump.
APP=com.aakash.infinitenotes
adb logcat -c; adb logcat -G 16M
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
timeout 540 adb shell am instrument -w $APP.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
mkdir -p shots
if ! grep -qE "^(OK|FAILURES|INSTRUMENTATION_CODE)" result.txt; then
  echo "HUNG" >> result.txt; adb root; sleep 3
  adb shell "kill -3 \$(pidof $APP)"; sleep 4
  adb shell "cat /data/anr/* 2>/dev/null" > shots/threads.txt
  adb exec-out screencap -p > shots/stuck.png
fi
cp result.txt shots
adb pull /sdcard/Android/media/$APP shots
adb logcat -d > shots/log.txt
grep -q "^OK" result.txt
