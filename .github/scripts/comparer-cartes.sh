#!/usr/bin/env bash
# Essai de la carte allégée : ouvre l'app sans réseau avec la carte actuelle (ges) puis la
# carte allégée (cha), aux mêmes lieux, et compare les captures d'écran.
# comparer-cartes.sh <apk x86_64> <dossier de sortie>
set -euo pipefail
apk=$1 out=$2
pkg=io.github.chatcarbo.carbogo.v2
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

for id in ges cha; do
  "$adb" shell am force-stop "$pkg"
  "$adb" shell cmd connectivity airplane-mode disable
  # La carte allégée doit s'installer sans réseau : elle est dans l'APK.
  [ "$id" = ges ] && sleep 15 || "$adb" shell cmd connectivity airplane-mode enable
  echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><set name=\"offline_zones\"><string>$id</string></set></map>" \
    | "$adb" shell "run-as $pkg sh -c 'mkdir -p shared_prefs && cat > shared_prefs/carbogo.xml'"
  "$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
  for i in $(seq 60); do
    "$adb" shell "run-as $pkg ls files/cartes/$id/carte.json" > /dev/null 2>&1 && break
    sleep 5
  done
  taille=$("$adb" shell "run-as $pkg du -sk files/cartes/$id" | cut -f1)
  echo "::notice title=Carte $id installée::$((taille / 1000)) Mo sur le téléphone, après environ $((i * 5)) s"
  "$adb" shell cmd connectivity airplane-mode enable
  for lieu in reims:4.0335:49.2575 troyes:4.0745:48.2975 rethel:4.3670:49.5110; do
    IFS=: read -r nom lon lat <<< "$lieu"
    "$adb" shell am force-stop "$pkg"
    "$adb" logcat -c
    "$adb" emu geo fix "$lon" "$lat" > /dev/null
    "$adb" shell am start -W -n "$pkg/io.github.chatcarbo.carbogo.MainActivity" > /dev/null
    for _ in $(seq 12); do "$adb" emu geo fix "$lon" "$lat" > /dev/null; sleep 3; done
    "$adb" exec-out screencap -p > "$out/$id-$nom.png"
    "$adb" logcat -d > "$out/$id-$nom.txt"
    echo "::notice title=Journal $id $nom::$(grep -ciE 'MLT parse failed|Error decompressing|parse failed' "$out/$id-$nom.txt" || true) erreur(s) de lecture de tuile, $(grep -c 'FATAL EXCEPTION' "$out/$id-$nom.txt" || true) plantage(s)"
  done
done
for nom in reims troyes rethel; do
  # Sans la barre d'état (heure).
  for id in ges cha; do convert "$out/$id-$nom.png" -crop +0+130 +repage "$out/$id-$nom-c.png"; done
  n=$(compare -metric AE -fuzz 8% "$out/ges-$nom-c.png" "$out/cha-$nom-c.png" "$out/ecart-$nom.png" 2>&1 | cut -d' ' -f1 || true)
  total=$(identify -format '%[fx:w*h]' "$out/ges-$nom-c.png")
  couleurs=$(identify -format '%k' "$out/cha-$nom-c.png")
  echo "::notice title=Comparaison $nom::$n pixels différents sur $total, $couleurs couleurs sur la carte allégée"
  # Vignette lisible depuis les annotations (les artefacts demandent un compte GitHub).
  convert "$out/ges-$nom-c.png" "$out/cha-$nom-c.png" +append -resize 720x -quality 45 "$out/$nom.jpg"
  echo "::notice title=Vignette $nom::$(base64 -w0 "$out/$nom.jpg")"
done
