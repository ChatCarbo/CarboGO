#!/usr/bin/env bash
# Publie une carte hors ligne construite par construire-carte.sh dans $1. $2 = la carte :
# « idf » (par défaut, release « carte-v<format> », versions 1.0.0 à 1.0.2) ou « auto » (« carte-auto-v<format> »).
# Le manifeste est envoyé en dernier ; on garde la version précédente pour les téléphones
# en cours de téléchargement.
set -euo pipefail
out=${1:-carte}
id=${2:-idf}
if [ "$id" = idf ]; then
  manifest=carte.json
  release=carte-v
  title="Carte hors ligne CarboGO"
  what="Carte de l'Île-de-France"
else
  manifest=carte-auto.json
  release=carte-auto-v
  title="Carte automatique CarboGO"
  what="Carte de la France métropolitaine, en morceaux que l'app prend autour de vous et de vos trajets,"
fi
fmt=$(jq -r .format "$out/$manifest")
name=$(jq -r .name "$out/$manifest")
# Carte automatique : l'index et l'habillage (style, polices) accompagnent les tuiles.
mapfile -t extra < <(jq -r '.index.name // empty, .assets.name // empty, (.suite[]? | .name, .index.name)' "$out/$manifest")
tag="$release$fmt"
if ! gh release view "$tag" > /dev/null 2>&1; then
  gh release create "$tag" --prerelease --latest=false \
    --title "$title (format $fmt)" \
    --notes "$what pour l'option « Cartes hors ligne » de l'app CarboGO, mise à jour chaque mois.

Données : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles, style Liberty d'OpenFreeMap."
fi
old=$(mktemp)
gh release download "$tag" -p "$manifest" -O "$old" --clobber 2> /dev/null || echo '{}' > "$old"
prev=$(jq -r '(.name, .index.name, .assets.name, (.suite[]? | .name, .index.name)) | strings' "$old")
before=$(jq -r '.size // 0' "$old")
now=$(jq -r .size "$out/$manifest")
if [ "$now" -lt $((before / 2)) ]; then
  echo "::error title=Carte suspecte::$now octets contre $before ; rien n'est publié."
  exit 1
fi
for f in "$name" "${extra[@]}"; do gh release upload "$tag" "$out/$f" --clobber; done
gh release upload "$tag" "$out/$manifest" --clobber
keep=$(printf '%s\n' "$manifest" "$name" "${extra[@]}" "$prev")
gh release view "$tag" --json assets -q '.assets[].name' | while read -r a; do
  grep -qxF -- "$a" <<< "$keep" || gh release delete-asset "$tag" "$a" -y
done
