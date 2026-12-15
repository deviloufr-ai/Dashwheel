# Review Dashwheel — 15 décembre 2026

Review en lecture seule du repo GitHub `deviloufr-ai/Dashwheel` (branche par défaut, commit `f4db6fd` du 13/12/2026), via l'API GitHub, sans clone ni build. Trois axes : sécurité/manifest/Gradle/CI, couche véhicule (OBD/CAN/Bluetooth/phone link), UI/architecture/tests/docs. Les limites sont en fin de document.

## Résumé

Dashwheel est un launcher/dashboard pour autoradios Android (QF, FYT, Microntek, HCN…), Kotlin + Jetpack Compose, MapLibre, OBD2 ELM327 (Bluetooth/USB), CAN box du firmware, USB CAN listen-only, app compagnon téléphone, mécanicien IA (Gemini/Claude/OpenAI-compatible), 24 skins, 12 langues. Deux éditions depuis un code : `github` (complète, root/Shizuku/ADB interne, auto-update GitHub) et `play` (`com.dashwheel.app`, sans root ni self-update).

Chiffres : modules Gradle `:app :companion :link :display :unitproto :fakeunit :baselineprofile :roadreplay` ; ~394 fichiers Kotlin à plat dans `app/src/main/java/com/openauto/dash/` (~7,9 Mo) ; compile/target SDK 36, minSdk 28, AGP 8.13.2, Kotlin 2.1.0, Compose BOM 2024.12.01 ; ~195 fichiers de tests unitaires JVM ; 9 issues ouvertes (pas 13) au 15/12, dont 3 bugs récents très bien documentés (#231 HCN portes via logcat, #232 widgets sans taille, #233 carte claire en dark mode).

Verdict : produit très abouti, défensif face au terrain, avec une vraie culture de test en logique pure et une CI sérieuse. Les risques principaux ne sont pas des failles spectaculaires mais : (1) des boucles de session/poll qui peuvent mourir définitivement sur une exception non-IO, (2) des sources véhicule non authentifiées (broadcasts exportés, logcat) traitées avec trop de confiance, (3) une UI monolithique (composable de ~2 360 lignes, 24 skins dupliqués, singletons globaux) sans aucun test UI pour sécuriser les refactorings, (4) quelques incohérences de sécurité faciles à corriger (backup des clés, épinglage des Actions).

## Points forts

- **Self-update exemplaire** (`UpdateManager.kt`) : allowlist d'hôtes https, copie dans le cache privé (anti-TOCTOU), vérification package + version supérieure + certificats signataires strictement égaux avant install — pensé pour les unités PMPatchées où le système ne vérifie plus les signatures. Downgrade avec comparaison SHA-256. Le flavor play ne s'auto-met jamais à jour.
- **CI cloisonnée** (`.github/workflows/build.yml`) : lint + tests des deux éditions en matrice, PR = debug sans secrets, job signé en lecture seule, job release sans build, échec dur si release CI sans keystore, promotion stable manuelle. Actions tierces du job signé épinglées par SHA.
- **Séparation des éditions réelle** : le manifest play retire les permissions privilégiées (`tools:node="remove"`), les shells refusent avant tout `su` en édition play, Shizuku uniquement côté github.
- **Tests logique pure excellents** : parsers OBD/CAN/SLCAN/HLA purs et testés (`ObdParserTest`, `VehicleBusTest`, `SecureChannelTest`…), grille/persistance/migrations (`DashboardStoreTest` 40 Ko), `:fakeunit` (fausse firmware FYT pour émulateur), `:link`/`:unitproto` purs JVM.
- **Protocole téléphone solide** (`link/SecureChannel.kt`) : ECDH éphémère, HKDF, AES-256-GCM avec compteur par direction, MAC de transcript, frames bornées, comparaison constante.
- **Robustesse terrain ELM327** : 3 canaux RFCOMM mémorisés, réveil d'adaptateur, lien zombie détecté, PIDs négociés, requêtes combinées abandonnées après misses, horloge monotone.
- **Modèle véhicule cohérent** (`vehicle/`) : source/qualité/TTL/liveness, « inconnu = null, jamais 0 », preuve anti-zéro firmware.
- **i18n exemplaire** : 12 locales en parité complète (74 fichiers strings chacune), script de vérification des placeholders/pluriels.
- **Commentaires de code remarquables** : presque chaque décision est justifiée par le bug terrain qui l'a motivée. C'est la documentation d'architecture de fait.
- **Aucun secret codé en dur trouvé** (recherche de motifs), clés IA en header jamais en URL, cleartext refusé par défaut, FileProvider propre, R8 + shrink en release, ABI ARM seulement.

## Problèmes

### Critique

1. **Boucles de session qui meurent définitivement sur exception non-IO.** `PhoneLink.runSession` (`PhoneLink.kt:803-832`) ne rattrape que `IOException` : une RuntimeException de `receive()` tue la boucle de reconnexion jusqu'au redémarrage du process. Même pattern : `VehicleMonitor.pollWhileConnected` (poll sans try/catch), `UsbCan.read/readGsUsb` (état figé sur `RECEIVING`). Sur un autoradio qui ne redémarre pas le process pendant des jours, c'est le bug terrain le plus probable.
2. **Données véhicule falsifiables par n'importe quelle app.** Broadcasts `RECEIVER_EXPORTED` non authentifiés : `CarBox.kt:185` (portes, marche arrière, vitesse, radar, angle volant), `DeepObdSource.kt:250`, `unit/HcnAdapter.kt`, `MtcAdapter.kt`, `NwdBus.kt`, `PlainAdapters.kt`. Idem `McuReader.tail()` qui lit `logcat -s mcu_services` : toute app peut écrire ce tag. Impossible d'authentifier un broadcast implicite, mais ces sources devraient être en qualité dégradée/rang bas dans le `VehicleBus`, surtout pour les alertes (portes, marche arrière).
3. **« Jamais d'émission sur le CAN » contournable.** `Slcan.kt` compte comme OK toute ligne non-trame terminée par CR ; dans `UsbCan.openListenOnly`, une trame résiduelle après le drain peut valider le mode silencieux `M1` à tort, puis `O` ouvre le canal avec ACK. La promesse centrale de l'écoute CAN repose sur un comptage ambigu.
4. **Composable-dieu** : `AutomotiveDashboard()` (`AutomotiveDashboard.kt`, 137 Ko) fait ~2 360 lignes d'une traite (38 `mutableStateOf`, 50 `LaunchedEffect`, 93 `remember`). Fragilité n°1 de l'UI, recomposition difficile à raisonner.
5. **Aucun test UI/instrumenté** : pas d'`androidTest`, ni Compose UI Test, ni screenshot tests, `testTag` : 0. Les 24 skins, les réglages (102 Ko), la grille et le drag/resize ne sont vérifiés que manuellement sur l'autoradio, alors que la valeur du produit est visuelle et multi-résolutions.

### Majeur

**Sécurité**
- `api_keys.xml` (clés Tankerkönig/Mapbox, `ApiKeys.kt`) absent des exclusions de `backup_rules.xml`/`data_extraction_rules.xml`, alors que `ai_prefs.xml` y est et que `SetupBackup.kt` exclut explicitement ces clés de l'export USB. Correctif trivial, mais le modèle denylist fera fuir la prochaine pref sensible par défaut.
- Chaîne token GitHub → agent Claude écrivain : token en clair dans `ai_prefs` sur l'autoradio ; `.github/workflows/car-report.yml` fait tourner `claude-code-action@v1` avec `contents/pull-requests/issues: write` sur issue du propriétaire, et le push de branche déclenche une pré-release signée. Le garde-fou propriétaire est bon, mais un token fuité = injection de prompt vers un agent écrivain. Token fine-grained issues-only + expiration, épinglage SHA.
- Surface privilégiée très large en flavor github (`INJECT_EVENTS`, `INTERNAL_SYSTEM_WINDOW`, `WRITE_SECURE_SETTINGS`, `READ_LOGS`… via PMPatch3/priv-app) : cohérent avec le produit, mais toute faille de parsing (OBD/CAN/BT/réseau) a un impact maximal. La whitelist priv-app de `PrivApp.kt` ne liste que 3 permissions alors que le commentaire dit « toutes » : risque bootloop/refus silencieux sur ROM qui enforce.
- Actions `actions/checkout@v4` etc. sur tag mobile dans les mêmes jobs que les actions épinglées par SHA, y compris le job signé et `car-report`.

**Couche véhicule**
- `ObdParser.dataBytes` concatène toutes les lignes en ne gardant que l'hexadécimal : `NO DATA` → `DAA`, un en-tête `410D` peut naître à cheval sur deux messages. `parseVoltage` prend le premier nombre (`ELM327 v1.5` → 327 V) sans borne de plausibilité ; idem valeurs DeepObd non bornées.
- `initializeAdapter` accepte n'importe quelle réponse non nulle (y compris `?`) comme succès, sans validation `OK` ni état AT explicite restauré.
- `sendCommand` : réponse non bornée, recherche `>` en O(n) par chunk (quadratique), drain `available()` sans deadline (flood = blocage définitif du mutex OBD), EOF non traité comme perte de lien.
- `queryAll` concatène header/request sans validation : injection AT possible depuis une entrée UI/importée (ex. `04` effacement codes). Valider `^[0-9A-F]+$`.
- Concurrence : `disconnect()` sans `commandMutex`, `closeQuietly()` sans garde de génération (peut fermer le nouveau lien), course watchdog dans `tryConnect`, `PhoneObd.RelayInput` tampon non borné O(n²) et `close()` d'un ancien relais qui tue le courant, `DeepObdSource` qui écrase l'état CONNECTED de l'adaptateur, races `SourceLiveness`/`CarBox.putState`, `McuReader` qui décale les indices d'octets en supprimant les tokens invalides.
- `VehicleBus.put` ne valide rien : NaN/Infinity acceptés (un NaN empoisonne `lastCounter`), `atMs` futur = valeur immortelle, `maxHz=0` = division par zéro.
- Backoff réimplémenté dans chaque boucle sans jitter, alors que `Backoff.kt` testé existe ; `probePending` re-dialle toutes les 2 s indéfiniment ; offre d'appairage sans expiration.

**Architecture/UI**
- Pas de MVVM ni DI (0 ViewModel/Hilt/Koin) : ~40 singletons démarrés en séquence dans `MainActivity.startInTurn`, bus d'événements en `MutableStateFlow` statiques, `getSharedPreferences` dans 116 fichiers. Chaque feature = un singleton de plus.
- Package plat : 392 fichiers, 34 > 50 Ko, 92 > 30 Ko. Même pattern dans `companion/` (MainActivity 80 Ko) et `display/` (Painter 97 Ko).
- Duplication des skins : 63 fichiers `*Skin*.kt` ≈ 2,55 Mo (32 % du package), 24 skins réimplémentent les mêmes 7 tuiles ; `SkinKit.kt` mutualise les valeurs mais pas la logique d'état. Un correctif de tuile = jusqu'à 24 ports.
- Recomposition : `DashColors` global lu partout, le fondu jour/nuit invalide tout l'écran à chaque frame ; écritures d'état pendant la composition ; `collectAsState` partout, `collectAsStateWithLifecycle` : 0.
- Pas de mesure de couverture (JaCoCo/Kover) ; `check_translations.py` non lancé en CI.

### Mineur

- `BootReceiver` exporté sur actions vendor non protégées : déclencheur non authentifié vers du code privilégié (impact limité).
- Shell en chaînes brutes (`su -c`), aucun helper de quoting : sûr aujourd'hui (entiers/constantes), injection root au premier appelant qui interpolera un SSID/nom Bluetooth.
- `BLUETOOTH`/`BLUETOOTH_ADMIN` legacy sans `maxSdkVersion` ; clés en clair au repos (assumé, mais le token GitHub mériterait Keystore/scope minimal) ; URL OpenAI-compatible non validée (protection cleartext implicite) ; clé Tankerkönig en query string (imposé par le service, ne jamais logger).
- i18n : `CONTRIBUTING.md` annonce 9 langues au lieu de 12 ; séparateur de milliers codé en dur.
- Accessibilité conduite bonne (plancher 12 dp, contraste 4.5:1) mais `fixedSp()` annule la taille de police système, cibles tactiles ≥ 48 dp non garanties, aucun test a11y.
- Docs sédimentaires : 4 reviews datées + `road-watch.md` 148 Ko sans index ; `CLAUDE.md` annonce `GLOSSARY.md` et `docs/adr/` absents ; layout de `CONTRIBUTING.md` dépassé.
- Dépendances : Compose BOM 2024.12.01 (Compose 1.7) et coroutines 1.8.1 en retard sur Kotlin 2.1/AGP 8.13 ; MapLibre Navigation en `5.0.0-pre8` (pré-release) ; pas de version catalog (`libs.versions.toml`) alors que les versions sont dispersées dans les `build.gradle.kts` des modules ; jitpack pour usb-serial (bien scopé par `includeGroup`).
- Issues ouvertes à traiter : #232 (widgets sans `updateAppWidgetOptions`, fix fourni dans l'issue), #233 (carte claire dark mode, cause identifiée), #231 (portes HCN via logcat CanService, données de testeur fournies), #181/#180 compatibilité, #194/#177 Mapbox (à arbitrer vs MapLibre gratuit sans token), #179 ADAS, #93 skin i-Connect.

## Suggestions priorisées

1. **Contenir les exceptions des boucles** (PhoneLink, VehicleMonitor, UsbCan) : try/catch large + relance avec backoff, jamais de mort silencieuse. Ajouter un watchdog de liveness des boucles critiques.
2. **Durcir l'OK SLCAN** avant ouverture non silencieuse (n'accepter l'OK que sans octet non sollicité, ou vérifier par statut).
3. **Baisser la confiance des sources non authentifiées** (broadcast/log) dans le VehicleBus : qualité dégradée, jamais seules pour une alerte sécurité.
4. **Quick wins sécurité** : exclure `api_keys.xml` du backup + test de cohérence ; token GitHub fine-grained issues-only ; épingler toutes les Actions par SHA ; `maxSdkVersion` Bluetooth legacy ; compléter la whitelist priv-app.
5. **Borner et valider le chemin OBD** : `sendCommand` (taille, deadline de drain, EOF), `queryAll` (regex hex), bornes de plausibilité à la publication sur le bus (NaN, tensions, vitesses), parsing par message dans `dataBytes`.
6. **Filet UI** : screenshot tests par skin × orientation (Roborazzi/Paparazzi) avant tout refactoring ; puis extraire `AutomotiveDashboard` par panneaux en suivant le modèle `DashboardUiState`.
7. **Mutualiser les skins** : logique d'état des tuiles dans `SkinKit`, les skins ne gardent que le dessin ; sinon chaque nouveau skin augmente le coût de maintenance.
8. **Hygiène** : version catalog + montée Compose BOM/coroutines ; `check_translations.py` et couverture en CI ; index docs + ADR ou correction de `CLAUDE.md`/`CONTRIBUTING.md` ; helper `shellQuote()`.

## Limites de cette review

Lecture seule via l'API GitHub, sans clone, sans build, sans exécution sur autoradio ni émulateur : pas de vérification runtime, pas de lint/tests relancés, pas d'analyse de l'historique Git (secrets anciens, gitleaks recommandé), pas de revue ligne à ligne des 394 fichiers (fichiers critiques lus en entier, gros fichiers UI échantillonnés). Les compteurs transverses viennent de la recherche de code GitHub. Le wiki (hors repo) n'a pas été relu.
