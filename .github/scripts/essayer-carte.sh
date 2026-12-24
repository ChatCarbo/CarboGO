#!/usr/bin/env bash
# Essai de la carte hors ligne sur un émulateur : la carte de l'Île-de-France se télécharge
# en entier, puis s'affiche sans réseau. essayer-carte.sh <apk x86_64> <dossier de sortie>
set -euo pipefail
apk=$1 out=$2
# L'APK d'essai peut avoir son propre identifiant.
pkg=$("$(find "$ANDROID_HOME/build-tools" -name aapt2 | sort -V | tail -1)" dump packagename "$apk")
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
photo 1-en-ligne 2.3522 48.8566
[ -z "$(etat)" ] || { echo "::error title=Option ignorée::carte téléchargée sans être demandée"; exit 1; }
# Option activée comme dans les réglages (fichier de préférences de l'app de test).
"$adb" shell am force-stop "$pkg"
prefs=$("$adb" shell "run-as $pkg cat shared_prefs/carbogo.xml" 2> /dev/null | sed 's#</map>##; s#<map />#<map>#')
printf '%s\n<boolean name="offline_map" value="true" />\n</map>\n' "${prefs:-<map>}" | "$adb" shell "run-as $pkg sh -c 'mkdir -p shared_prefs && cat > shared_prefs/carbogo.xml'"
"$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
debut=$(date +%s)
for i in $(seq 200); do etat | grep -q '"cells"' && break; sleep 3; done
etat | grep -q '"cells"' || { echo "::error title=Carte absente::rien n'a été installé en 10 minutes"; exit 1; }
etat | jq -r --arg t "$(($(date +%s) - debut))" '"::notice title=Carte installée::\(.cells | length) morceaux en \($t) s, \([.cells[][4]] | add / 1000000 | floor) Mo de tuiles, version \(.version)"'
"$adb" shell "run-as $pkg du -sk files/carte-auto" || true
photo 2-carte-installee 2.3522 48.8566
"$adb" shell cmd connectivity airplane-mode enable
photo 3-paris-sans-reseau 2.3522 48.8566
photo 4-epernon-sans-reseau 1.6760 48.6100
photo 5-creil-sans-reseau 2.4690 49.2640
# Planche lisible dans le journal du job (les artefacts demandent un compte GitHub).
montage "$out"/*-c.png -tile 5x1 -geometry 300x+4+0 -quality 55 "$out/planche.jpg"
base64 -w 3000 "$out/planche.jpg" | sed 's/^/PLANCHE /'
exit "$rate"
