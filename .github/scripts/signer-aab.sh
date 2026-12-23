#!/usr/bin/env bash
# Signe l'AAB envoyé à Google Play : signer-aab.sh <AAB non signé> <AAB signé>
# Avec KEYSTORE_BASE64 et KEYSTORE_PASSWORD ; la clé n'est ici qu'une clé d'importation.
set -euo pipefail
src=$1 out=$2
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
if [ -z "${KEYSTORE_BASE64:-}" ] || [ -z "${KEYSTORE_PASSWORD:-}" ]; then
  echo "::error title=Clé de signature absente::Ajouter KEYSTORE_BASE64 et KEYSTORE_PASSWORD dans l'environnement « signature » (docs/DEVELOPPEMENT.md)."
  exit 1
fi
tr -d '[:space:]' <<< "$KEYSTORE_BASE64" | base64 -d > "$tmp/cle.jks"
mkdir -p "$(dirname "$out")"
jarsigner -keystore "$tmp/cle.jks" -storepass:env KEYSTORE_PASSWORD -sigalg SHA256withRSA -digestalg SHA-256 \
  -signedjar "$out" "$src" "${KEY_ALIAS:-carbogo}" > /dev/null
jarsigner -verify "$out" | grep -q 'jar verified' || { echo "::error::Signature de l'AAB non vérifiée"; exit 1; }
