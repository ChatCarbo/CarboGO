// Ajoute le fond de carte aux captures de CapturesTest (zone de carte transparente) :
// la carte hors ligne de CarboGO (release carte-v1 : PMTiles + style Liberty),
// rendue par MapLibre GL JS dans Chromium, avec le trajet dessiné comme dans l'app.
//
//   npm i --prefix /tmp/carte-js maplibre-gl pmtiles playwright
//   node docs/captures/carte.mjs <captures brutes> <carte dézippée> /tmp/carte-js/node_modules <sortie>
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';

const [brut, carte, modules, sortie] = process.argv.slice(2).map((p) => path.resolve(p));
// Playwright : dans le même node_modules que MapLibre, sinon celui installé globalement.
const exiger = (depuis) => {
  try {
    return createRequire(depuis)('playwright');
  } catch {
    return null;
  }
};
const { chromium } = exiger(path.join(modules, 'x.js')) ?? exiger(import.meta.url);
/** Largeur des images publiées (px). */
const LARGEUR = 540;
fs.mkdirSync(sortie, { recursive: true });

// Petit serveur de fichiers, avec les requêtes partielles qu'utilise PMTiles.
const racines = { '/carte/': carte, '/lib/': modules, '/brut/': brut };
const types = { '.json': 'application/json', '.mjs': 'text/javascript', '.js': 'text/javascript', '.png': 'image/png', '.css': 'text/css', '.html': 'text/html' };
const serveur = http.createServer((req, res) => {
  const url = decodeURIComponent(req.url.split('?')[0]);
  if (url === '/') {
    res.writeHead(200, { 'content-type': 'text/html' });
    res.end(PAGE);
    return;
  }
  const pre = Object.keys(racines).find((p) => url.startsWith(p));
  const fichier = pre && path.join(racines[pre], url.slice(pre.length));
  if (!fichier || !fichier.startsWith(racines[pre]) || !fs.existsSync(fichier)) {
    res.writeHead(404);
    res.end();
    return;
  }
  const taille = fs.statSync(fichier).size;
  const type = types[path.extname(fichier)] ?? 'application/octet-stream';
  const plage = /bytes=(\d+)-(\d*)/.exec(req.headers.range ?? '');
  if (plage) {
    const debut = Number(plage[1]);
    const fin = plage[2] ? Number(plage[2]) : taille - 1;
    res.writeHead(206, { 'content-type': type, 'content-range': `bytes ${debut}-${fin}/${taille}`, 'content-length': fin - debut + 1 });
    fs.createReadStream(fichier, { start: debut, end: fin }).pipe(res);
  } else {
    res.writeHead(200, { 'content-type': type, 'content-length': taille });
    fs.createReadStream(fichier).pipe(res);
  }
});

const PAGE = `<!doctype html><html><head><meta charset="utf-8">
<link rel="stylesheet" href="/lib/maplibre-gl/dist/maplibre-gl.css">
<script src="/lib/pmtiles/dist/pmtiles.js"></script>
<style>html,body{margin:0;width:100%;height:100%;background:#fff}#carte,#ecran{position:absolute;inset:0}#ecran{width:100%;height:100%}</style>
</head><body><div id="carte"></div><canvas id="ecran"></canvas>
<script type="module">
import * as maplibregl from '/lib/maplibre-gl/dist/maplibre-gl.mjs';
window.dessiner = async (nom, info) => {
  // Transparence déduite des deux captures (fond noir, fond blanc).
  const charger = async (suffixe) => {
    const img = new Image();
    img.src = '/brut/' + nom + '.' + suffixe + '.png';
    await img.decode();
    const c = new OffscreenCanvas(img.width, img.height);
    const g = c.getContext('2d');
    g.drawImage(img, 0, 0);
    return g.getImageData(0, 0, img.width, img.height);
  };
  const noir = await charger('noir');
  const blanc = await charger('blanc');
  const ecran = document.getElementById('ecran');
  ecran.width = noir.width;
  ecran.height = noir.height;
  const g = ecran.getContext('2d');
  const res = g.createImageData(noir.width, noir.height);
  for (let i = 0; i < noir.data.length; i += 4) {
    const a = 255 - Math.max(0, Math.min(255, blanc.data[i + 1] - noir.data[i + 1]));
    for (let k = 0; k < 3; k++) res.data[i + k] = a ? Math.min(255, Math.round((noir.data[i + k] * 255) / a)) : 0;
    res.data[i + 3] = a;
  }
  g.putImageData(res, 0, 0);
  if (info.sheet >= 1) { document.getElementById('carte').style.display = 'none'; return; }
  const protocole = new pmtiles.Protocol();
  maplibregl.addProtocol('pmtiles', protocole.tile);
  const style = JSON.parse((await (await fetch('/carte/style.json')).text()).replaceAll('{CARTE}', location.origin + '/carte')
    .replaceAll('"name_en"', '"name:fr"'));
  const map = new maplibregl.Map({ container: 'carte', style, center: [2.3522, 48.8566], zoom: 10.5, attributionControl: false, fadeDuration: 0, canvasContextAttributes: { preserveDrawingBuffer: true } });
  await new Promise((ok) => map.once('load', ok));
  const traits = info.legs.map((l) => ({ type: 'Feature', properties: { couleur: l.color, largeur: l.ride ? 5 : 3, marche: l.walk }, geometry: { type: 'LineString', coordinates: l.path } }));
  map.addSource('trajet', { type: 'geojson', data: { type: 'FeatureCollection', features: traits } });
  map.addLayer({ id: 'trajet-ligne', type: 'line', source: 'trajet', filter: ['!', ['get', 'marche']], layout: { 'line-cap': 'round', 'line-join': 'round' }, paint: { 'line-color': ['get', 'couleur'], 'line-width': ['get', 'largeur'] } });
  map.addLayer({ id: 'trajet-marche', type: 'line', source: 'trajet', filter: ['get', 'marche'], layout: { 'line-cap': 'round', 'line-join': 'round' }, paint: { 'line-color': ['get', 'couleur'], 'line-width': 4.5, 'line-dasharray': [0.1, 1.8] } });
  const points = info.legs.flatMap((l) => l.path);
  if (points.length >= 2) {
    const b = points.reduce((b, p) => b.extend(p), new maplibregl.LngLatBounds(points[0], points[0]));
    const bas = innerHeight * info.sheet;
    map.fitBounds(b, { padding: { left: 40, right: 40, top: 80, bottom: bas + 20 }, animate: false });
  }
  if (info.here) {
    // Accueil : carte centrée sur la position, avec le point de l'app.
    map.addSource('ici', { type: 'geojson', data: { type: 'Feature', properties: {}, geometry: { type: 'Point', coordinates: info.here } } });
    map.addLayer({ id: 'ici-halo', type: 'circle', source: 'ici', paint: { 'circle-radius': 16, 'circle-color': '#13897E', 'circle-opacity': 0.18 } });
    map.addLayer({ id: 'ici-point', type: 'circle', source: 'ici', paint: { 'circle-radius': 6, 'circle-color': '#13897E', 'circle-stroke-color': '#FFFFFF', 'circle-stroke-width': 3 } });
    map.jumpTo({ center: info.here, zoom: 15 });
  }
  await new Promise((ok) => map.once('idle', ok));
};
window.pret = true;
</script></body></html>`;

await new Promise((ok) => serveur.listen(0, '127.0.0.1', ok));
const base = `http://127.0.0.1:${serveur.address().port}/`;
const navigateur = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
const noms = fs.readdirSync(brut).filter((f) => f.endsWith('.noir.png')).map((f) => f.slice(0, -9)).sort();
for (const nom of noms) {
  const { width, height } = await (async () => {
    const b = fs.readFileSync(path.join(brut, nom + '.noir.png'));
    return { width: b.readUInt32BE(16), height: b.readUInt32BE(20) };
  })();
  const page = await navigateur.newPage({ viewport: { width: width / 2, height: height / 2 }, deviceScaleFactor: LARGEUR / (width / 2) });
  page.on('pageerror', (e) => console.error(nom, e.message));
  await page.goto(base);
  await page.waitForFunction(() => window.pret === true);
  const info = JSON.parse(fs.readFileSync(path.join(brut, nom + '.json'), 'utf8'));
  await page.evaluate(([n, i]) => window.dessiner(n, i), [nom, info]);
  await page.screenshot({ path: path.join(sortie, nom + '.png') });
  await page.close();
  console.log('capture', nom);
}
await navigateur.close();
serveur.close();
