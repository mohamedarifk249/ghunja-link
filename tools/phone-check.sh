#!/bin/bash
# Runs inside the emulator step: a short walk through the screens. Keeps pictures and any crash in shots/.
mkdir -p shots
notes=shots/notes.txt
APP=com.ghunja.app
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "shots/$1.png"; }
dump() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1; }
# tap the middle of the first element whose text or description contains $1, or is exactly it when $1 starts with =
tap() {
  dump
  python3 - "$1" <<'P' > /tmp/xy
import re,sys
s=open('/tmp/u.xml',encoding='utf-8').read()
for n in re.findall(r'<node [^>]*>',s):
    w=sys.argv[1]
    if any((v==w[1:] if w[0]=='=' else w in v) for v in re.findall(r'(?:text|content-desc)="([^"]*)"',n)):
        a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()); print((a+c)//2,(b+d)//2); break
P
  read -r x y < /tmp/xy && adb shell input tap "$x" "$y" || echo "not found: $1" | tee -a $notes
}

ls -l ghunja.apk | tee -a $notes
adb install ghunja.apk 2>&1 | tail -1 | tee -a $notes
adb logcat -c
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am start -W -n $APP/.MainActivity | tee shots/start.txt
shot 01-welcome 2
shot 02-lines 5
sleep 5; shot 03-reason 3
tap "يلا نحضر"; shot 04-who
tap "=رحو"; shot 05-home 3
adb shell input swipe 540 1700 540 700 300; shot 06-home-below 1
adb shell input swipe 540 700 540 1700 300; sleep 1
tap "اكتبي فلم"; sleep 1; adb shell input text "Soul"; adb shell input keyevent 66; sleep 1; adb shell input keyevent 4; sleep 1
tap "=الكل"; shot 07-wishes
adb shell input keyevent 4; sleep 1
tap "ادخلي جلسة"; shot 08-join
adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
adb shell am start -n $APP/.MainActivity > /dev/null; sleep 1
tap "افتحي جلسة"; shot 09-invite 6
tap "نحضر شنو؟"; shot 10-pick
node tools/pretend.mjs "$(python3 -c "
import re; s=open('/tmp/u.xml',encoding='utf-8').read(); m=re.search(r'كود الجلسة ((?:\w ){3}\w)\"',s); print(m.group(1).replace(' ','') if m else '')")" >> $notes 2>&1 &
sleep 9
tap "الشات"; shot 11-talk 2
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://youtu.be/jNQXAC9IVRw" -n $APP/.MainActivity > /dev/null
shot 12-youtube 12
tap "اكتبي رسالة"; shot 13-keyboard 2
adb shell input keyevent 4; sleep 1
tap "كبّري الشاشة"; shot 14-wide 4
tap "صغّر الشاشة"; sleep 2

# ---- the relay, and a film sent through the server, both ways ----
node tools/relay-check.mjs >> $notes 2>&1
(sudo apt-get update -qq; sudo apt-get install -y -qq ffmpeg) > /dev/null 2>&1
ffmpeg -loglevel error -f lavfi -i testsrc2=size=1280x720:rate=25 -f lavfi -i "sine=frequency=440:sample_rate=44100" -t 180 \
  -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -b:a 128k /tmp/film.mp4 2>> $notes
# from anywhere in a session back to the home screen
leave() {
  for _ in 1 2 3 4 5; do
    dump
    grep -q "تطلعي من الجلسة" /tmp/u.xml && { tap "=اطلعي"; sleep 3; return; }
    adb shell input keyevent 4; sleep 2
  done
}
code() { dump; python3 -c "
import re; s=open('/tmp/u.xml',encoding='utf-8').read(); m=re.search(r'كود الجلسة ((?:\w ){3}\w)\"',s); print(m.group(1).replace(' ','') if m else '')"; }
leave
node tools/pieces.mjs host /tmp/film.mp4 > shots/pieces-host.txt 2>&1 &
sleep 6
adb shell am start -a android.intent.action.VIEW -d "ghunja://join/$(sed -n 's/.*code \(....\)$/\1/p' shots/pieces-host.txt)" -n $APP/.MainActivity > /dev/null
sleep 3; tap "=ادخلي"; shot 15-pieces-coming 6; shot 16-pieces-playing 25
wait $!
leave
tap "افتحي جلسة"; sleep 6
node tools/pieces.mjs watch "$(code)" > shots/pieces-watch.txt 2>&1 &
sleep 4
d=/storage/emulated/0/Android/data/$APP/files
adb shell mkdir -p $d; adb push /tmp/film.mp4 $d/film.mp4 > /dev/null
adb shell am start -a android.intent.action.SEND -t video/mp4 --eu android.intent.extra.STREAM file://$d/film.mp4 -n $APP/.MainActivity > /dev/null
shot 17-sending 12; shot 18-sending-pieces 30
wait $!
adb logcat -d -b crash > shots/crash.txt
adb logcat -d | grep -E "ghunja|AndroidRuntime" | tail -300 > shots/log.txt
exit 0
