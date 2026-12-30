#!/bin/bash
# Runs the whole session on the emulator and always brings back pictures, logs and, if it hangs, a thread dump.
APP=com.aakash.infinitenotes
A="timeout -k 5 60 adb"
mkdir -p shots
$A logcat -c; $A logcat -G 16M
$A install -r app/build/outputs/apk/debug/app-debug.apk
$A install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
(adb logcat > shots/log.txt 2>/dev/null &)
timeout -k 5 620 adb shell am instrument -w $APP.test/androidx.test.runner.AndroidJUnitRunner > result.txt 2>&1
cat result.txt
if ! grep -qE "^(OK|FAILURES|INSTRUMENTATION_CODE)" result.txt; then
  echo "HUNG" >> result.txt
  $A exec-out screencap -p > shots/stuck.png
  $A root; sleep 3
  timeout -k 5 20 adb shell "kill -3 \$(pidof $APP)"; sleep 4
  $A shell "cat /data/anr/* 2>/dev/null" > shots/threads.txt
fi
cp result.txt shots
$A pull /sdcard/Android/media/$APP shots
pkill -f "adb logcat"
grep -q "^OK" result.txt
