"""passage.py <scénario> <sortie> : V1 remplie, puis V2 installée par-dessus, sur un émulateur."""
import datetime, html, json, os, re, sqlite3, subprocess, sys, time

scenario, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
SDK = os.environ["ANDROID_HOME"]
ADB = f"{SDK}/platform-tools/adb"
PKG = "io.github.chatcarbo.carbogo"
ACT = f"{PKG}/{PKG}.MainActivity"
D = f"/data/data/{PKG}"
os.environ["ANDROID_AVD_HOME"] = os.path.expanduser("~/.android/avd")
os.makedirs(os.environ["ANDROID_AVD_HOME"], exist_ok=True)


def sh(cmd, check=True, **k):
    r = subprocess.run(cmd, shell=isinstance(cmd, str), capture_output=True, text=True, **k)
    if check and r.returncode:
        print(r.stdout[-2000:], r.stderr[-2000:])
        raise SystemExit(f"échec : {cmd}")
    return r.stdout.strip()


def adb(*a, check=True, **k):
    return sh([ADB, *a], check=check, **k)


def su(cmd, check=False):
    return adb("shell", cmd, check=check)


def log(titre, texte):
    print(f"[{time.strftime('%H:%M:%S')}] {titre} : {texte}", flush=True)
    with open(f"{out}/resume.txt", "a") as f:
        f.write(f"{titre} : {texte}\n")


def emulateur():
    image = "system-images;android-34;default;x86_64"
    b = f"{SDK}/cmdline-tools/latest/bin"
    sh("sudo chmod 666 /dev/kvm")
    sh(f"yes 2>/dev/null | {b}/sdkmanager emulator platform-tools '{image}' > /dev/null", check=False)
    sh(f"echo no | {b}/avdmanager create avd -n essai -k '{image}' -d pixel_6 --force")
    subprocess.Popen([f"{SDK}/emulator/emulator", "-avd", "essai", "-no-window", "-no-audio", "-no-boot-anim", "-no-snapshot",
                      "-memory", "3072", "-partition-size", "6000", "-gpu", "swiftshader_indirect"],
                     stdout=open(f"{out}/emulateur.txt", "w"), stderr=subprocess.STDOUT)
    adb("wait-for-device", timeout=300)
    for _ in range(150):
        if su("getprop sys.boot_completed") == "1":
            break
        time.sleep(2)
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    time.sleep(20)


def ecran():
    su("uiautomator dump /sdcard/e.xml")
    return su("cat /sdcard/e.xml")


def textes(x=None):
    x = x if x is not None else ecran()
    return [html.unescape(t).replace("\n", " ") for t in re.findall(r'(?:text|content-desc)="([^"]+)"', x)]


def appuyer(t):
    for _ in range(5):
        m = re.search(r'(?:text|content-desc)="' + t + r'[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', html.unescape(ecran()))
        if m:
            a, b, c, d = map(int, m.groups())
            su(f"input tap {(a + c) // 2} {(b + d) // 2}")
            time.sleep(3)
            return True
        time.sleep(1)
    return False


n = 0


def photo(nom):
    global n
    n += 1
    with open(f"{out}/{n:02d}-{nom}.png", "wb") as f:
        f.write(subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True).stdout)


def installer(apk):
    r = subprocess.run([ADB, "install", "-r", f"apks/{apk}"], capture_output=True, text=True)
    return (r.stdout + r.stderr).strip().replace("\n", " ")[-200:]


def avion(on):
    su(f"cmd connectivity airplane-mode {'enable' if on else 'disable'}")


def lancer():
    su(f"am start -n {ACT}")


def stop():
    su(f"am force-stop {PKG}")
    time.sleep(1)


def attendre(mots, limite=150):
    debut = time.time()
    while time.time() - debut < limite:
        t = textes()
        if any(m in x for m in mots for x in t):
            return time.time() - debut, t
        time.sleep(0.5)
    return None, textes()


def tirer(nom):
    """Copie locale des préférences et du réseau installé."""
    d = f"{out}/{nom}"
    os.makedirs(d, exist_ok=True)
    for a, b in [("shared_prefs/carbogo.xml", "carbogo.xml"), ("shared_prefs/carbogo_co2.xml", "co2.xml"),
                 ("files/data/network.sqlite", "network.sqlite"), ("files/data/manifest.json", "manifest.json")]:
        adb("pull", f"{D}/{a}", f"{d}/{b}", check=False)
    return d


def prefs(f):
    import xml.etree.ElementTree as ET
    r = {}
    if os.path.exists(f):
        for e in ET.parse(f).getroot():
            r[e.get("name")] = [x.text for x in e] if e.tag == "set" else e.text if e.tag == "string" else e.get("value")
    return r


def choix(d):
    """Favoris et évitements par nom, zone et identifiant, donc comparables d'un réseau à l'autre."""
    p = prefs(f"{d}/carbogo.xml")
    db = sqlite3.connect(f"{d}/network.sqlite")
    g = lambda i: "?" if i is None else (db.execute("SELECT name || ' <' || stop_id || '>' FROM stations WHERE station_idx=?", (i,)).fetchone() or ["INCONNUE"])[0]
    l = lambda i: (db.execute("SELECT line_id || ' ' || short_name FROM lines WHERE line_idx=?", (i,)).fetchone() or ["INCONNUE"])[0]
    csv = lambda k: [int(x) for x in (p.get(k) or "").split(",") if x]
    return {
        "lieux": [f"{x['label']} = {g(x['station'])}" for x in json.loads(p.get("places") or "[]")],
        "trajets": [f"{g(x['from']) if 'from' in x else 'Ma position'} -> {g(x['to'])}" for x in json.loads(p.get("trips") or "[]")],
        "gares évitées": sorted(g(i) for i in csv("avoid_stations")),
        "lignes évitées": sorted(l(i) for i in csv("avoid_lines")),
        "modes évités": p.get("avoid_modes"),
        "réglages": {k: p.get(k) for k in ["sort", "cow_unit", "eco_slack", "achievement_notif", "data_mobile", "battery_asked"]},
    }


def comparer(nom, avant):
    d = tirer(nom)
    ok = True
    try:
        apres = choix(d)
    except Exception as e:
        log(nom, f"ILLISIBLE {e}")
        return False
    for k in avant:
        if avant[k] != apres[k]:
            ok = False
            log(nom, f"DIFFÉRENT {k} : {avant[k]} => {apres[k]}")
    a, b = prefs(f"{out}/avant/co2.xml"), prefs(f"{d}/co2.xml")
    co2 = all(json.loads(a[k]) == json.loads(b.get(k, "null")) for k in ("days", "trips", "achievements"))
    m = json.load(open(f"{d}/manifest.json"))
    log(nom, f"{'TOUT GARDÉ' if ok else 'PERTES'} ; CO₂ {'identique' if co2 else 'DIFFÉRENT ' + str(b)} ; paquets {[p['id'] for p in m.get('packs', [])]}")
    return ok and co2


def ecrire(nom, contenu):
    f = f"{out}/{nom}"
    open(f, "w").write(contenu)
    adb("push", f, f"/data/local/tmp/{nom}")
    u = su(f"stat -c %u {D}")
    su(f"mkdir -p {D}/shared_prefs; cp /data/local/tmp/{nom} {D}/shared_prefs/{nom}; chown -R {u}:{u} {D}/shared_prefs; chmod 771 {D}/shared_prefs; chmod 660 {D}/shared_prefs/{nom}; restorecon -R {D}/shared_prefs")


def remplir(carte):
    """Favoris, évitements, réglages et compteur, comme la V1 les écrit."""
    d = tirer("v1-vide")
    db = sqlite3.connect(f"{d}/network.sqlite")
    s = lambda nom: db.execute("SELECT station_idx FROM stations s WHERE name=? ORDER BY (SELECT COUNT(*) FROM station_areas a WHERE a.station_idx=s.station_idx) DESC", (nom,)).fetchone()[0]
    l = lambda i: db.execute("SELECT line_idx FROM lines WHERE line_id=?", (i,)).fetchone()[0]
    bus = db.execute("SELECT line_idx FROM lines WHERE mode=4 AND short_name='91'").fetchone()[0]
    p = prefs(f"{d}/carbogo.xml")
    texte = {
        "places": json.dumps([{"label": "Maison", "station": s("Vincennes")}, {"label": "Travail", "station": s("La Défense")},
                              {"label": "Mamie", "station": s("Épernon")}, {"label": "Piscine", "station": s("Versailles Chantiers")}]),
        "trips": json.dumps([{"to": s("La Défense"), "from": s("Vincennes")}, {"to": s("Nation")}, {"to": s("Épernon"), "from": s("Gare de Lyon")}]),
        "avoid_stations": f"{s('Châtelet')},{s('Créteil - Préfecture')}",
        "avoid_lines": f"{l('IDFM:C01384')},{bus}",
        "avoid_modes": "3",
    }
    x = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n'
    for k, v in texte.items():
        x += f'<string name="{k}">{html.escape(v)}</string>\n'
    for k, v in {"cow_unit": False, "achievement_notif": True, "data_mobile": True, "battery_asked": True, "offline_map": carte}.items():
        x += f'<boolean name="{k}" value="{str(v).lower()}" />\n'
    x += '<int name="eco_slack" value="30" /><int name="defaults_version" value="2" />\n'
    x += f'<long name="data_checked_at" value="{int(time.time() * 1000)}" />\n</map>\n'
    ecrire("carbogo.xml", x)
    j = datetime.date.today().toordinal() - datetime.date(1970, 1, 1).toordinal()
    t = [{"day": j - k, "minute": 500 + k, "saved": g, "car": g + 100, "trip": 100, "eco": True, "active": False, "worst": False,
          "label": "Vincennes → La Défense", "lines": ["1"]} for k, g in [(40, 900), (3, 2400), (1, 1500)]]
    q = lambda o: html.escape(json.dumps(o, ensure_ascii=False))
    ecrire("carbogo_co2.xml", '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n'
           + f'<string name="days">{q({str(a["day"]): a["saved"] for a in t})}</string>\n<string name="trips">{q(t)}</string>\n'
           + f'<string name="achievements">{q({"petite_vache": j - 40, "vache_verte": j - 3})}</string>\n</map>\n')


ACCUEIL_V1 = ["Où allez-vous"]
V2 = ["Où vas-tu", "Cartes et temps réel"]


def prete_v1(apk, carte=False):
    log("Installation", f"{apk} : {installer(apk)}")
    lancer()
    t, x = attendre(ACCUEIL_V1)
    if t is None:
        log("V1", f"accueil absent : {x}")
    time.sleep(10)
    stop()
    remplir(carte)
    lancer()
    t, x = attendre(ACCUEIL_V1)
    time.sleep(5)
    photo("v1-accueil")
    log("V1 remplie, à l'écran", " | ".join(textes())[:600])
    if carte:
        for _ in range(200):
            e = su(f"cat {D}/files/carte-auto/etat.json 2>/dev/null")
            if '"cells"' in e and '"checked_at":0' not in e:
                break
            time.sleep(3)
        log("V1, carte", su(f"du -sm {D}/files/carte-auto"))
        time.sleep(8)
        photo("v1-carte")
    stop()
    avant = choix(tirer("avant"))
    log("V1, choix", json.dumps(avant, ensure_ascii=False))
    return avant


def plantage(nom):
    j = adb("logcat", "-d", check=False)
    open(f"{out}/journal-{nom}.txt", "w").write(j)
    if re.search(f"Process: {PKG}|ANR in {PKG}|Fatal signal.*carbogo", j):
        log(nom, "PLANTAGE ou blocage : " + " / ".join(re.findall(r"(?:AndroidRuntime|ANR in).*", j)[:6]))
    su("logcat -c")


def sauver():
    su(f"cd {D} && tar -cf /data/local/tmp/v1.tar --exclude=files/carte-auto files shared_prefs")


def remettre(apk):
    """La même V1 remplie, comme neuve."""
    adb("uninstall", PKG, check=False)
    installer(apk)
    u = su(f"stat -c %u {D}")
    su(f"cd {D} && tar -xf /data/local/tmp/v1.tar && chown -R {u}:{u} files shared_prefs && restorecon -R {D}")


def passer(nom):
    log(nom, f"V2 par-dessus : {installer('v2.apk')}")
    lancer()
    t, x = attendre(V2)
    log(nom, f"V2 utilisable en {t and round(t, 1)} s (lecture de l'écran comprise, émulateur)")
    time.sleep(4)
    photo(nom + "-premier-ecran")
    log(nom + " premier écran", " | ".join(textes())[:500])


emulateur()
su("logcat -c")
if scenario in ("principal", "v102", "v100"):
    apk = {"principal": "v106.apk", "v102": "v102.apk", "v100": "v100.apk"}[scenario]
    avant = prete_v1(apk, carte=scenario == "principal")
    if scenario == "principal":
        pass
    avion(True)
    passer("passage")
    comparer("apres-passage", avant)
    plantage("passage")
    log("Carte V1 avant le choix", su(f"du -sm {D}/files/carte-auto {D}/files/carte 2>/dev/null"))
    log("Bouton Continuer", appuyer("Continuer"))
    time.sleep(6)
    photo("v2-accueil")
    log("V2, accueil", " | ".join(textes())[:900])
    log("Carte V1 après le choix", su(f"du -sm {D}/files/carte-auto {D}/files/carte 2>/dev/null"))
    su("input swipe 540 1900 540 700 300")
    time.sleep(2)
    photo("v2-accueil-bas")
    log("V2, accueil déroulé", " | ".join(textes())[:900])
    if appuyer("Réglages"):
        photo("v2-reglages")
        log("V2, réglages", " | ".join(textes())[:900])
        if appuyer("À éviter"):
            photo("v2-a-eviter")
            log("V2, à éviter", " | ".join(textes())[:600])
    stop()
    lancer()
    log("Relance", f"accueil en {attendre(['Où vas-tu'])[0]}")
    time.sleep(6)
    comparer("apres-relance", avant)
    # Réseau retrouvé, à la position de Paris : la mise à jour et la carte se font.
    avion(False)
    time.sleep(15)
    stop()
    for p in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"):
        su(f"pm grant {PKG} android.permission.{p}")
    lancer()
    for _ in range(20):
        adb("emu", "geo", "fix", "2.3522", "48.8566", check=False)
        time.sleep(3)
    photo("v2-en-ligne")
    log("V2 en ligne", " | ".join(textes())[:700])
    log("Carte en ligne", su(f"du -sm {D}/files/* 2>/dev/null").replace("\n", " ; "))
    comparer("apres-en-ligne", avant)
    plantage("fin")
elif scenario == "coupure":
    avant = prete_v1("v106.apk")
    sauver()
    avion(True)
    for quand in ["manifeste", "manifeste+0.3", "0.7", "1.5", "2.5", "3.5"]:
        nom = f"coupure-{quand}"
        remettre("v106.apk")
        installer("v2.apk")
        lancer()
        if quand.startswith("manifeste"):
            plus = quand.partition("+")[2]
            su(f"while ! grep -q fr-trains {D}/files/data/manifest.json 2>/dev/null; do :; done; {'sleep ' + plus + ';' if plus else ''} kill -9 $(pidof {PKG})")
        else:
            time.sleep(float(quand))
            su(f"kill -9 $(pidof {PKG})")
        log(nom, "arrêtée ; manifeste V2 " + ("déjà" if "fr-trains" in su(f"cat {D}/files/data/manifest.json") else "pas encore") + " en place")
        su(f"am force-stop {PKG}")
        lancer()
        t, _ = attendre(V2)
        time.sleep(4)
        log(nom, f"relancée, prête en {t}")
        appuyer("Continuer")
        photo(nom)
        comparer(nom, avant)
    plantage("coupure")
elif scenario == "place":
    avant = prete_v1("v106.apk")
    sauver()
    avion(True)
    for libre in [450, 250, 170, 120]:
        nom = f"place-{libre}"
        su("rm -f /data/local/tmp/plein")
        remettre("v106.apk")
        installer("v2.apk")
        dispo = int(su("df -k /data | tail -1").split()[3])
        su(f"fallocate -l {(dispo - libre * 1024) * 1024} /data/local/tmp/plein")
        log(nom, f"libre : {int(su('df -k /data | tail -1').split()[3]) // 1024} Mo")
        lancer()
        t, x = attendre(V2, 40)
        time.sleep(4)
        log(nom, f"prête en {t} ; écran : {' | '.join(textes())[:300]}")
        photo(nom)
        stop()
        comparer(nom, avant)
        su("rm -f /data/local/tmp/plein")
        lancer()
        attendre(V2, 60)
        appuyer("Continuer")
        time.sleep(15)
        photo(nom + "-place-rendue")
        stop()
        comparer(nom + "-place-rendue", avant)
    plantage("place")
adb("emu", "kill", check=False)
