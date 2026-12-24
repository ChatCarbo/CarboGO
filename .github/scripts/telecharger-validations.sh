#!/usr/bin/env bash
# Télécharge les validations du réseau ferré publiées par Île-de-France Mobilités
# (nombre par jour et profils horaires, un jeu par trimestre) dans le dossier $1,
# pour l'affluence estimée (carbogo-builder --validations).
# Un jeu manquant n'arrête rien : l'affluence se calcule avec ceux qui restent.
#
# Le portail peut couper un export en cours de route sans que curl voie d'erreur
# (le 23/12/2026 : 3 088 lignes au lieu de 86 079, coupées au milieu d'un « é »). Chaque
# fichier est donc comparé au nombre de lignes annoncé par le portail, et repris au besoin.
set -uo pipefail
dir=${1:-validations}
mkdir -p "$dir"
base=${VALIDATIONS_URL:-https://data.iledefrance-mobilites.fr/api/explore/v2.1/catalog/datasets}
essais=4
pause=${VALIDATIONS_PAUSE:-10}

# Dit ce qui ne va pas dans le fichier $1 du jeu $2 ; rien s'il est complet.
defaut() {
  iconv -f UTF-8 -t UTF-8 "$1" > /dev/null 2>&1 || { echo "texte coupé ou illisible"; return; }
  local lues annoncees
  lues=$(wc -l < "$1")
  annoncees=$(curl -fsSL --retry 3 --connect-timeout 30 --speed-limit 1 --speed-time 300 "$base/$2/records?limit=1" | jq -r '.total_count // empty' 2> /dev/null)
  if [[ "$annoncees" =~ ^[0-9]+$ ]]; then
    # 1 % de marge : le jeu peut être mis à jour entre les deux appels.
    [ "$lues" -ge $((annoncees * 99 / 100)) ] || echo "$lues lignes sur $annoncees"
  elif [ "$lues" -lt 2 ]; then
    echo "fichier vide"
  else
    echo "$2 : nombre de lignes attendu inconnu, fichier gardé sans ce contrôle" >&2
  fi
}

for t in 1er 2eme 3eme 4eme; do
  for jeu in "validations-reseau-ferre-nombre-validations-par-jour-$t-trimestre" \
             "validations-reseau-ferre-profils-horaires-par-jour-type-$t-trimestre"; do
    f="$dir/$jeu.csv"
    for ((n = 1; n <= essais; n++)); do
      if curl -fsSL --retry 3 --connect-timeout 30 --speed-limit 1 --speed-time 300 -o "$f" "$base/$jeu/exports/csv?delimiter=%3B"; then
        pb=$(defaut "$f" "$jeu")
      else
        pb="téléchargement impossible"
      fi
      [ -z "$pb" ] && break
      echo "$jeu, essai $n sur $essais : $pb"
      rm -f "$f"
      [ "$n" -lt "$essais" ] && sleep $((pause * n))
    done
    if [ -f "$f" ]; then
      echo "$jeu : $(wc -l < "$f") lignes"
    else
      echo "::warning title=Affluence::$jeu indisponible ($pb)"
    fi
  done
done
ls "$dir"/*.csv > /dev/null 2>&1 || echo "::warning title=Affluence::aucune validation téléchargée, paquet sans affluence"
