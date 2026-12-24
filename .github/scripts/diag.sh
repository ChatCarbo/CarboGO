#!/usr/bin/env bash
# Essai de la carte automatique sur un émulateur : la carte se télécharge autour de la
# position, puis s'affiche sans réseau. essayer-carte.sh <apk x86_64> <dossier de sortie> [paquet]
set -euo pipefail
apk=$1 out=$2
pkg=io.github.chatcarbo.carbogo
image="system-images;android-34;default;x86_64"
bin="$ANDROID_HOME/cmdline-tools/latest/bin"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$out" "$ANDROID_AVD_HOME"
sudo chmod 666 /dev/kvm
"$bin/sdkmanager" emulator platform-tools "$image" < <(yes 2> /dev/null) > /dev/null
echo no | "$bin/avdmanager" create avd -n essai -k "$image" -d pixel_6 --force > /dev/null
"$ANDROID_HOME/emulator/emulator" -avd essai -no-window -no-audio -no-boot-anim -no-snapshot \
  -partition-size 6000 -gpu swiftshader_indirect > "$out/emulateur.txt" 2>&1 &
emu=$!
adb="$ANDROID_HOME/platform-tools/adb"
trap '"$adb" emu kill > /dev/null 2>&1 || kill "$emu" 2> /dev/null || true' EXIT
timeout 300 "$adb" wait-for-device
timeout 300 "$adb" shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'

prepare() {
  "$adb" install -r "$1" > /dev/null
  for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do "$adb" shell pm grant "$pkg" android.permission.$p || true; done
}
vue() { # nom
  "$adb" shell am force-stop "$pkg"; "$adb" logcat -c
  "$adb" emu geo fix 2.3522 48.8566 > /dev/null
  "$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
  for _ in $(seq "${2:-12}"); do "$adb" emu geo fix 2.3522 48.8566 > /dev/null; sleep 3; done
  "$adb" exec-out screencap -p | convert - -crop +0+130 +repage "$out/$1-c.png"
  echo "DIAG $1 $(identify -format '%k' "$out/$1-c.png") couleurs"
}
lscpu | grep 'Model name'
sleep 20
prepare "$apk/main.apk"
vue a1-main; vue a2-main; vue a3-main
prepare "$apk/pr.apk"
vue b0-choix 5
"$adb" shell uiautomator dump /sdcard/ecran.xml > /dev/null
read -r x1 y1 x2 y2 <<< "$("$adb" shell cat /sdcard/ecran.xml | grep -o 'text="Continuer"[^>]*' | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')"
"$adb" shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 45
vue b1-pr; vue b2-pr; vue b3-pr
prepare "$apk/pr-1371.apk"
vue c1-1371; vue c2-1371; vue c3-1371
prepare "$apk/pr-opengl.apk"
vue d1-opengl; vue d2-opengl; vue d3-opengl
prepare "$apk/main.apk"
vue e1-main
montage "$out"/*-c.png -tile 14x1 -geometry 140x+3+0 -quality 50 "$out/planche.jpg"
base64 -w 3000 "$out/planche.jpg" | sed 's/^/PLANCHE /'
