#!/usr/bin/env bash
# Publie la carte hors ligne ($1/carte-idf.<version>.zip et $1/carte.json) sur la
# release « carte-v<format> ». carte.json est envoyé en dernier ; on garde la
# version précédente pour les téléphones en cours de téléchargement.
set -euo pipefail
out=${1:-carte}
fmt=$(jq -r .format "$out/carte.json")
name=$(jq -r .name "$out/carte.json")
tag="carte-v$fmt"
if ! gh release view "$tag" > /dev/null 2>&1; then
  gh release create "$tag" --prerelease --latest=false \
    --title "Carte hors ligne CarboGO (format $fmt)" \
    --notes "Carte de l'Île-de-France pour l'option « Carte hors ligne » de l'app CarboGO, reconstruite chaque mois.

Données : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles, style Liberty d'OpenFreeMap."
fi
old=$(mktemp)
gh release download "$tag" -p carte.json -O "$old" 2> /dev/null || echo '{}' > "$old"
prev=$(jq -r '.name // empty' "$old")
before=$(jq -r '.size // 0' "$old")
now=$(jq -r .size "$out/carte.json")
if [ "$now" -lt $((before / 2)) ]; then
  echo "::error title=Carte suspecte::$now octets contre $before ; rien n'est publié."
  exit 1
fi
gh release upload "$tag" "$out/$name" --clobber
gh release upload "$tag" "$out/carte.json" --clobber
gh release view "$tag" --json assets -q '.assets[].name' | while read -r a; do
  case "$a" in carte.json|"$name"|"$prev") ;; *) gh release delete-asset "$tag" "$a" -y ;; esac
done
