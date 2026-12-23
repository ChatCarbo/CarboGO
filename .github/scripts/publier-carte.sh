#!/usr/bin/env bash
# Publie une carte hors ligne construite par construire-carte.sh dans $1 ; $2 = la
# carte (« idf » par défaut, ou une région voisine). L'Île-de-France va sur la
# release « carte-v<format> », les régions sur « cartes-regions-v<format> ». Le
# manifeste est envoyé en dernier ; on garde la version précédente pour les
# téléphones en cours de téléchargement.
set -euo pipefail
out=${1:-carte}
id=${2:-idf}
if [ "$id" = idf ]; then
  manifest=carte.json
  release=carte-v
  title="Carte hors ligne CarboGO"
  what="Carte de l'Île-de-France"
else
  manifest="carte-$id.json"
  release=cartes-regions-v
  title="Cartes hors ligne des régions, CarboGO"
  what="Cartes des régions autour de l'Île-de-France"
fi
fmt=$(jq -r .format "$out/$manifest")
name=$(jq -r .name "$out/$manifest")
tag="$release$fmt"
if ! gh release view "$tag" > /dev/null 2>&1; then
  # Les régions sont publiées en parallèle : une autre a pu créer la release entre-temps.
  gh release create "$tag" --prerelease --latest=false \
    --title "$title (format $fmt)" \
    --notes "$what pour l'option « Cartes hors ligne » de l'app CarboGO, mise à jour chaque mois.

Données : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles, style Liberty d'OpenFreeMap." \
    || gh release view "$tag" > /dev/null
fi
old=$(mktemp)
gh release download "$tag" -p "$manifest" -O "$old" 2> /dev/null || echo '{}' > "$old"
prev=$(jq -r '.name // empty' "$old")
before=$(jq -r '.size // 0' "$old")
now=$(jq -r .size "$out/$manifest")
if [ "$now" -lt $((before / 2)) ]; then
  echo "::error title=Carte suspecte::$now octets contre $before ; rien n'est publié."
  exit 1
fi
gh release upload "$tag" "$out/$name" --clobber
gh release upload "$tag" "$out/$manifest" --clobber
gh release view "$tag" --json assets -q '.assets[].name' | while read -r a; do
  case "$a" in
    "$manifest"|"$name"|"$prev") ;;
    "carte-$id."*) gh release delete-asset "$tag" "$a" -y ;;
  esac
done
