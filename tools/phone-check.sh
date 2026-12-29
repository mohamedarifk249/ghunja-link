#!/bin/bash
# Runs inside the emulator step: walk through the first screens and keep pictures plus any crash.
mkdir -p shots
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "shots/$1.png"; }
# tap the middle of the first element whose text or description contains $1
tap() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  python3 - "$1" <<'P' > /tmp/xy
import re,sys
s=open('/tmp/u.xml',encoding='utf-8').read()
for n in re.findall(r'<node [^>]*>',s):
    if any(sys.argv[1] in v for v in re.findall(r'(?:text|content-desc)="([^"]*)"',n)):
        a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()); print((a+c)//2,(b+d)//2); break
P
  read -r x y < /tmp/xy && adb shell input tap "$x" "$y" || echo "not found: $1" | tee -a shots/notes.txt
}
adb install ghunja.apk
adb logcat -c
adb shell am start -W -n com.ghunja.app/.MainActivity | tee shots/start.txt
shot 1-name 4
adb shell wm size
tap "اكتب اسمك"; sleep 1; adb shell input text "Nour"; sleep 1; adb shell input keyevent 4
shot 2-name-typed 1
tap "كمّل"; shot 3-home
tap "افتح جلسة"; shot 4-lobby 6
tap "اختار الفيديو"; shot 5-pick
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://youtu.be/jNQXAC9IVRw" -n com.ghunja.app/.MainActivity
shot 6-youtube 15
tap "كبّر الشاشة"; shot 7-wide 5
adb logcat -d -b crash > shots/crash.txt
adb logcat -d | grep -E "ghunja|AndroidRuntime|chromium" | tail -150 > shots/log.txt
exit 0
