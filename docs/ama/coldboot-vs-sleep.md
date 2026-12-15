# Dashwheel — pourquoi le head unit cold-boot au lieu de dormir

Investigation du 15/12/2026, lecture seule du repo `deviloufr-ai/Dashwheel`
(commit `f4db6fd` + docs). Faits vérifiés dans le code et hypothèses sont
distingués. Aucune issue GitHub ouverte ou fermée ne parle de sleep/cold boot
(vérifié sur les titres, 15/12).

## Le mécanisme, d'abord

Sur ces unités (FYT/QF UIS7862 et cousins), « sleep » n'est pas le suspend
Android classique : à l'ACC off, le MCU coupe l'écran et l'audio, le firmware
force-stop les apps non whitelistées, puis l'unité attend quelques minutes
avant le deep sleep (RAM alimentée, reprise instantanée). Deux façons de
finir en cold boot au démarrage suivant :

1. **Le sleep n'a jamais eu lieu** : quelque chose tient l'unité éveillée
   (wakelock, GPS, écran, CPU/réseau actif). Le MCU voit une consommation
   anormale (~0,5–0,8 A au lieu de 0,01–0,05 A) et, au bout d'environ
   20 minutes, coupe tout pour protéger la batterie → cold boot
   (retour d'expérience XDA, Mekede M6 Pro / FYT).
2. **Le sleep a eu lieu mais a expiré** : durée max de deep sleep (souvent
   1 à 4 jours selon firmware) ou tension batterie sous le seuil → le MCU
   éteint complètement → cold boot. C'est un comportement voulu, pas un bug.

Donc la première question discriminante : **au bout de combien de temps
d'arrêt** le cold boot arrive-t-il ? Quelques dizaines de minutes = cas 1
(quelque chose tient l'unité). Uniquement après 1–3 jours = cas 2 (normal,
ou batterie faible).

## Ce que Dashwheel fait déjà (vérifié dans le code)

Le problème est connu et déjà traité, suite à des rapports testeurs du
2026-12-07 (« lost deep sleeps ») :

- **GPS** : `LocationFeed.setParked(true)` coupe les updates GPS 1 Hz et
  réseau à l'ACC off (`LiveFeeds.kt:197-214`, commentaire explicite : un GPS
  à 1 fix/s toute la nuit gardait l'unité éveillée jusqu'à ce que le firmware
  abandonne le deep sleep). Appelé depuis `CarPower.setIgnition()`
  (`CarPower.kt:60-66`).
- **Écran** : `FLAG_KEEP_SCREEN_ON` retiré dès que l'ignition passe à false,
  et plus de `turnScreenOn` (`MainActivity.kt:165-174`, même commentaire
  testeurs 2026-12-07).
- **OBD** : déconnexion propre à l'ACC off (`CarPower.kt:259`), micro/Gemini
  coupé (`CarPower.kt:250-251`), état sauvegardé avant kill éventuel.
- **Aucun WakeLock** dans tout le repo (recherche `WakeLock` /
  `PARTIAL_WAKE_LOCK` : 0 résultat), aucun foreground service dans l'app
  head unit (seul le companion téléphone en a un), pas d'`AlarmManager`,
  pas de `WorkManager`. La permission `WAKE_LOCK` est déclarée
  (`AndroidManifest.xml:37`) mais ne sert qu'au WifiLock ci-dessous.
- **Diagnostic intégré** : `CarPower.noteBoot()` détecte un boot complet
  après un switch-off, le logue (« deep sleep lost », avec `sys.boot.reason`
  et uptime) et garde les 10 derniers (`CarPower.kt:118-158`) ;
  `noteWhatKeepsAwake()` note à 1/3/10/30/60 min après l'ACC off ce qui
  tient encore l'unité (`dumpsys power`, wakelocks kernel, état des écrans)
  si le process vit encore (`CarPower.kt:264-285`, édition github +
  shell « unattended » uniquement).

## Causes probables, classées

### 1. L'ignition n'est pas détectée → GPS et écran restent actifs (hypothèse forte, code vérifié)

Tout le dispositif ci-dessus dépend d'un signal d'ignition fiable :

- Si la famille de firmware n'est pas reconnue ou n'a pas de source
  d'ignition, `CarPower.start()` retourne sans rien brancher
  (`CarPower.kt:86-95`) et l'ignition reste `null`.
- Ignition `null` = GPS **maintenu** (« only a car known off stops it »,
  `CarPower.kt:65`) et `FLAG_KEEP_SCREEN_ON` **maintenu**
  (`MainActivity.kt:171-172` : seul `false` retire le flag).
- Même avec une source, un broadcast ACC off manqué (app tuée puis relancée
  pendant l'arrêt, famille mal détectée, ACC_OFF non confirmé sur certaines
  familles — Topway par ex., cf. `docs/unit-platforms.md`) laisse GPS 1 Hz +
  écran allumé : exactement le scénario testeurs du 07/12.

C'est le suspect n°1 si l'unité d'Alex n'est pas la QF K706 d'origine, ou si
la détection de famille a régressé.

### 2. Dashwheel whitelistée = elle survit au sleep, et ses boucles tiennent l'unité (hypothèse)

Paradoxe connu : une app sur la sleep whitelist n'est pas force-stoppée,
donc tout ce qu'elle fait tourner continue pendant l'arrêt. Cas documenté
sur Junsun : ajouter un launcher à `qb_list.xml` empêchait le sleep ;
`cmd appops set <pkg> WAKE_LOCK ignore` réglait le problème (XDA).
Dans Dashwheel, ce qui peut continuer ACC off si le process survit :

- **DisplayLink** : WifiLock `WIFI_MODE_FULL_LOW_LATENCY` acquis pendant le
  streaming (`DisplayLink.kt:667-685`), relâché seulement via
  `holdWifi(false)`. Si une session second écran reste « connectée » à
  l'arrêt, le Wi-Fi ne dort jamais.
- **PhoneLink** : boucle de redial/keepalive vers le téléphone (à vérifier
  si elle s'arrête à l'ACC off — non confirmé dans cette investigation).
- **ClusterPresentation** : `FLAG_KEEP_SCREEN_ON` inconditionnel sur
  l'écran cluster (`ClusterPresentation.kt:47-51`), sans le garde-fou
  ignition de MainActivity.
- **ResourceWatch** : timer 30 min (`ResourceWatch.kt:39-56`) — bénin seul,
  mais prouve que le process vit ; chaque réveil peut en entraîner d'autres.
- Services système liant l'app : accessibility service et notification
  listener déclarés au manifest (`AndroidManifest.xml:266-290`), overlay,
  USB (TPMS/OBD) : chacun peut générer des réveils.

### 3. Réglages firmware (à vérifier, pas du code)

- Sleep/dormancy désactivé dans les factory settings (code 3368 sur
  FYT/UIS7862) → extinction complète à chaque arrêt, cold boot systématique.
- ACC off delay / power-off delay mal réglé (trop court ne change pas le
  sleep, mais « instant power off » peut court-circuiter l'entrée en sleep
  sur certains firmwares).
- Quick Boot activé sur Reglink : le « fast boot » masque ou remplace le
  sleep (`docs/unit-platforms.md:15`).
- Sur HCN/Junsun UIS8581A, un testeur a une unité qui s'éteint à chaque
  arrêt au lieu de dormir, firmware en cause (`docs/unit-platforms.md:18`).

### 4. Électrique : batterie, câblage, CAN box (hypothèse classique)

- Batterie fatiguée : la tension chute pendant le sleep, le MCU coupe →
  cold boot après quelques heures ; changer la batterie a fait passer un
  testeur FYT de quelques heures à 1–2 jours de sleep (XDA).
- Fils B+ (permanent) et ACC inversés, ou CAN box qui coupe le B+ : l'unité
  perd son alimentation de veille, cold boot à chaque fois, parfois horloge
  remise à zéro.
- Seuil de tension bas réglé trop haut dans les factory settings.

### 5. Crash / watchdog au réveil (peu probable)

Un crash Dashwheel ne reboot pas l'unité. Un reboot complet suppose le MCU
ou le kernel. À écarter sauf si `sys.boot.reason` (déjà logué par
`noteBoot`) dit autre chose que power/watchdog, ou si le cold boot arrive
aussi après un arrêt très court (quelques minutes), ce qui pointerait
plutôt vers le cas 3/4.

## Tests de diagnostic sur l'unité, dans l'ordre

1. **Lire le diagnostic déjà intégré** : rapport Dashwheel / DebugLog,
   lignes « deep sleep lost », « app start, boot …, boot reason … »,
   « still awake N min after off: … » (ces dernières disent exactement
   quel wakelock/écran tenait l'unité). Settings → System → Head unit :
   famille détectée et source d'ignition.
2. **Chronométrer** : cold boot après 20 min, 2 h, 1 nuit, 3 jours ?
   (distingue cas 1 vs cas 2 ci-dessus).
3. **A/B launcher** : remettre le launcher d'origine par défaut (ou
   force-stop Dashwheel) un soir, voir si l'unité dort. Si oui, c'est
   Dashwheel ou sa whitelist ; si non, firmware/électrique.
4. **A/B whitelist** : retirer Dashwheel de la sleep whitelist une nuit.
   Si le sleep revient, une boucle de l'app tient l'unité (cause 2).
5. **adb, ACC off, écran noir, attendre 10 min** :
   - `adb shell dumpsys power | grep -E 'mWakefulness|WAKE_LOCK'`
   - `adb shell dumpsys batterystats --charged` (wakelocks par app)
   - `adb shell cat /sys/power/wake_lock`
   - `adb shell getprop sys.qf.is.acc.on` (QF) ou l'équivalent famille
   - Test rapide sans code : `adb shell cmd appops set com.openauto.dash WAKE_LOCK ignore`
     puis une nuit d'observation (réversible : `... WAKE_LOCK allow`).
6. **Consommation** : pince ampèremétrique ou mesure au fusible, 30–60 min
   après verrouillage : ~0,01–0,05 A = deep sleep OK ; 0,3 A+ = quelque
   chose tient l'unité.
7. **Factory settings** : sleep/dormancy activé, ACC delay, seuil tension.
8. **Multimètre** : B+ permanent présent contact coupé, ACC qui tombe bien
   à 0, tension batterie au repos le matin.

## Solutions

### Côté app (pour Claude, par priorité)

1. **Fail-safe ignition inconnue** : si l'ignition est `null` mais que
   l'écran s'éteint (`ACTION_SCREEN_OFF`) ou que l'app passe en arrière-plan
   durablement, traiter comme garé après un délai (GPS coupé,
   `KEEP_SCREEN_ON` retiré) ; revenir au premier `SCREEN_ON`/fix. C'est le
   trou principal du dispositif actuel.
2. **ClusterPresentation** : appliquer le même garde-fou ignition que
   MainActivity au `FLAG_KEEP_SCREEN_ON`.
3. **ACC off = tout couper** : vérifier/ajouter l'arrêt explicite de
   PhoneLink (redial), DisplayLink (`holdWifi(false)` + arrêt des probes),
   et des boucles de polling USB/BT dans `CarPower.switchedOff()`, comme
   déjà fait pour OBD/Gemini/GPS.
4. **Retirer la permission `WAKE_LOCK`** si le WifiLock peut s'en passer,
   ou la garder mais documenter le test `appops` dans le rapport unité.
5. **Remonter le diagnostic** : afficher les « deep sleep lost » et la
   dernière ligne « still awake » dans Settings → Head unit, pour que
   l'utilisateur voie la cause sans fouiller le log.

### Côté réglages / installation

- Factory settings : sleep/dormancy ON, ACC delay 30 s–3 min, seuil de
  tension bas raisonnable, Quick Boot OFF sur Reglink.
- Vérifier B+/ACC au multimètre, état batterie.
- Ne whitelist Dashwheel que si le sleep survit avec elle (test 4) ;
  sinon accepter le force-stop (Dashwheel gère déjà le redémarrage à
  l'ignition on, `CarPower.kt:110-116`).

## Sources

- Code Dashwheel : `CarPower.kt`, `MainActivity.kt`, `LiveFeeds.kt`,
  `DisplayLink.kt`, `ClusterPresentation.kt`, `BootReceiver.kt`,
  `unitproto/.../VendorBroadcasts.kt`, `docs/unit-platforms.md`.
- XDA, Mekede M6 Pro sleep mode (MCU coupe après ~20 min si consommation
  anormale ; batterie) : https://xdaforums.com/t/mekede-m6-pro-sleep-mode.4614337/
- XDA, FYT UIS7862 Q&A (cold boot après 3–4 jours normal ; ACC/B+ inversés) :
  https://xdaforums.com/t/general-fyt-based-spreadtrum-uis7862-s-unisoc-ums512-uis8581a-sc9863-q-a-mods-tips-firmware.4396339/page-163
- XDA, Junsun V1 sleep/fastboot (launcher whitelisté empêche le sleep,
  `appops WAKE_LOCK ignore`) : https://xdaforums.com/t/sleep-mode-fastboot-on-junsun-v1.4277959/
- HeadUnit Revived auto-start guide (force-stop, whitelists par famille) :
  https://gist.github.com/andrecuellar/3c39b4f1bdc03a5c4e97336217f13c38

## Infos à demander à Alex pour trancher

1. Modèle exact de l'unité et famille détectée dans Settings → Head unit
   (QF K706 ? FYT ? autre), version Dashwheel (le fix GPS/écran date du
   07/12, est-elle à jour ?).
2. Cold boot après combien de temps d'arrêt, et systématique ou aléatoire ?
3. Dashwheel est-elle sur la sleep whitelist de l'unité ? Launcher par
   défaut ?
4. Second écran (DisplayLink) ou PhoneLink utilisés ?
5. Le sleep marchait-il avant Dashwheel / avec le launcher d'origine ?
6. Lignes « deep sleep lost » / « still awake » du rapport Dashwheel.
