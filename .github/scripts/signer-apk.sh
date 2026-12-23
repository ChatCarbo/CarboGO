#!/usr/bin/env bash
# Signe les APK de release : signer-apk.sh <dossier des APK non signés> <dossier de sortie> <version>
#
# Avec KEYSTORE_BASE64 et KEYSTORE_PASSWORD (environnement GitHub « signature »), signe
# avec la vraie clé. Avec CLE_JETABLE=1, crée une clé d'essai, perdue à la fin du job.
set -euo pipefail
src=$1 out=$2 version=$3
sdk="${ANDROID_HOME:?}"
apksigner=$(ls -d "$sdk"/build-tools/*/ | sort -V | tail -1)apksigner
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
ks="$tmp/cle.jks"
alias=${KEY_ALIAS:-carbogo}

if [ "${CLE_JETABLE:-}" = 1 ]; then
  KEYSTORE_PASSWORD=$(openssl rand -hex 16)
  export KEYSTORE_PASSWORD
  keytool -genkeypair -keystore "$ks" -alias "$alias" -keyalg RSA -keysize 2048 -validity 30 \
    -dname "CN=CarboGO essai" -storepass:env KEYSTORE_PASSWORD 2> /dev/null
else
  if [ -z "${KEYSTORE_BASE64:-}" ] || [ -z "${KEYSTORE_PASSWORD:-}" ]; then
    echo "::error title=Clé de signature absente::Ajouter KEYSTORE_BASE64 et KEYSTORE_PASSWORD dans l'environnement « signature » (docs/DEVELOPPEMENT.md)."
    exit 1
  fi
  tr -d '[:space:]' <<< "$KEYSTORE_BASE64" | base64 -d > "$ks"
fi

mkdir -p "$out"
shopt -s nullglob
apks=("$src"/app-*-unsigned.apk)
[ ${#apks[@]} -gt 0 ] || { echo "::error::Aucun APK à signer dans $src"; exit 1; }
for apk in "${apks[@]}"; do
  abi=$(basename "$apk" -unsigned.apk)
  abi=${abi%-release}
  signed="$out/CarboGO-$version-${abi#app-}.apk"
  "$apksigner" sign --ks "$ks" --ks-key-alias "$alias" --ks-pass env:KEYSTORE_PASSWORD \
    --v4-signing-enabled false --out "$signed" "$apk"
  "$apksigner" verify --print-certs "$signed" > "$tmp/certs.txt"
done
(cd "$out" && sha256sum ./*.apk | sed 's|\./||' > SHA256SUMS.txt)
# Empreinte publique du certificat : la même pour toutes les versions.
sed -n 's/.*certificate SHA-256 digest: //p' "$tmp/certs.txt" | head -1 > "$out/empreinte-certificat.txt"
[ -s "$out/empreinte-certificat.txt" ] || { echo "::error::Empreinte du certificat introuvable"; exit 1; }
