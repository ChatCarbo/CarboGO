// Relais d'essai de la V2 : GET /trips avec les réseaux de NEW_FEEDS en plus, et GET /health.
//
// Il est séparé du relais de production (relay/), que la V1 publiée utilise : une erreur, un
// calcul trop long ou trop de mémoire ici ne touche pas la V1. Le code est celui de relay/,
// sans copie. Ni clé PRIM, ni bucket R2, ni tâche planifiée : l'Île-de-France reste à l'autre.

import relay from "../../relay/src/index.js";
import { FEEDS } from "../../relay/src/flux.js";
import { NEW_FEEDS } from "./flux.js";

/** À changer à chaque modification : /health dit si le déploiement est à jour. */
const VERSION = "2026-12-26-essai";

Object.assign(FEEDS, NEW_FEEDS);

export default {
  async fetch(request, env, ctx) {
    const { pathname } = new URL(request.url);
    if (pathname === "/trips") return relay.fetch(request, env, ctx);
    if (pathname === "/health") return Response.json({ ok: true, version: VERSION, reseaux: Object.keys(FEEDS).length });
    return Response.json({ error: "introuvable" }, { status: 404 });
  },
};
