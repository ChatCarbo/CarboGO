#!/usr/bin/env bash
# Horaires TCL (Lyon) : le Grand Lyon demande un compte, donné par les secrets GitHub
# GRANDLYON_USERNAME et GRANDLYON_PASSWORD. Rien d'eux n'est écrit à l'écran ni passé en
# argument de commande (visible des autres programmes).
#
#   telecharger-tcl.sh <fichier.zip>
#
# Sortie 0 : fichier vérifié ; 3 : pas de secrets ; 1 : refus ou fichier inutilisable.
set -euo pipefail
out=$1
url=https://download.data.grandlyon.com/files/rdata/tcl_sytral.tcltheorique/GTFS_TCL.ZIP
if [ -z "${GRANDLYON_USERNAME:-}" ] || [ -z "${GRANDLYON_PASSWORD:-}" ]; then
  echo "TCL : secrets GRANDLYON_USERNAME et GRANDLYON_PASSWORD absents" >&2
  exit 3
fi
quote() { printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g'; }
# Pas de redirection suivie : l'identifiant ne part que vers ce serveur.
code=$(printf 'user = "%s:%s"\n' "$(quote "$GRANDLYON_USERNAME")" "$(quote "$GRANDLYON_PASSWORD")" |
  curl -sS --proto '=https' --connect-timeout 20 --retry 6 --max-time 300 --config - -o "$out.part" -w '%{http_code}' "$url") || {
  echo "TCL : serveur injoignable" >&2
  rm -f "$out.part"
  exit 1
}
if [ "$code" != 200 ]; then
  echo "TCL : réponse HTTP $code (401 : identifiant refusé ; 403 : conditions à accepter sur le site)" >&2
  rm -f "$out.part"
  exit 1
fi
if ! unzip -tqq "$out.part" || ! unzip -l "$out.part" | grep -q 'stop_times\.txt$'; then
  echo "TCL : le fichier reçu n'est pas un GTFS" >&2
  rm -f "$out.part"
  exit 1
fi
mv "$out.part" "$out"
echo "TCL : $(stat -c %s "$out") octets"
# Les lignes par type : un changement chez le Grand Lyon (circuits scolaires, par exemple) se voit ici.
python3 - "$out" <<'PY'
import collections, csv, io, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    def rows(name):
        path = next(n for n in z.namelist() if n.split("/")[-1] == name)
        return csv.DictReader(io.TextIOWrapper(z.open(path), "utf-8-sig"))
    trips = collections.Counter(t["route_id"] for t in rows("trips.txt"))
    lines = collections.defaultdict(lambda: collections.defaultdict(int))
    for r in rows("routes.txt"):
        lines[r["route_type"]][r["route_short_name"] or r["route_long_name"]] += trips[r["route_id"]]
for kind, names in sorted(lines.items()):
    print(f"TCL, type {kind} : {len(names)} lignes ({', '.join(f'{n} {c}' for n, c in sorted(names.items()))})")
PY
