#!/usr/bin/env bash
# Construit une carte hors ligne dans le dossier $1. $2 = la carte : « idf » (par
# défaut : l'Île-de-France et les gares desservies au-delà) ou une région voisine
# (cvl, hdf, nor, bfc, ges). Chaque carte contient :
# - tuiles vectorielles au schéma OpenMapTiles (Planetiler, extrait OpenStreetMap
#   Geofabrik), en un seul fichier PMTiles ;
# - style « Liberty » d'OpenFreeMap (celui de la carte en ligne), sources, polices
#   et pictogrammes remplacés par des fichiers locaux ({CARTE} = dossier sur le téléphone) ;
# - le tout dans carte-<id>.zip, décrit par carte.json (carte-<id>.json pour une
#   région) : taille, empreinte SHA-256.
# L'app réunit elle-même les cartes installées (OfflineMap.kt).
set -euo pipefail
out=${1:-carte}
id=${2:-idf}
# Extraits de Geofabrik (anciennes régions, plus petites). Les régions voisines sont
# prises entières ; l'Île-de-France est découpée à l'emprise des gares.
case "$id" in
  idf) regions="ile-de-france centre picardie haute-normandie champagne-ardenne bourgogne" ;;
  cvl) regions="centre" ;;
  hdf) regions="picardie" ;;
  nor) regions="haute-normandie basse-normandie" ;;
  bfc) regions="bourgogne" ;;
  ges) regions="champagne-ardenne" ;;
  # Essai de carte allégée : même territoire que « ges », en tuiles MLT.
  cha) regions="champagne-ardenne" ;;
  *) echo "::error::carte inconnue : $id"; exit 1 ;;
esac
work=$(mktemp -d)
mkdir -p "$out" "$work/pack/fonts" "$work/pack/sprites"

curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/planetiler.jar" \
  https://github.com/onthegomap/planetiler/releases/latest/download/planetiler.jar
# Geofabrik refuse parfois les runners GitHub : miroir d'OpenStreetMap France en
# secours, avec les mêmes noms à « _ » près.
files=()
for r in $regions; do
  curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/$r.osm.pbf" \
    "https://download.geofabrik.de/europe/france/$r-latest.osm.pbf" \
    || curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/$r.osm.pbf" \
      "https://download.openstreetmap.fr/extracts/europe/france/${r//-/_}-latest.osm.pbf"
  files+=("$work/$r.osm.pbf")
done
osmium merge --overwrite -o "$work/reunion.osm.pbf" "${files[@]}"
# Extraits de jours différents : un même point peut y être en deux versions, ce que
# Planetiler refuse. On garde la plus récente.
osmium time-filter --overwrite -o "$work/zone.osm.pbf" "$work/reunion.osm.pbf"
rm -f "${files[@]}" "$work/reunion.osm.pbf"

if [ "$id" = idf ]; then
  # Emprise : toutes les gares du paquet horaires publié (gares hors Île-de-France
  # comprises : Épernon, Creil, Château-Thierry…), plus une marge d'environ 5 km.
  gh release download donnees-v1 -p manifest.json -O "$work/donnees.json"
  net=$(jq -r '.files[] | select(.name == "network.sqlite") | .compressed_name // (.name + ".zst")' "$work/donnees.json")
  gh release download donnees-v1 -p "$net" -O "$work/network.sqlite.zst"
  zstd -q -d "$work/network.sqlite.zst" -o "$work/network.sqlite"
  bbox=$(sqlite3 -separator , "$work/network.sqlite" \
    "SELECT printf('%.4f', MIN(lon) - 0.07), printf('%.4f', MIN(lat) - 0.045), printf('%.4f', MAX(lon) + 0.07), printf('%.4f', MAX(lat) + 0.045) FROM stations")
  echo "Emprise de la carte (lon/lat min, lon/lat max) : $bbox"
  osmium extract --overwrite -b "$bbox" -s smart -o "$work/decoupe.osm.pbf" "$work/zone.osm.pbf"
  mv "$work/decoupe.osm.pbf" "$work/zone.osm.pbf"
fi

# Carte allégée : format MLT, sans les données que le style n'affiche jamais (identifiants,
# noms en d'autres langues, numéros de maison, sommets), polices compressées dans l'archive.
options=() niveau=-0
if [ "$id" = cha ]; then
  options=(--tile-format=mlt --exclude-ids --languages=en --exclude-layers=housenumber,mountain_peak)
  niveau=-9
fi
(cd "$work" && java -Xmx6g -jar planetiler.jar --osm-path=zone.osm.pbf --download \
  --output="pack/$id.pmtiles" --maxzoom=14 "${options[@]}" --force --nodemap-type=sparsearray --nodemap-storage=ram 2>&1 | tail -20)

# Style : la source vectorielle pointe vers le fichier local ; les autres sources
# (relief en raster) et leurs couches sont retirées.
curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors https://tiles.openfreemap.org/styles/liberty -o "$work/liberty.json"
vec=$(jq -r '.sources | to_entries[] | select(.value.type=="vector") | .key' "$work/liberty.json" | head -1)
jq --arg vec "$vec" --arg id "$id" '
  .sources |= with_entries(select(.key == $vec))
  | .sources[$vec] = {type: "vector", url: ("pmtiles://{CARTE}/" + $id + ".pmtiles"),
      attribution: "© OpenMapTiles © contributeurs OpenStreetMap"}
  | .layers |= map(select((.source // $vec) == $vec))
  | .glyphs = "{CARTE}/fonts/{fontstack}/{range}.pbf"
  | .sprite = "{CARTE}/sprites/ofm"
' "$work/liberty.json" > "$work/pack/style.json"

# Pictogrammes.
sprite=$(jq -r 'if (.sprite|type) == "array" then .sprite[0].url else .sprite end' "$work/liberty.json")
for s in "" "@2x"; do
  for e in json png; do
    curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/pack/sprites/ofm$s.$e" "$sprite$s.$e"
  done
done

# Polices : les jeux de caractères latins, grecs, cyrilliques et la ponctuation
# (plages 0 à 12 287) suffisent aux noms de lieux.
glyphs=$(jq -r .glyphs "$work/liberty.json")
jq -r '[.. | objects | ."text-font"? // empty | .. | strings | select(test("^[A-Z]"))] | unique | .[]' \
  "$work/pack/style.json" | while read -r font; do
  enc=$(jq -rn --arg f "$font" '$f|@uri')
  mkdir -p "$work/pack/fonts/$font"
  for start in $(seq 0 256 12032); do
    range="$start-$((start + 255))"
    url=${glyphs/\{fontstack\}/$enc}
    url=${url/\{range\}/$range}
    curl -fsS --retry 2 -o "$work/pack/fonts/$font/$range.pbf" "$url" 2> /dev/null \
      || rm -f "$work/pack/fonts/$font/$range.pbf"
  done
  echo "Police $font : $(ls "$work/pack/fonts/$font" | wc -l) plages"
done

manifest=carte.json
[ "$id" = idf ] || manifest="carte-$id.json"
version=$(date -u +%Y%m%d)
name="carte-$id.$version.zip"
(cd "$work/pack" && zip -q -r "$niveau" "$OLDPWD/$out/$name" .)
size=$(stat -c %s "$out/$name")
sum=$(sha256sum "$out/$name" | cut -d' ' -f1)
tiles=$(stat -c %s "$work/pack/$id.pmtiles")
jq -n --arg v "$version" --arg n "$name" --argjson s "$size" --arg h "$sum" --argjson t "$tiles" \
  --arg g "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  '{format: 1, version: $v, generated_at: $g, name: $n, size: $s, sha256: $h, tiles_size: $t,
    attribution: "© OpenMapTiles © contributeurs OpenStreetMap (ODbL) ; style Liberty (OpenFreeMap)"}' \
  > "$out/$manifest"
cat "$out/$manifest"
echo "::notice title=Carte $id::archive $((size / 1048576)) Mo, tuiles $((tiles / 1048576)) Mo, version $version"
