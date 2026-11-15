#!/usr/bin/env bash
OUT="flick_capture_$(date +%H%M%S).txt"
PKG=com.delata.nohands

adb logcat -c
adb shell am force-stop $PKG
adb shell am start -n $PKG/.MainActivity >/dev/null
echo "Waiting 8s for the app and GPU delegate to load..."
sleep 8

phase() {
  local name="$1"
  local instruction="$2"
  adb logcat -c
  echo
  echo ">>> PHASE: $name"
  read -r -p "$instruction  Press Enter when you have FINISHED: "
  {
    echo "=================== $name ==================="
    adb logcat -d | grep -E "FLICK STROKE|SWIPE"
    echo "--- FLICK SIG (first 60 lines) ---"
    adb logcat -d | grep "FLICK SIG" | head -60
  } >> "$OUT"
  echo "  EMIT UP:   $(adb logcat -d | grep 'FLICK STROKE' | grep -c 'dir=UP.*verdict=EMIT')"
  echo "  EMIT DOWN: $(adb logcat -d | grep 'FLICK STROKE' | grep -c 'dir=DOWN.*verdict=EMIT')"
  echo "  REJECTED strokes by failed gate:"
  adb logcat -d | grep 'FLICK STROKE' | grep 'verdict=REJECT' \
    | grep -o 'fails=\[[^]]*\]' | sort | uniq -c | sort -rn | sed 's/^/    /'
}

phase "1_FLICK_UP"   "Wrist still. Do 10 finger flicks UP, about 1s apart."
phase "2_FLICK_DOWN" "Wrist still. Do 10 finger flicks DOWN, about 1s apart."
phase "3_PALM_RAISE" "Raise the whole open palm 5 times (should give NO swipes)."
phase "4_IDLE"       "20 seconds of normal behavior: scratch face, reach for a cup, fix hair."

adb logcat -d | grep -E "FATAL|AndroidRuntime" | tail -3 >> "$OUT"
echo
echo "Done. Attach or paste the contents of: $OUT"
