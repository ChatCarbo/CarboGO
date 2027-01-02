#!/usr/bin/env bash
# Paquets régionaux de la V2, sur la release « donnees-v<format> » (paquets.yml).
#
#   publier-paquets.sh precedent <fichier>  écrit le manifeste déjà publié, s'il y en a un
#   publier-paquets.sh manquants <fichier>  écrit les paquets que ce manifeste n'a pas renouvelés cette semaine,
#                                           ou dont un réseau n'a plus d'horaires (champ « ended »)
#   publier-paquets.sh trier <out> <fichier>  reprend de ce manifeste les paquets de la semaine où aucun réseau
#                                           arrêté n'est revenu ; écrit « oui » s'il reste quelque chose à publier
#   publier-paquets.sh notes <out>          écrit le texte de la release sur la sortie standard
#   publier-paquets.sh publier <out>        publie out/*.zst puis out/manifest.json
#
# - Un paquet repris de la semaine d'avant n'est pas dans <out> : ses fichiers doivent déjà
#   être en ligne, sinon rien n'est publié.
# - Le manifeste est envoyé en dernier : il ne désigne que des fichiers déjà en ligne.
# - Les fichiers du manifeste précédent restent, pour les téléphones qui viennent de le lire.
# - Le garde-fou sur la taille est dans carbogo-builder, paquet par paquet (min_size_ratio).
set -euo pipefail
cmd=${1:?precedent, manquants, trier, notes ou publier}
arg=${2:?fichier ou dossier}
repo=${GITHUB_REPOSITORY:-ChatCarbo/CarboGO}
here=$(cd "$(dirname "$0")/../.." && pwd)
# Le programme qui construit ces paquets, dans le dépôt.
builder=horaires-v2/crates/carbogo-builder

# Assets en ligne, un nom par ligne ; vide si la release n'existe pas encore.
assets() { gh release view "$1" --json assets -q '.assets[].name'; }

# Horaires de chaque paquet, et listes d'arrêts (celle de l'Île-de-France est à part).
files() { jq -r '.packs[] | (.files[], .stops // empty) | .compressed_name' "$@"; }

precedent() {
  local fmt tag list
  fmt=$(sed -n 's/^pub const PACK_FORMAT: u32 = \([0-9]*\);.*/\1/p' "$here/$builder/src/packs.rs")
  [ -n "$fmt" ] || { echo "::error::PACK_FORMAT introuvable"; exit 1; }
  tag="donnees-v$fmt"
  # Une panne de l'API ne doit pas passer pour une première publication.
  if ! list=$(assets "$tag" 2>&1); then
    if grep -qi "release not found" <<< "$list"; then
      echo "Pas encore de release $tag."
      return
    fi
    echo "::error title=Manifeste précédent::$list"
    exit 1
  fi
  if grep -qxF manifest.json <<< "$list"; then
    gh release download "$tag" -p manifest.json -O "$arg" --clobber
  fi
}

lundi=$(date -d "-$(($(date +%u) - 1)) days" +%F)

# Identifiants séparés par des virgules ; rien si tout date de ce lundi ou d'après et qu'aucun
# réseau ne s'arrête d'ici trois jours. Sans manifeste publié, tous les paquets.
manquants() {
  local bientot
  bientot=$(date -d "+3 days" +%F)
  [ -f "$arg" ] || echo '{"packs":[]}' > "$arg"
  sed -n 's/^id = "\(fr-[a-z]*\)"$/\1/p' "$here/$builder/regions.toml" |
    jq -rRn --arg lundi "$lundi" --arg bientot "$bientot" --slurpfile m "$arg" '
      [$m[0].packs[] | select(.valid_from >= $lundi and all(.ended // {} | .[]; . >= $bientot)) | .id] as $faits
      | [inputs | select(IN($faits[]) | not)] | join(",")'
}

# Un paquet déjà renouvelé cette semaine n'est refait que pour ses réseaux arrêtés. Si aucun n'a
# publié la suite, on garde celui en ligne : les téléphones n'ont rien à télécharger de nouveau.
trier() {
  local old=${1:?manifeste déjà publié} m="$arg/manifest.json" tmp n
  [ -f "$old" ] || { echo oui; return; }
  tmp=$(mktemp)
  jq --arg lundi "$lundi" --slurpfile old "$old" '
    ($old[0].packs | map({key: .id, value: .}) | from_entries) as $avant
    | .packs |= map(
        $avant[.id] as $o | (.ended // {}) as $e
        | if $o != null and $o.format == .format and $o.valid_from >= $lundi
            and all($o.ended // {} | to_entries[]; $e[.key] != null and $e[.key] <= .value)
          then $o else . end)' "$m" > "$tmp"
  mv "$tmp" "$m"
  for n in $(comm -13 <(files "$m" | sort -u) <(cd "$arg" && find . -name '*.zst' -printf '%f\n' | sort)); do
    rm "$arg/$n"
  done
  if [ "$(jq -S .packs "$m")" = "$(jq -S .packs "$old")" ]; then echo non; else echo oui; fi
}

# Les sources viennent du manifeste : elles suivent regions.toml sans rien recopier ici.
notes() {
  jq -r --arg repo "$repo" --arg builder "$builder" '
    def lien:
      gsub("Licence Mobilités"; "[Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)")
      | gsub("ODbL"; "[ODbL](https://opendatacommons.org/licenses/odbl/1-0/)")
      | gsub("Licence Ouverte 2.0"; "[Licence Ouverte 2.0](https://www.etalab.gouv.fr/wp-content/uploads/2017/04/ETALAB-Licence-Ouverte-v2.0.pdf)");
    def licence:
      if any(.attribution[]; test("Licence Mobilités")) then "Licence Mobilités (affluence, table `crowd` : ODbL)"
      elif any(.attribution[]; test("ODbL")) then "ODbL"
      elif all(.attribution[]; test("Licence Ouverte")) then "Licence Ouverte 2.0"
      else "licence à préciser" end;
    "Horaires de l’app CarboGO pour toute la France, mis à jour chaque lundi par une routine automatique. L’app télécharge toute seule les régions utiles à vos trajets : rien à installer à la main.",
    "",
    "Horaires d’origine : jeux de données de [transport.data.gouv.fr](https://transport.data.gouv.fr), transformés et regroupés par [carbogo-builder](https://github.com/\($repo)/tree/main/\($builder)). L’identifiant de chaque jeu est dans [regions.toml](https://github.com/\($repo)/blob/main/\($builder)/regions.toml). Chaque paquet est diffusé sous la licence indiquée.",
    (.packs[] | "",
      "### \(.name)",
      "",
      "`\(.id)`, du \(.valid_from) au \(.valid_until). Paquet diffusé sous \(licence | lien).",
      "",
      (.attribution[] | "- \(lien)"))
  ' "$arg/manifest.json"
}

publier() {
  local m="$arg/manifest.json" fmt tag tmp online n name
  [ "$(jq -r '[.packs[].format] | unique | length' "$m")" = 1 ] || { echo "::error::Plusieurs formats dans $m"; exit 1; }
  # Une source sans licence connue ne se republie pas.
  local sans
  sans=$(jq -r '[.packs[] | .id as $p | .attribution[] | select(test("Licence Mobilités|ODbL|Licence Ouverte") | not) | "\($p) : \(.)"] | join(" ; ")' "$m")
  [ -z "$sans" ] || { echo "::error title=Licence manquante::$sans"; exit 1; }
  fmt=$(jq -r '.packs[0].format' "$m")
  tag="donnees-v$fmt"
  tmp=$(mktemp -d)
  notes > "$tmp/notes.md"

  if online=$(assets "$tag" 2>&1); then
    :
  elif grep -qi "release not found" <<< "$online"; then
    online=
  else
    echo "::error title=Release $tag::$online"
    exit 1
  fi
  # Tout est vérifié avant le premier envoi.
  local new=()
  for n in $(files "$m"); do
    if [ -f "$arg/$n" ]; then
      new+=("$arg/$n")
    elif ! grep -qxF "$n" <<< "$online"; then
      echo "::error title=Paquet incomplet::$n n'est ni construit ni en ligne ; rien n'est publié."
      exit 1
    fi
  done

  if gh release view "$tag" > /dev/null 2>&1; then
    gh release edit "$tag" --notes-file "$tmp/notes.md"
  else
    gh release create "$tag" --prerelease --latest=false \
      --title "Horaires CarboGO des régions (format $fmt)" --notes-file "$tmp/notes.md"
  fi
  echo '{"packs":[]}' > "$tmp/ancien.json"
  if grep -qxF manifest.json <<< "$online"; then
    gh release download "$tag" -p manifest.json -O "$tmp/ancien.json" --clobber
  fi
  [ ${#new[@]} -eq 0 ] || gh release upload "$tag" "${new[@]}" --clobber
  gh release upload "$tag" "$m" --clobber

  { files "$m" "$tmp/ancien.json"; echo manifest.json; } | sort -u > "$tmp/garder"
  assets "$tag" | while read -r name; do
    grep -qxF "$name" "$tmp/garder" || gh release delete-asset "$tag" "$name" -y
  done
  echo "Publié : $(jq -r '.packs | length' "$m") paquets, version $(jq -r .version "$m"), sur la release $tag." \
    | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
}

case "$cmd" in
  precedent | manquants | notes | publier) "$cmd" ;;
  trier) trier "${3:-}" ;;
  *) echo "commande inconnue : $cmd" >&2; exit 2 ;;
esac
