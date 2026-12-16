#!/usr/bin/env bash
# Télécharge les validations du réseau ferré publiées par Île-de-France Mobilités
# (nombre par jour et profils horaires, un jeu par trimestre) dans le dossier $1,
# pour l'affluence estimée (carbogo-builder --validations).
# Un jeu manquant n'arrête rien : l'affluence se calcule avec ceux qui restent.
set -uo pipefail
dir=${1:-validations}
mkdir -p "$dir"
base=https://data.iledefrance-mobilites.fr/api/explore/v2.1/catalog/datasets
for t in 1er 2eme 3eme 4eme; do
  for jeu in "validations-reseau-ferre-nombre-validations-par-jour-$t-trimestre" \
             "validations-reseau-ferre-profils-horaires-par-jour-type-$t-trimestre"; do
    if curl -fsSL --retry 3 -o "$dir/$jeu.csv" "$base/$jeu/exports/csv?delimiter=%3B"; then
      echo "$jeu : $(wc -l < "$dir/$jeu.csv") lignes"
    else
      rm -f "$dir/$jeu.csv"
      echo "::warning title=Affluence::$jeu indisponible"
    fi
  done
done
ls "$dir"/*.csv > /dev/null 2>&1 || echo "::warning title=Affluence::aucune validation téléchargée, paquet sans affluence"
