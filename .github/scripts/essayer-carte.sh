#!/usr/bin/env bash
# Essai de la carte hors ligne sur un émulateur : la carte de l'Île-de-France se télécharge à la demande,
# l'app doit s'ouvrir juste après, puis sans réseau montrer Paris, Épernon et Creil et suivre un trajet.
# essayer-carte.sh <apk x86_64> <dossier de sortie>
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
# L'émulateur est en anglais, l'essai cherche les textes français.
"$adb" shell cmd locale set-app-locales "$pkg" --locales fr-FR
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do
  "$adb" shell pm grant "$pkg" "android.permission.$p" || true
done
# Sans cela, « Y aller » ouvre d'abord la demande d'Android sur la batterie.
"$adb" shell dumpsys deviceidle whitelist "+$pkg" > /dev/null

rate=0 n=0
ecran() { "$adb" shell uiautomator dump /sdcard/ecran.xml > /dev/null 2>&1 || true; "$adb" shell cat /sdcard/ecran.xml 2> /dev/null || true; }
ici() { "$adb" emu geo fix "$1" "$2" > /dev/null; }
photo() {
  n=$((n + 1))
  local f; f="$out/$(printf %02d "$n")-$1"
  "$adb" exec-out screencap -p > "$f.png"
  convert "$f.png" -crop +0+130 +repage "$f-c.png"
}
ouvrir() { # nom lon lat : l'accueil doit apparaître en moins d'une minute, puis la carte
  "$adb" shell am force-stop "$pkg"
  "$adb" logcat -c
  ici "$2" "$3"
  local debut pret=; debut=$(date +%s)
  "$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
  while [ $(($(date +%s) - debut)) -lt 60 ]; do
    ici "$2" "$3"
    if grep -q 'Où allez-vous' <<< "$(ecran)"; then pret=$(($(date +%s) - debut)); break; fi
    sleep 1
  done
  for _ in 1 2 3 4; do ici "$2" "$3"; sleep 3; done
  photo "$1"
  local couleurs; couleurs=$(identify -format %k "$(printf '%s/%02d-%s-c.png' "$out" "$n" "$1")")
  if [ -z "$pret" ]; then
    echo "::error title=$1::l'app reste sur l'écran de préparation"; rate=1
  elif [ "$couleurs" -lt 8000 ]; then
    echo "::error title=$1::carte vide ($couleurs couleurs)"; rate=1
  else
    echo "::notice title=$1::ouverte en $pret s, $couleurs couleurs"
  fi
  journal "$1"
}
journal() {
  "$adb" logcat -d > "$out/$1.txt"
  # Seulement les plantages de l'app : uiautomator, qui lit l'écran, plante parfois quand il change.
  if grep -qE "parse failed|AndroidRuntime: Process: $pkg," "$out/$1.txt"; then echo "::error title=$1::carte illisible ou plantage"; rate=1; fi
  grep -E 'Mbgl|MapLibre|FATAL EXCEPTION|AndroidRuntime' "$out/$1.txt" | grep -E ' [EW] ' | cut -c1-300 | sort | uniq -c | sort -rn | head -8 || true
}
toucher() { # texte à l'écran, attendu 15 s
  local zone=
  for _ in $(seq 6); do
    zone=$(ecran | grep -oE "text=\"?[^\"]*$1[^>]*bounds=\"[^\"]*\"" | head -1 | sed 's/.*bounds="//; s/[^0-9]\+/ /g' || true)
    [ -n "$zone" ] && break
    sleep 2
  done
  [ -n "$zone" ] || return 1
  local x1 y1 x2 y2; read -r x1 y1 x2 y2 <<< "$zone"
  "$adb" shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
  sleep 2
}
suivre() { # trajet à pied puis en métro ; la nuit, il peut ne pas y en avoir
  toucher 'Où allez-vous' && toucher 'Arrivée' || return 1
  "$adb" shell input text Nation
  sleep 4
  "$adb" shell input keyevent KEYCODE_BACK
  toucher 'Paris · Nation' && toucher 'Voir les itin' && sleep 8 && toucher '[0-9]+ min"' && sleep 6 || return 1
  photo trajet
  toucher 'Y aller' || return 1
  for d in 0 0.0001 0.0002; do ici "$(echo "2.3535 + $d" | bc)" 48.8590; sleep 5; done
  photo suivi
}

etat() { "$adb" shell "run-as $pkg cat files/carte-auto/etat.json" 2> /dev/null || true; }
telecharger() { # option activée comme dans les réglages (fichier de préférences de l'app de test)
  "$adb" shell am force-stop "$pkg"
  local prefs debut; prefs=$("$adb" shell "run-as $pkg cat shared_prefs/carbogo.xml" 2> /dev/null | sed 's#</map>##; s#<map />#<map>#' || true)
  printf '%s\n<boolean name="offline_map" value="true" />\n</map>\n' "${prefs:-<map>}" | "$adb" shell "run-as $pkg sh -c 'mkdir -p shared_prefs && cat > shared_prefs/carbogo.xml'"
  "$adb" logcat -c
  "$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
  debut=$(date +%s)
  for _ in $(seq 200); do grep -q '"cells"' <<< "$(etat)" && break; sleep 3; done
  grep -q '"cells"' <<< "$(etat)" || { echo "::error title=Carte absente::rien n'a été installé en 10 minutes"; exit 1; }
  etat | jq -r --arg t "$(($(date +%s) - debut))" '"::notice title=Carte installée::\(.cells | length) morceaux en \($t) s, \([.cells[][4]] | add / 1000000 | floor) Mo de tuiles, version \(.version)"'
  "$adb" shell "run-as $pkg du -sk files/carte-auto" || true
  # La carte remplace celle en ligne sans quitter l'app.
  sleep 10
  photo telechargee
  journal telechargee
}

sleep 20 # le temps que le Wi-Fi de l'émulateur réponde
ouvrir en-ligne 2.3522 48.8566
[ -z "$(etat)" ] || { echo "::error title=Option ignorée::carte téléchargée sans être demandée"; exit 1; }
telecharger
ouvrir juste-apres 2.3522 48.8566
"$adb" shell cmd connectivity airplane-mode enable
ouvrir paris 2.3522 48.8566
ouvrir epernon 1.6760 48.6100
ouvrir creil 2.4690 49.2640
ouvrir paris-trajet 2.3535 48.8590
suivre || echo "::warning title=Suivi::pas de trajet à cette heure, « Y aller » n'est pas essayé"
photo fin
journal suivi
# Planche lisible dans le journal du job (les artefacts demandent un compte GitHub).
montage "$out"/*-c.png -tile 7x -geometry 300x+4+0 -quality 55 "$out/planche.jpg"
base64 -w 3000 "$out/planche.jpg" | sed 's/^/PLANCHE /'
exit "$rate"
