#!/usr/bin/env bash
# Construit la carte hors ligne de l'Île-de-France dans le dossier $1 :
# - tuiles vectorielles au schéma OpenMapTiles (Planetiler, extrait OpenStreetMap
#   Geofabrik), en un seul fichier PMTiles ;
# - style « Liberty » d'OpenFreeMap (celui de la carte en ligne), sources, polices
#   et pictogrammes remplacés par des fichiers locaux ({CARTE} = dossier sur le téléphone) ;
# - le tout dans carte-idf.zip, décrit par carte.json (taille, empreinte SHA-256).
set -euo pipefail
out=${1:-carte}
work=$(mktemp -d)
mkdir -p "$out" "$work/pack/fonts" "$work/pack/sprites"

curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/planetiler.jar" \
  https://github.com/onthegomap/planetiler/releases/latest/download/planetiler.jar
# Geofabrik refuse parfois les runners GitHub : miroir d'OpenStreetMap France en secours.
curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/idf.osm.pbf" \
  https://download.geofabrik.de/europe/france/ile-de-france-latest.osm.pbf \
  || curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors -o "$work/idf.osm.pbf" \
    https://download.openstreetmap.fr/extracts/europe/france/ile_de_france-latest.osm.pbf

(cd "$work" && java -Xmx6g -jar planetiler.jar --osm-path=idf.osm.pbf --download \
  --output=pack/idf.pmtiles --maxzoom=14 --force --nodemap-type=sparsearray --nodemap-storage=ram 2>&1 | tail -20)

# Style : la source vectorielle pointe vers le fichier local ; les autres sources
# (relief en raster) et leurs couches sont retirées.
curl -fsSL --retry 5 --retry-delay 10 --retry-all-errors https://tiles.openfreemap.org/styles/liberty -o "$work/liberty.json"
vec=$(jq -r '.sources | to_entries[] | select(.value.type=="vector") | .key' "$work/liberty.json" | head -1)
jq --arg vec "$vec" '
  .sources |= with_entries(select(.key == $vec))
  | .sources[$vec] = {type: "vector", url: "pmtiles://{CARTE}/idf.pmtiles",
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
# (plages 0 à 12 287) suffisent aux noms de lieux d'Île-de-France.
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

version=$(date -u +%Y%m%d)
name="carte-idf.$version.zip"
(cd "$work/pack" && zip -q -r -0 "$OLDPWD/$out/$name" .)
size=$(stat -c %s "$out/$name")
sum=$(sha256sum "$out/$name" | cut -d' ' -f1)
tiles=$(stat -c %s "$work/pack/idf.pmtiles")
jq -n --arg v "$version" --arg n "$name" --argjson s "$size" --arg h "$sum" --argjson t "$tiles" \
  --arg g "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  '{format: 1, version: $v, generated_at: $g, name: $n, size: $s, sha256: $h, tiles_size: $t,
    attribution: "© OpenMapTiles © contributeurs OpenStreetMap (ODbL) ; style Liberty (OpenFreeMap)"}' \
  > "$out/carte.json"
cat "$out/carte.json"
echo "::notice title=Carte hors ligne::archive $((size / 1048576)) Mo, tuiles $((tiles / 1048576)) Mo, version $version"
