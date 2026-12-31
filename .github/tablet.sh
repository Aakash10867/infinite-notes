#!/bin/bash
# Runs the whole session on the emulator and always brings back pictures, logs and, if it hangs, a thread dump.
APP=com.aakash.infinitenotes
A="timeout -k 5 60 adb"
mkdir -p shots
# The simulator's own apps must not cover ours with "isn't responding" boxes or eat its time.
$A shell settings put global hide_error_dialogs 1
for p in com.google.android.gm com.google.android.youtube com.google.android.apps.messaging com.google.android.apps.photos com.android.chrome com.google.android.apps.wellbeing com.google.android.as com.google.android.googlequicksearchbox; do $A shell pm disable-user --user 0 $p >/dev/null 2>&1; done
sleep 20
$A logcat -c; $A logcat -G 16M
$A install -r app/build/outputs/apk/debug/app-debug.apk
$A install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
if [ -s /tmp/lecture.m4a ]; then $A push /tmp/lecture.m4a /data/local/tmp/lecture.m4a >/dev/null; $A shell chmod 644 /data/local/tmp/lecture.m4a; fi
# The app itself is given the key, never the logs or the command line.
if [ -n "$GEMINI" ]; then (umask 077; printf %s "$GEMINI" > /tmp/key); $A push /tmp/key /data/local/tmp/key >/dev/null; $A shell chmod 644 /data/local/tmp/key; fi
(adb logcat > shots/log.txt 2>/dev/null &)
timeout -k 5 1700 adb shell am instrument -w -e class $APP.PenTest#$(cat .github/only 2>/dev/null || echo wholeSession) $APP.test/androidx.test.runner.AndroidJUnitRunner > result.txt 2>&1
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
# These files become public: any that holds the key is thrown away.
$A shell rm -f /data/local/tmp/key /data/local/tmp/lecture.m4a
if [ -s /tmp/key ]; then for f in $(grep -rlaF -f /tmp/key shots app/build/reports result.txt 2>/dev/null); do echo "removed $f"; rm -f "$f"; done; rm -f /tmp/key; fi
grep -q "^OK" result.txt
