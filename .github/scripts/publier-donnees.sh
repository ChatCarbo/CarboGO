#!/usr/bin/env bash
# Publie out/*.zst et out/manifest.json sur la GitHub Release « donnees-v<format> ».
#
# - Les fichiers portent le numéro de version (timetable.bin.20261215-14.zst) : un
#   téléphone qui a lu le manifeste précédent trouve encore ses fichiers.
# - Le manifeste est envoyé en dernier : il ne désigne que des fichiers déjà en ligne.
# - Garde-fou : on refuse un paquet deux fois plus petit que le précédent
#   (GTFS tronqué), et on ne garde que la version publiée et la précédente.
#
#   publier-donnees.sh a-jour   réussit si les horaires en ligne datent de cette semaine
set -euo pipefail

if [ "${1:-}" = a-jour ]; then
  fmt=$(sed -n 's/^pub const DATA_FORMAT: u32 = \([0-9]*\);.*/\1/p' "$(dirname "$0")/../../crates/carbogo-builder/src/lib.rs")
  lundi=$(date -d "-$(($(date +%u) - 1)) days" +%F)
  tmp=$(mktemp -d)
  # Au moindre doute, on republie.
  gh release download "donnees-v$fmt" -p manifest.json -O "$tmp/m.json" || exit 1
  debut=$(jq -r '.service_start // ""' "$tmp/m.json")
  echo "Horaires en ligne à partir du ${debut:-?}, semaine du $lundi." | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
  [[ "$debut" > "$lundi" || "$debut" = "$lundi" ]]
  exit
fi

out=${1:-out}
fmt=$(jq -r .format "$out/manifest.json")
version=$(jq -r .version "$out/manifest.json")
tag="donnees-v$fmt"
pub=$(mktemp -d)

jq --arg v "$version" '.files |= map(.compressed_name = (.name + "." + $v + ".zst"))' \
  "$out/manifest.json" > "$pub/manifest.json"
for n in $(jq -r '.files[].name' "$pub/manifest.json"); do
  cp "$out/$n.zst" "$pub/$n.$version.zst"
done

notes="Paquet horaires de l'app CarboGO, mis à jour chaque lundi par une routine automatique (14 jours de service). L'app le télécharge toute seule : rien à installer à la main.

Contient des informations du [GTFS d'Île-de-France Mobilités](https://transport.data.gouv.fr/datasets/reseau-urbain-et-interurbain-dile-de-france-mobilites), mises à disposition aux conditions de la [Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf). Le paquet est diffusé sous la même licence, sauf l'affluence (table \`crowd\`), sous ODbL. Méthode de transformation : [carbogo-builder](https://github.com/ChatCarbo/CarboGO/tree/main/crates/carbogo-builder)."

if gh release view "$tag" > /dev/null 2>&1; then
  gh release edit "$tag" --notes "$notes"
else
  gh release create "$tag" --prerelease --latest=false \
    --title "Horaires CarboGO (format $fmt)" \
    --notes "$notes"
fi

old="$pub/ancien.json"
if gh release download "$tag" -p manifest.json -O "$old" 2> /dev/null; then
  before=$(jq '[.files[].compressed_size] | add' "$old")
  now=$(jq '[.files[].compressed_size] | add' "$pub/manifest.json")
  if [ "$now" -lt $((before / 2)) ]; then
    echo "::error title=Paquet suspect::$now octets contre $before pour la version publiée ; rien n'est publié."
    exit 1
  fi
else
  echo '{"files":[]}' > "$old"
fi

gh release upload "$tag" "$pub"/*.zst --clobber
gh release upload "$tag" "$pub/manifest.json" --clobber

keep=$( (jq -r '.files[].compressed_name' "$pub/manifest.json" "$old"; echo manifest.json) | sort -u)
gh release view "$tag" --json assets -q '.assets[].name' | while read -r name; do
  if ! grep -qxF "$name" <<< "$keep"; then
    gh release delete-asset "$tag" "$name" -y
  fi
done
{
  echo
  echo "Publié : version $version sur la release $tag."
} >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
