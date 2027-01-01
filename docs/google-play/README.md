# CarboGO sur Google Play

Ce qu'il faut remplir dans la [Play Console](https://play.google.com/console) pour ouvrir le test
fermé. Exigences relevées dans l'aide de Google le 23/12/2026. Les noms des écrans peuvent changer.

Le nom légal, l'adresse et l'e-mail du compte se saisissent dans la Play Console seulement : ils ne
vont ni dans ce dépôt, ni dans un ticket.

## Ce que Google exige, et où en est l'app

| Exigence | CarboGO |
|---|---|
| [Cibler Android 16 (API 36)](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en) | oui |
| Format AAB | `./gradlew bundlePlay -Pcarbogo.play`, ou fichier `aab-google-play` du workflow **Version signée** |
| [Pages mémoire de 16 Ko](https://developer.android.com/guide/practices/page-sizes) sur 64 bits | oui, vérifié sur l'AAB |
| [Signature](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en) | clé d'application créée par Google (choix du 23/12/2026) ; la clé du projet sert de clé d'importation |
| [Règles de confidentialité](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en-GB) en ligne et dans l'app | [docs/CONFIDENTIALITE.md](../CONFIDENTIALITE.md), lien dans Réglages > À propos |
| Usage de la position expliqué avant la demande d'Android | fenêtre « Votre position » (« Ta position » dans la V2) |
| [Optimisation de batterie](https://developer.android.com/training/monitoring-device-state/doze-standby?hl=en) : demande directe réservée à quelques usages | permission retirée de la version Google Play |
| [Test fermé](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en) : 12 testeurs inscrits 14 jours d'affilée | à faire |

## Ordre des étapes

1. Attendre la validation du compte.
2. Créer l'application : nom `CarboGO`, langue par défaut français (France), application, gratuite.
3. Dans la signature d'application, garder la clé créée par Google (choix par défaut).
4. Lancer **Version signée** sur GitHub, approuver, télécharger `aab-google-play` dans la page de
   l'exécution et le dézipper.
5. Test interne d'abord : envoyer l'AAB, s'inscrire et essayer l'app installée depuis le Play Store.
6. Remplir la fiche et les déclarations ci-dessous.
7. Test fermé : créer la liste des adresses Google des testeurs, envoyer la même version à
   l'examen, puis partager le lien d'inscription.
8. Garder au moins 12 inscrits pendant 14 jours d'affilée, noter leurs retours et les corrections :
   Google les demande avant d'accorder la mise en production.

Les testeurs qui ont déjà la version de GitHub doivent exporter leurs données (Réglages >
Sauvegarde), désinstaller, installer depuis le Play Store, puis importer : la clé n'est pas la même.

## Fiche

La fiche de la V2 se met en ligne avec la V2, jamais avant : elle promet toute la France. La
modifier pendant un examen de Google peut aussi relancer cet examen.

| Champ | Valeur |
|---|---|
| Nom | `fastlane/metadata/android/fr-FR/title.txt` |
| Description courte (80 caractères au plus) | `fastlane/metadata/android/fr-FR/short_description.txt` |
| Description complète | `fastlane/metadata/android/fr-FR/full_description.txt` |
| Catégorie | Plans et navigation |
| Icône 512 × 512 | `fastlane/metadata/android/en-US/images/icon.png` |
| Image de présentation 1024 × 500 | `fastlane/metadata/android/fr-FR/images/featureGraphic.png` |
| Captures de téléphone (2 à 8) | `fastlane/metadata/android/en-US/images/phoneScreenshots/`, 1080 × 1920, titres en français |
| Vidéo | lien YouTube, en non répertorié ou public, sans publicité ni limite d'âge ; seules les 30 premières secondes se lancent toutes seules |
| Règles de confidentialité | `https://github.com/ChatCarbo/CarboGO/blob/main/docs/CONFIDENTIALITE.md` |

## Déclarations (Contenu de l'application)

| Rubrique | Réponse |
|---|---|
| Annonces | Non |
| Accès à l'application | Toutes les fonctions sont accessibles sans identifiants |
| Public cible | 13 ans et plus ; pas conçue pour les enfants |
| Classification du contenu | catégorie utilitaire ; non à tout : violence, sexualité, langage grossier, drogues, jeux d'argent, échanges entre utilisateurs, achats. **Oui** si l'on demande si la position de l'utilisateur est partagée avec des tiers (IGN) |
| Application gouvernementale, fonctions financières, santé, actualités | Non |
| Identifiant publicitaire | Non |

### Service au premier plan : position

- Type : `location`. Cas d'usage : **Background Location Updates : Navigation**.
- Description : « Quand l'utilisateur appuie sur "Y aller", CarboGO le guide le long de son trajet en
  transports ou à pied : arrêts restants, alerte "Descends à la prochaine", écart de chemin. Une
  notification permanente affiche la consigne et un bouton "Arrêter". Le service s'arrête à l'arrivée. »
- Conséquence si la tâche est différée ou interrompue : « L'utilisateur, téléphone dans la poche, ne
  reçoit pas l'alerte à temps et manque son arrêt. »
- Vidéo à fournir (lien, YouTube non répertorié par exemple) : ouvrir l'app, chercher un trajet,
  l'ouvrir, appuyer sur « Y aller », montrer la notification, éteindre puis rallumer l'écran, appuyer
  sur « Arrêter ». Choisir un trajet entre deux gares, pas son domicile.

L'app ne demande pas `ACCESS_BACKGROUND_LOCATION`. Si Google demande quand même la déclaration de
position en arrière-plan, reprendre la même description et la même vidéo.

### Sécurité des données

Google appelle « collecte » tout envoi hors du téléphone, même sans rien garder. Il faut donc
déclarer ce qui part à l'IGN. Ces réponses sont volontairement prudentes.

| Question | Réponse |
|---|---|
| L'app collecte ou partage des données | Oui |
| Données chiffrées en transit | Oui |
| Création de compte | Non |
| Moyen de demander la suppression | Non : rien n'est conservé par CarboGO |
| **Position exacte** | collectée et partagée (IGN) ; pas de traitement éphémère déclaré, l'IGN ayant ses propres règles ; facultative ; finalité : fonctionnement de l'application |
| **Position approximative** (V2) | collectée et partagée ; facultative ; finalité : fonctionnement de l'application. Trois destinataires : Open-Meteo pour la pluie (secteurs d'environ 10 km, journaux gardés 90 jours au plus), GitHub pour la carte et les horaires (carrés d'environ 6 km, nom de la région), OpenFreeMap pour la carte en ligne (zone affichée) |
| **Historique des recherches dans l'application** (adresses saisies) | collecté ; pas « partagé », car envoyé à l'IGN sur action de l'utilisateur ; facultatif ; finalité : fonctionnement de l'application |
| Tout le reste (contacts, identifiants, diagnostics, activité…) | Non |

La fiche affichera donc que l'app peut partager la position. Ne pas écrire « aucune donnée
collectée » dans les textes : dire « ni compte, ni pistage, ni services Google ».
