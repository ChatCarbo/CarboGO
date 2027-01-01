#!/usr/bin/env bash
# Installe un APK de release sur un émulateur, ouvre l'app et vérifie qu'elle ne plante pas
# (R8 peut retirer du code appelé par réflexion : JNA, UniFFI, MapLibre).
# essayer-apk.sh <apk x86_64> <dossier de sortie> [sans-horaires]
# « sans-horaires » : version F-Droid, on appuie d'abord sur « Télécharger les horaires ».
# L'émulateur est en anglais : cet essai-là garde l'app en anglais, l'autre la met en français.
# Puis la position passe d'une région à l'autre : chacune doit s'ajouter toute seule. La
# mémoire est relevée à chaque fois, sur un émulateur de 2 Go : un ordre de grandeur, qui ne
# remplace pas un vrai téléphone.
set -euo pipefail
apk=$1 out=$2 mode=${3:-}
bouton='Télécharger les horaires' suite='Continuer' accueil='Activer la localisation'
[ "$mode" != sans-horaires ] || { bouton='Download timetables'; suite='Continue'; accueil='Turn on location'; }
classe=io.github.chatcarbo.carbogo.MainActivity
pkg=${PAQUET:-io.github.chatcarbo.carbogo} # la préversion a le sien
image="system-images;android-34;default;x86_64"
bin="$ANDROID_HOME/cmdline-tools/latest/bin"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$out" "$ANDROID_AVD_HOME"
sudo chmod 666 /dev/kvm
"$bin/sdkmanager" emulator platform-tools "$image" < <(yes 2> /dev/null) > /dev/null
echo no | "$bin/avdmanager" create avd -n essai -k "$image" -d pixel_6 --force > /dev/null
"$ANDROID_HOME/emulator/emulator" -avd essai -no-window -no-audio -no-boot-anim -no-snapshot -memory 2048 \
  -gpu swiftshader_indirect > "$out/emulateur.txt" 2>&1 &
emu=$!
adb="$ANDROID_HOME/platform-tools/adb"
trap '"$adb" emu kill > /dev/null 2>&1 || kill "$emu" 2> /dev/null || true' EXIT
timeout 300 "$adb" wait-for-device
timeout 300 "$adb" shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
"$adb" install "$apk"
[ "$mode" = sans-horaires ] || "$adb" shell cmd locale set-app-locales "$pkg" --locales fr-FR
"$adb" logcat -c
"$adb" shell am start -n "$pkg/$classe"
# Pendant que les horaires se préparent, l'app doit répondre : une touche sans effet, et Android
# signale une app bloquée au bout de 5 s.
for _ in $(seq 10); do sleep 1; "$adb" shell input keyevent KEYCODE_SHIFT_LEFT; done
sleep 30
"$adb" logcat -d > "$out/demarrage.txt"
echo "::notice title=Première image::$(grep -o "Displayed $pkg.*" "$out/demarrage.txt" | head -1)"
if grep -q "ANR in $pkg" "$out/demarrage.txt"; then
  echo "::error title=App bloquée au démarrage::$(grep -A4 "ANR in $pkg" "$out/demarrage.txt" | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')"
  exit 1
fi
# Appuie sur un bouton, trouvé par son texte ; échoue s'il n'est pas à l'écran.
appuyer() {
  local zone x1 y1 x2 y2
  "$adb" shell uiautomator dump /sdcard/avant.xml > /dev/null
  "$adb" pull /sdcard/avant.xml "$out/avant.xml" > /dev/null
  zone=$(grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" "$out/avant.xml" | head -1 | sed 's/.*bounds="//; s/[^0-9]\+/ /g' || true)
  [ -n "$zone" ] || return 1
  read -r x1 y1 x2 y2 <<< "$zone"
  "$adb" shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
}
if [ "$mode" = sans-horaires ]; then
  appuyer "$bouton" || { echo "::error title=Premier lancement::Le bouton « $bouton » manque."; exit 1; }
  sleep 60
fi
# La carte hors ligne se présente au premier lancement, par-dessus l'accueil.
appuyer "$suite" || { echo "::error title=Premier lancement::La carte hors ligne ne s'est pas présentée."; exit 1; }
sleep 5
"$adb" logcat -d > "$out/journal.txt"
"$adb" exec-out screencap -p > "$out/ecran.png"
"$adb" shell uiautomator dump /sdcard/ecran.xml > /dev/null || true
"$adb" pull /sdcard/ecran.xml "$out/ecran.xml" > /dev/null || true
if ! "$adb" shell pidof "$pkg" > /dev/null || grep -q "FATAL EXCEPTION" "$out/journal.txt"; then
  msg=$(grep -A12 -E "FATAL EXCEPTION|Fatal signal" "$out/journal.txt" | head -25 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
  echo "::error title=L'app de release plante au démarrage::$msg"
  exit 1
fi
# L'accueil n'apparaît qu'une fois le cœur Rust chargé et les horaires embarqués ouverts.
textes=$(grep -o 'text="[^"]\+"' "$out/ecran.xml" | cut -d'"' -f2 | paste -sd'|' | sed 's/%/%25/g')
echo "::notice title=Textes à l'écran::$textes"
grep -E "UnsatisfiedLink|ClassNotFound|NoSuchMethod|NoSuchField| E (AndroidRuntime|Mbgl)" "$out/journal.txt" | cut -c1-200 | head -20 || true
if ! grep -q "$accueil" "$out/ecran.xml"; then
  echo "::error title=Accueil absent::L'app est ouverte mais l'écran d'accueil attendu ne s'affiche pas."
  exit 1
fi

[ "$mode" = sans-horaires ] || exit 0

# ---- Régions ajoutées par la position ----
"$adb" root > /dev/null
sleep 3
timeout 60 "$adb" wait-for-device
# Paquets présents dans le réseau installé, du manifeste que l'app écrit après chaque fusion.
paquets() { "$adb" shell cat "/data/data/$pkg/files/data/manifest.json" 2> /dev/null | jq -r '.packs[].id' 2> /dev/null | paste -sd' ' || true; }
releve() {
  local pid pss pic
  pid=$("$adb" shell pidof "$pkg")
  pss=$("$adb" shell dumpsys meminfo "$pkg" | sed -n 's/.*TOTAL PSS: *\([0-9]*\).*/\1/p' | head -1)
  pic=$("$adb" shell cat "/proc/$pid/status" | sed -n 's/^VmHWM:[^0-9]*\([0-9]*\).*/\1/p')
  echo "$1 : $((pss / 1000)) Mo maintenant, $((pic / 1000)) Mo au plus haut" | tee -a "$out/memoire.txt"
}
noter() { echo "::notice title=Mémoire sur émulateur de 2 Go (ordre de grandeur)::$(paste -sd'|' "$out/memoire.txt" | sed 's/|/%0A/g')"; }
ouvrir() { "$adb" shell am force-stop "$pkg"; "$adb" shell am start -W -n "$pkg/$classe" > /dev/null; sleep 20; }
[ "$(paquets)" = "fr-trains" ] || { echo "::error title=Premier lancement::Paquets installés : $(paquets)"; exit 1; }
ouvrir
releve "Trains seuls"
"$adb" shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION
"$adb" shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION
# Descripteur 3 : adb viderait l'entrée standard.
while read -r id lat lon <&3; do
  "$adb" shell am force-stop "$pkg"
  # Android rend telle quelle une position de moins de 30 s : sans attendre, l'app se croirait
  # encore dans la région d'avant.
  sleep 35
  "$adb" shell am start -W -n "$pkg/$classe" > /dev/null
  for _ in $(seq 30); do
    # L'émulateur ne donne sa position qu'au moment où on la fixe.
    "$adb" emu geo fix "$lon" "$lat" > /dev/null
    sleep 3
    case " $(paquets) " in *" $id "*) break ;; esac
  done
  "$adb" exec-out screencap -p > "$out/region-$id.png"
  case " $(paquets) " in
    *" $id "*) sleep 5; releve "+ $id" ;;
    *)
      "$adb" logcat -d > "$out/journal-regions.txt"
      noter
      "$adb" shell dumpsys location | grep -i "last location" | head -5 || true
      echo "::error title=Région absente::$id ne s'est pas ajouté à la position $lat, $lon ; installés : $(paquets)"
      exit 1
      ;;
  esac
done 3<<'FIN'
fr-idfm 48.8443 2.3737
fr-cvl 48.4477 1.4811
fr-nor 49.4431 1.0993
fr-hdf 50.6366 3.0635
fr-bfc 47.3220 5.0415
fr-ges 48.5734 7.7521
FIN
ouvrir
releve "Toutes les régions, app relancée"
if "$adb" logcat -d | grep -q "FATAL EXCEPTION"; then
  "$adb" logcat -d > "$out/journal-regions.txt"
  echo "::error title=Plantage::L'app a planté pendant l'ajout des régions."
  exit 1
fi
noter
