#!/bin/bash
# Runs inside the emulator step: walks through the screens, then shares a film and the screen with a pretend
# second phone (tools/live) and measures what arrives. Keeps pictures, results and any crash in shots/.
mkdir -p shots
notes=shots/notes.txt
APP=com.ghunja.app
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "shots/$1.png"; }
dump() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1; }
# tap the middle of the first element whose text or description contains $1
tap() {
  dump
  python3 - "$1" <<'P' > /tmp/xy
import re,sys
s=open('/tmp/u.xml',encoding='utf-8').read()
for n in re.findall(r'<node [^>]*>',s):
    if any(sys.argv[1] in v for v in re.findall(r'(?:text|content-desc)="([^"]*)"',n)):
        a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()); print((a+c)//2,(b+d)//2); break
P
  read -r x y < /tmp/xy && adb shell input tap "$x" "$y" || echo "not found: $1" | tee -a $notes
}
waitfor() { for _ in $(seq "$3"); do grep -q "^$2" "$1" && return 0; sleep 1; done; echo "never saw: $2" | tee -a $notes; return 1; }
start() { adb shell am start -W -n $APP/.MainActivity "$@"; }
name() { tap "اكتب اسمك"; sleep 1; adb shell input text "Nour"; sleep 1; adb shell input keyevent 4; }

ls -l ghunja.apk | tee -a $notes
unzip -l ghunja.apk | grep "lib/" | tee -a $notes

# The app people install carries phone processors only. The same code is built again for this machine's processor.
export JAVA_HOME=${JAVA_HOME_17_X64:-$JAVA_HOME}
curl -sSL -o /tmp/gradle.zip https://services.gradle.org/distributions/gradle-8.11.1-bin.zip && unzip -q /tmp/gradle.zip -d /tmp
GHUNJA_ABIS=x86_64 /tmp/gradle-8.11.1/bin/gradle assembleRelease --console=plain > /tmp/build.txt 2>&1 || tail -40 /tmp/build.txt >> $notes
cp app/build/outputs/apk/release/app-release.apk /tmp/here.apk

adb install ghunja.apk 2>&1 | tail -1 | tee -a $notes
adb shell pm path $APP | grep -q package || adb install /tmp/here.apk
adb logcat -c
adb shell settings put secure immersive_mode_confirmations confirmed
start | tee shots/start.txt
shot 1-name 4
name; shot 2-name-typed 1
tap "كمّل"; shot 3-home
tap "افتح جلسة"; shot 4-lobby 6
tap "نحضر شنو؟"; shot 5-pick
tap "يوتيوب"; shot 6-youtube-browse 15
adb shell input keyevent 4
sleep 1; tap "ريلز انستا"; shot 7-insta 15
adb shell input keyevent 4
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://youtu.be/jNQXAC9IVRw" -n $APP/.MainActivity
shot 8-youtube 15
tap "كبّر الشاشة"; shot 9-wide 5
tap "صغّر الشاشة"; sleep 2
adb shell input keyevent 4; shot 10-leave 1
tap "اطلع"; shot 11-home-after 3

# ---- live sharing, with a browser as the second phone ----
(sudo apt-get update -qq; sudo apt-get install -y -qq ffmpeg) > /dev/null 2>&1
ffmpeg -loglevel error -f lavfi -i testsrc2=size=1280x720:rate=25 -f lavfi -i "sine=frequency=440:sample_rate=44100" -t 180 \
  -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -b:a 128k /tmp/film.mp4 2>> $notes
adb push /tmp/film.mp4 /data/local/tmp/film.mp4 > /dev/null; adb shell chmod 644 /data/local/tmp/film.mp4

# live <prefix> <apk>
live() {
  export PREFIX=$1
  w=shots/$1live-watch.txt; h=shots/$1live-host.txt
  adb logcat -c; adb logcat -b crash -c
  adb uninstall $APP > /dev/null; adb install "$2" 2>&1 | tail -1 | tee -a $notes
  adb shell pm grant $APP android.permission.RECORD_AUDIO
  adb shell pm grant $APP android.permission.POST_NOTIFICATIONS
  adb shell appops set $APP PROJECT_MEDIA allow
  start > /dev/null; sleep 3
  name; tap "كمّل"; sleep 2
  tap "افتح جلسة"; sleep 6
  dump
  code=$(python3 -c "
import re; s=open('/tmp/u.xml',encoding='utf-8').read(); m=re.search(r'كود الجلسة ((?:\w ){3}\w)\"',s); print(m.group(1).replace(' ','') if m else '')")
  echo "code: $code" | tee -a $notes
  node tools/live/run.mjs watch "$code" > $w 2>&1 &
  sleep 8
  adb shell am start -a android.intent.action.SEND -t video/mp4 --eu android.intent.extra.STREAM file:///data/local/tmp/film.mp4 -n $APP/.MainActivity
  waitfor $w "connection .*connected" 60; shot $1b1-film-live 6
  waitfor $w "ready for the screen" 90
  tap "غيّر الفيديو"; sleep 1; shot $1b2-pick-while-on 1; tap "شاشتي"
  waitfor $w "screen shared " 60; shot $1b3-screen-shared 1
  waitfor $w "ready for the background" 10
  adb shell am start -a android.settings.SETTINGS > /dev/null
  waitfor $w "ready for instagram" 60; shot $1b4-behind 1
  start > /dev/null; sleep 2; tap "وقّف"; sleep 3
  tap "ريلز انستا"; sleep 12; tap "شاركه"
  waitfor $w "instagram shared" 60; shot $1b5-insta-shared 1
  waitfor $w "done" 20
  adb shell input keyevent 4; sleep 1; tap "اطلع"; shot $1b6-home-two 3

  node tools/live/run.mjs host > $h 2>&1 &
  if waitfor $h "code" 30; then
    code=$(sed -n 's/^code .*"code":"\(....\)".*/\1/p' $h)
    adb shell am start -a android.intent.action.VIEW -d "ghunja://join/$code" -n $APP/.MainActivity > /dev/null
    sleep 3; tap "ادخل الجلسة"
    waitfor $h "take a picture" 120; shot $1b7-watching-live 1
    tap "كبّر الشاشة"; shot $1b8-watching-wide 4
  fi
  adb logcat -d -b crash > shots/$1crash.txt
  adb logcat -d | grep -E "ghunja|AndroidRuntime|org.webrtc|jni_zero|chromium" | tail -500 > shots/$1log.txt
}
live "" /tmp/here.apk
# It broke: build once without shrinking the code and try again, to know where to look.
if [ -s shots/crash.txt ]; then
  pkill -f live/run.mjs
  GHUNJA_PLAIN=1 GHUNJA_ABIS=x86_64 /tmp/gradle-8.11.1/bin/gradle assembleRelease --console=plain > /tmp/build2.txt 2>&1 || tail -40 /tmp/build2.txt >> $notes
  live plain- app/build/outputs/apk/release/app-release.apk
fi
exit 0
