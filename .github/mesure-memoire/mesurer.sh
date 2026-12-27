#!/usr/bin/env bash
# mesurer.sh <sortie> <variante>... : mémoire de <variante>.apk à l'accueil, à Paris. Jetable.
set -euo pipefail
out=$1; shift; noms="$*"
image="system-images;android-34;default;x86_64"
bin="$ANDROID_HOME/cmdline-tools/latest/bin"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$out" "$ANDROID_AVD_HOME"
sudo chmod 666 /dev/kvm
"$bin/sdkmanager" emulator platform-tools "$image" < <(yes 2> /dev/null) > /dev/null
echo no | "$bin/avdmanager" create avd -n essai -k "$image" -d pixel_6 --force > /dev/null
"$ANDROID_HOME/emulator/emulator" -avd essai -no-window -no-audio -no-boot-anim -no-snapshot -memory 4096 \
  -partition-size 6000 -gpu swiftshader_indirect > "$out/emulateur.txt" 2>&1 &
emu=$!
adb="$ANDROID_HOME/platform-tools/adb"
trap '"$adb" emu kill > /dev/null 2>&1 || kill "$emu" 2> /dev/null || true' EXIT
timeout 300 "$adb" wait-for-device
timeout 300 "$adb" shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
sleep 30
aapt2=$(find "$ANDROID_HOME/build-tools" -name aapt2 | sort -V | tail -1)
declare -A P
ouvrir() { # variante attente
  local v
  for v in $noms; do "$adb" shell am force-stop "${P[$v]:-rien}"; done; sleep 2
  "$adb" emu geo fix 2.3522 48.8566 > /dev/null
  "$adb" shell am start -W -n "${P[$1]}/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
  for _ in $(seq "$2"); do "$adb" emu geo fix 2.3522 48.8566 > /dev/null; sleep 3; done
}
for v in $noms; do
  P[$v]=$("$aapt2" dump packagename "$v.apk")
  "$adb" install "$v.apk" > /dev/null
  for q in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do "$adb" shell pm grant "${P[$v]}" "android.permission.$q"; done
  ouvrir "$v" 14
  "$adb" shell uiautomator dump /sdcard/ecran.xml > /dev/null
  read -r x1 y1 x2 y2 <<< "$("$adb" shell cat /sdcard/ecran.xml | grep -o 'text="Continuer"[^>]*' | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')"
  "$adb" shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
  sleep 90
done
lire() { # variante tour moment
  local f="$out/$1-$2-$3.txt"
  "$adb" shell dumpsys meminfo "${P[$1]}" | tr -d '\r' > "$f"
  sed -n '/App Summary/,/TOTAL PSS/p' "$f" | sed "s/^/MEM $1 $2 $3 /"
  grep -E 'Native Heap|\.so mmap|\.apk mmap|\.dex mmap|\.oat mmap|Other mmap|Unknown' "$f" | sed "s/^/DET $1 $2 $3 /" || true
}
for tour in 1 2 3; do
  for v in $noms; do
    ouvrir "$v" 12
    lire "$v" "$tour" accueil
    # Carte déplacée dans tous les sens, comme en cherchant un lieu.
    for g in "900 700 200 700" "900 700 200 700" "540 300 540 900" "200 700 900 700" "540 900 540 300" "540 900 540 300"; do
      "$adb" shell input swipe $g 250; sleep 4
    done
    sleep 5
    lire "$v" "$tour" deplacee
    if [ "$tour" = 1 ]; then "$adb" exec-out screencap -p > "$out/$v.png"; fi
  done
done
mogrify -resize 25% "$out"/*.png && montage "$out"/*.png -tile 4x1 -geometry +4+0 -quality 55 "$out/planche.jpg" && base64 -w 3000 "$out/planche.jpg" | sed 's/^/PLANCHE /' || true
