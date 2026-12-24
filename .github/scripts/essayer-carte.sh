#!/usr/bin/env bash
# Essai de la carte automatique sur un émulateur : la carte se télécharge autour de la
# position, puis s'affiche sans réseau. essayer-carte.sh <apk x86_64> <dossier de sortie> [paquet]
set -euo pipefail
apk=$1 out=$2
pkg=${3:-io.github.chatcarbo.carbogo.v2}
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
"$adb" install "$apk" > /dev/null
"$adb" shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION
"$adb" shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION
"$adb" shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS || true

rate=0
photo() { # nom lon lat : ouvre l'app à cet endroit et garde l'écran et le journal
  "$adb" shell am force-stop "$pkg"
  "$adb" logcat -c
  "$adb" emu geo fix "$2" "$3" > /dev/null
  "$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
  for _ in $(seq 12); do "$adb" emu geo fix "$2" "$3" > /dev/null; sleep 3; done
  "$adb" exec-out screencap -p > "$out/$1.png"
  "$adb" logcat -d > "$out/$1.txt"
  convert "$out/$1.png" -crop +0+130 +repage "$out/$1-c.png"
  echo "::notice title=$1::$(grep -E 'Mbgl|MapLibre' "$out/$1.txt" | grep -cE ' [EW] ' || true) alerte(s) MapLibre, $(grep -c 'FATAL EXCEPTION' "$out/$1.txt" || true) plantage(s), $(identify -format '%k' "$out/$1-c.png") couleurs"
  grep -o 'fond de carte : .*' "$out/$1.txt" || true
  if grep -qE 'parse failed|FATAL EXCEPTION' "$out/$1.txt"; then echo "::error title=$1::carte illisible ou plantage"; rate=1; fi
  grep -E 'Mbgl|MapLibre|FATAL EXCEPTION|AndroidRuntime' "$out/$1.txt" | grep -E ' [EW] ' | cut -c1-300 | sort | uniq -c | sort -rn | head -8 || true
}
etat() { "$adb" shell "run-as $pkg cat files/carte-auto/etat.json" 2> /dev/null; }

sleep 20 # le temps que le Wi-Fi de l'émulateur réponde
photo reims-1-premiere-ouverture 4.0335 49.2575
# Rien ne se télécharge avant le choix présenté au premier lancement.
if etat | grep -q '"cells"'; then echo "::error title=Choix ignoré::carte téléchargée avant la réponse"; exit 1; fi
"$adb" shell uiautomator dump /sdcard/ecran.xml > /dev/null
bouton=$("$adb" shell cat /sdcard/ecran.xml | grep -o 'text="Continuer"[^>]*' | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
read -r x1 y1 x2 y2 <<< "$bouton"
"$adb" shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
for i in $(seq 40); do etat | grep -q '"cells"' && break; sleep 3; done
etat | grep -q '"cells"' || { echo "::error title=Carte absente::rien n'a été téléchargé en 2 minutes"; exit 1; }
etat | jq -r '"::notice title=Carte installée::\(.cells | length) morceaux, \([.cells[][4]] | add / 1000000 | floor) Mo de tuiles, version \(.version)"'
"$adb" shell "run-as $pkg du -sk files/carte-auto" || true
photo reims-2-avec-reseau 4.0335 49.2575
"$adb" shell cmd connectivity airplane-mode enable
photo reims-3-sans-reseau 4.0335 49.2575
photo metz-4-sans-reseau-ni-carte 6.1757 49.1193
"$adb" shell cmd connectivity airplane-mode disable
sleep 20
photo paris-5-retour-du-reseau 2.3522 48.8566
sleep 60
etat | jq -r '"::notice title=Carte après Paris::\(.cells | length) morceaux, \([.cells[][4]] | add / 1000000 | floor) Mo de tuiles"'
"$adb" shell cmd connectivity airplane-mode enable
photo paris-6-sans-reseau 2.3522 48.8566
sleep 45 # tuiles de Paris : 1 Mo pièce, lentes sans carte graphique
"$adb" exec-out screencap -p | convert - -crop +0+130 +repage "$out/paris-7-plus-tard-c.png"
# DIAGNOSTIC PROVISOIRE
lscpu | grep -E 'Model name|^CPU\(s\)'
grep CarboDiag "$out/paris-6-sans-reseau.txt" | cut -c1-200 | head -250 | sed 's/^/P6 /'
grep CarboDiag "$out/paris-5-retour-du-reseau.txt" | cut -c1-200 | head -250 | sed 's/^/P5 /'
"$adb" logcat -c
"$adb" shell input swipe 500 700 500 600 400
sleep 15
"$adb" exec-out screencap -p | convert - -crop +0+130 +repage "$out/paris-8-glisse-c.png"
"$adb" logcat -d | grep -E 'CarboDiag|Mbgl' | cut -c1-200 | head -100 | sed 's/^/P8 /'
"$adb" shell top -H -b -n 1 -m 12 | sed 's/^/TOP /'
# Planche lisible dans le journal du job (les artefacts demandent un compte GitHub).
montage "$out"/*-c.png -tile 8x1 -geometry 300x+4+0 -quality 55 "$out/planche.jpg"
base64 -w 3000 "$out/planche.jpg" | sed 's/^/PLANCHE /'
exit "$rate"
