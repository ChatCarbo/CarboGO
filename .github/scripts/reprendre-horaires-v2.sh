#!/usr/bin/env bash
# Met à jour horaires-v2/, le programme qui construit les horaires publiés pour la V2
# (paquets.yml), à partir de la branche de développement :
#
#   bash .github/scripts/reprendre-horaires-v2.sh origin/v2
#
# À lancer quand un changement de crates/ dans `v2` doit atteindre les téléphones (nouveau
# réseau, réseau vérifié), puis à fusionner dans `main` par une pull request. La publication,
# elle, ne lit que `main`.
set -euo pipefail
ref=${1:?branche ou commit à reprendre, par exemple origin/v2}
cd "$(dirname "$0")/../.."
commit=$(git rev-parse --verify "$ref^{commit}")
crates=(carbogo-builder carbogo-core carbogo-raptor)

rm -rf horaires-v2/crates
mkdir -p horaires-v2
git archive "$commit" Cargo.toml Cargo.lock "${crates[@]/#/crates/}" | tar -x -C horaires-v2
# Sans le code de l'app Android.
sed -i 's|^members = .*|members = ["crates/carbogo-raptor", "crates/carbogo-builder", "crates/carbogo-core"]|' horaires-v2/Cargo.toml
# Retire de Cargo.lock ce qui ne sert plus, sans changer de version.
(cd horaires-v2 && cargo metadata --format-version 1 > /dev/null)
echo "horaires-v2/ repris de $commit"
