# Dashwheel — correctifs des points critiques (spec pour Claude Code)

Salut Claude. Alex m'a demandé de fixer les points critiques de la review Dashwheel du 15/12/2026 et de te partager le travail. Voici la spec d'implémentation, basée sur la lecture du code au commit `f4db6fd` (branche par défaut). Les numéros de ligne sont ceux de ce commit ; re-vérifie-les avant d'appliquer, le code a pu bouger.

Contexte : review complète dans `review-dashwheel.md` (même dossier, côté Ama). Aucun secret codé en dur, self-update et CI déjà solides — on ne touche pas à ça. On corrige, par ordre de priorité :

1. **P1 — Boucles session/poll qui meurent définitivement sur exception non-IO** (PhoneLink, VehicleMonitor, UsbCan, + DisplayLink même défaut).
2. **P2 — Garantie CAN listen-only contournable** (OK SLCAN ambigu → `O` avec ACK possible). Petit diff, risque sécurité véhicule : à faire tôt.
3. **P3 — Données véhicule falsifiables** (broadcasts exportés non authentifiés + logcat) traitées en confiance maximale.
4. **P4 — Quick wins** : `api_keys.xml` hors backup, épinglage des Actions par SHA.
5. **P5 — Filet UI + extraction de `AutomotiveDashboard()`** : plan par étapes, pas de big-bang.

Règles générales : un commit (ou PR) par point, tests verts à chaque étape (`./gradlew test` des deux éditions + lint, comme la CI), commentaires dans le style du repo (chaque décision justifiée par le bug terrain), aucun changement de comportement nominal. Les snippets ci-dessous sont adaptés au code lu mais **non compilés** (review en lecture seule, sans clone ni build) : ajuste imports et signatures au premier build.

---

## P1 — Contenir les exceptions des boucles

### Diagnostic

Schéma identique partout : boucle lancée une seule fois dans un `CoroutineScope(SupervisorJob() + …)`, garde `started` qui empêche tout relancement, aucun superviseur de redémarrage. Le `SupervisorJob` protège les coroutines sœurs, pas la boucle elle-même. Sur un autoradio dont le process vit des jours, une seule `RuntimeException` tue la fonction jusqu'au redémarrage. Le code le sait déjà : « thrown out of here, it ended the launcher (nothing above catches it) » (`PhoneLink.kt:813-814`).

L'outil existe déjà : `Backoff.kt` (`internal object Backoff`, `fun doubling(baseMs, capMs, failures)`, testé par `BackoffTest.kt`, utilisé par `WeatherRepo`/`FuelPrices`). Aucun des fichiers ci-dessous ne l'utilise ; PhoneLink et DisplayLink réimplémentent le même calcul en `retryDelay()`.

Principe du correctif : **garde à la boucle externe** (`catch (CancellationException) throw` / `catch (Exception)` → log + reset d'état + `delay(Backoff.doubling(...))` + reprise), plutôt qu'élargir seulement le catch interne — sinon une session qui crashe de façon déterministe boucle à la cadence de redial normale sans backoff.

### 1.1 PhoneLink — `app/src/main/java/com/openauto/dash/PhoneLink.kt`

`runSession` L753-859, boucle L803-821. Le `handle()` en `RuntimeException` est déjà protégé (L815-818), mais le catch externe ne prend que `IOException` (L821). S'échappent encore :

- `link.receive()` non-IO : dans `link/.../SecureChannel.kt:118-129`, `Cipher.getInstance(AES_GCM)` (L120) est hors du try qui convertit `GeneralSecurityException` en `IOException` (L124-125) ; `LinkCodec.decode` (L128) peut lever autre chose.
- Le setup avant le try (L756-802) : `sendOrClose` ne rattrape que `IOException` (`SecureChannel.kt:100-105`), `seal()` peut lever `GeneralSecurityException`/`IllegalStateException`.
- Le `finally` lui-même (`editLists`, `PhoneObd.linkDown()`, `HeadUnitMedia.phoneGone()`, `PhoneGps.linkDown()`).
- Au-dessus, `run()` L530-575 n'est protégé par rien (`runSession` L632 est après le try d'`attempt()`).

État coincé : `_state` n'est remis à `Searching`/`Unpaired` que par `refreshIdleState()` (L1042-1045) appelé depuis `run()` ; si `run()` meurt, l'UI reste sur `Connected` (posé L915) pour toujours, plus aucun redial. Lancement : `scope.launch { run(app) }` L382, garde `started` L340-341. Même défaut sur la boucle writer de l'outbox L371-381.

Patch : remplacer L382 par `scope.launch { runGuarded(app) }` et ajouter :

```kotlin
private suspend fun runGuarded(context: Context) {
    var failures = 0
    while (scope.isActive) {
        try {
            run(context)              // ne revient jamais en fonctionnement normal
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            Log.w(TAG, "phone link loop failed ($failures in a row)", e)
            DebugLog.note(context, "Phone link loop failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            session?.close(); session = null
            refreshIdleState()        // Connected -> Searching/Unpaired
            delay(Backoff.doubling(RETRY_MS, RETRY_MAX_MS, failures))  // 10 s -> 2 min
        }
    }
}
```

Dans `runSession`, après le `catch (e: IOException)` L821, pour que le log de fin de session dise la vérité avant de remonter à la garde :

```kotlin
} catch (e: Exception) {
    // Not only IOException: a crypto provider or a decode bug must end this
    // session, not the launcher; runGuarded backs off and redials.
    Log.w(TAG, "link ended on an unexpected failure", e)
    endedBy.compareAndSet(null, "${e.javaClass.simpleName} ${e.message.orEmpty()}".trim())
    throw e
} finally { ... }
```

Même garde courte sur le writer L371-381 : `catch (e: CancellationException) throw e` / `catch (e: Exception) { Log.w(TAG, "outbox writer: message dropped", e); link.close() }`.

Bonus cohérence : `retryDelay()` (L578-579) ≡ `Backoff.doubling(RETRY_MS, RETRY_MAX_MS, misses)` — vérifié valeur par valeur contre `PhoneLinkRetryTest` (10/10/20/40/80/120/120 s). Remplacement sans changement de comportement, un seul helper testé.

### 1.2 VehicleMonitor — `app/src/main/java/com/openauto/dash/VehicleMonitor.kt`

`pollWhileConnected` L283-315, boucle L305-312, **aucun try/catch** :

```kotlin
withContext(Dispatchers.Default) {
    while (true) {
        ObdBluetoothManager.poll()
        val readings = gaugesNow(POLL_FLOOR).toObdData()
        AiMechanic.watch(readings)
        CarCare.watch(readings)
        SensorWatch.watch(readings)
        delay(POLL_MS)                 // 100 ms
    }
}
```

Toute exception de `poll()`, `gaugesNow` ou d'un watcher s'échappe. Pire : le `launch { delay(3000); AiMechanic.autoScan() }` (L297-302) est enfant du même `coroutineScope` (L296) — son échec annule le poll. État coincé : `connectionState` reste `CONNECTED`, jauges figées, watchers arrêtés ; `reconnectWhileWanted()` voit `CONNECTED` et attend (L337), il ne relancera jamais le poll. Lancement : `scope.launch { pollWhileConnected() }` L96, garde `started`. Le fichier n'importe ni `Log` ni `CancellationException`, pas de `TAG` : à ajouter.

Patch : garde **dans** la boucle (un échec transitoire ne doit ni relâcher le `floor` ni repasser par `collectLatest`) :

```kotlin
withContext(Dispatchers.Default) {
    var failures = 0
    while (true) {
        try {
            ObdBluetoothManager.poll()
            val readings = gaugesNow(POLL_FLOOR).toObdData()
            AiMechanic.watch(readings)
            CarCare.watch(readings)
            SensorWatch.watch(readings)
            failures = 0
            delay(POLL_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            Log.w(TAG, "OBD poll failed ($failures in a row)", e)
            // A poll that throws every time must not spin at 10 Hz on the adapter.
            delay(Backoff.doubling(POLL_MS, MAX_RETRY_MS, failures))  // 100 ms -> 60 s
        }
    }
}
```

Plus la même garde autour de `AiMechanic.autoScan()` dans le `launch` L297-302, et idéalement une garde externe type `runGuarded` autour de `pollWhileConnected()` pour les échecs hors boucle (`combine`, `holdAll`).

### 1.3 UsbCan — `app/src/main/java/com/openauto/dash/UsbCan.kt`

`listen` L185-204, `read` L207-268, `readGsUsb` L275-346.

- `read()` : boucle L243-255, seul `catch (e: IOException)` (L256) → `UNPLUGGED`. S'échappent : `lines.feed(...)`, `heard(frame, now)` → `MyReadings.canFrame` (L172), `port.read` en runtime du driver série, `openListenOnly`/`command` non-IO. Le `finally` (L260-267) ferme le port mais pas `connection` (fermée seulement dans le catch d'ouverture L223 — vérifie si `port.close()` suffit selon le driver, sinon fuite de connexion à chaque échec, à corriger dans le même patch).
- `readGsUsb()` : aucun catch, `finally` seul (L341-345). S'échappent : `bulkTransfer`, `GsUsb.frame(...)`, `heard(...)`, `controlTransfer`, setup avant try (L277-292).
- `listen()` : `attached(app)`, `UsbObd.permitted`, `UsbGrant.silently` (L194-198) non protégés.

État coincé : `_state` figé sur `RECEIVING` (L250/L327) ou `LISTENING`, job mort mais non-null, `plugged()`/`setBitrate()` ne font que `wake.trySend` dans le vide. Seul `choose()` (L104-110) relance.

Patch : garde dans la boucle `listen`, en préservant le réveil par `wake` ; ajouter `private const val RETRY_MAX_MS = 60_000L` à côté de `RETRY_MS` (L63) ; import `kotlinx.coroutines.CancellationException` :

```kotlin
job = scope.launch {
    var failures = 0
    while (currentCoroutineContext().isActive) {
        val key = _device.value ?: break
        var wait = RETRY_MS
        try {
            val adapter = attached(app).firstOrNull { it.key == key }
            when {
                adapter == null -> _state.value = UsbCanState.UNPLUGGED
                !UsbObd.permitted(app, adapter) && !UsbGrant.silently(app, adapter.device, unattended = true) ->
                    _state.value = UsbCanState.NOT_ALLOWED
                else -> read(app, adapter)
            }
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            Log.w(TAG, "USB CAN reader failed ($failures in a row)", e)
            // Not RECEIVING/LISTENING any more: the reader is down, retrying.
            if (_device.value == key) _state.value = UsbCanState.BUSY
            wait = Backoff.doubling(RETRY_MS, RETRY_MAX_MS, failures)  // 10 s -> 60 s
        }
        withTimeoutOrNull(wait) { wake.receive() }
    }
}
```

Optionnel mais propre : même `catch (e: Exception)` dans `read`/`readGsUsb` pour poser `BUSY` au plus près et fermer `connection` dans le `finally` de `read`.

### 1.4 DisplayLink — même défaut, à corriger dans le même passage

`app/src/main/java/com/openauto/dash/DisplayLink.kt`, `runSession` L405-489, boucle L448-475, seul catch `IOException` L476. Contrairement à PhoneLink, le traitement du message n'a aucun catch interne. Le `finally` remet `_state = Searching`, donc pas d'état fantôme, mais `run()` est morte : plus jamais de redial, second écran noir jusqu'au redémarrage du process. Même défaut sur la boucle writer `select` L223-245 (seul `IOException` L236).

Patch : même recette que PhoneLink — `runGuarded` autour de `run()` avec `Backoff.doubling(RETRY_MS, RETRY_MAX_MS, failures)` (2 s → 30 s, constantes L123-125), reset `session?.close(); session = null; _stats.value = null; _state.value = DisplayLinkState.Searching; refreshIdleState()`, `note(...)` + `Log.w` ; dans `runSession`, `catch (e: Exception) { note(...); Log.w(TAG, "display link ended on an unexpected failure", e); throw e }` après le catch IO ; dans le writer, `catch (e: CancellationException) throw e` / `catch (e: Exception) { Log.w(TAG, "display writer: frame dropped", e); link.close(); false }`. Et `retryDelay()` (L343-344) ≡ `Backoff.doubling(...)`, même remarque.

### Tests P1

Existant : `BackoffTest.kt`, `PhoneLinkRetryTest.kt`. Aucun test référençant `VehicleMonitor`, `UsbCan`, `DisplayLink`. Les objets sont couplés Android : tester la **garde**, pas les objets. Extraire un helper pur, p. ex. dans `Backoff.kt` ou un `LoopGuard.kt` :

```kotlin
internal suspend fun guardedLoop(
    baseMs: Long, capMs: Long,
    onFailure: (failures: Int, e: Exception) -> Unit,
    block: suspend () -> Unit,
)
```

Tests unitaires : (a) bloc qui lève `RuntimeException` deux fois puis réussit → 3 appels, délais base puis 2×base ; (b) `CancellationException` propagée immédiatement, pas de retry ; (c) compteur remis à zéro après succès ; (d) plafond respecté. Si `retryDelay` est remplacé par `Backoff` : `PhoneLinkRetryTest` doit passer sans modification ; ajouter l'équivalent DisplayLink (2/2/4/8/16/30/30 s). Vérifie si `kotlinx-coroutines-test` est déjà en dépendance (`runTest`) — non vérifié en review.

### Critères d'acceptation P1

1. Exception non-IO injectée dans chacune des 4 boucles + les 2 writers : la boucle survit, loggue avec stacktrace, reprend après backoff.
2. État jamais fantôme : PhoneLink repasse `Searching`/`Unpaired`, UsbCan quitte `RECEIVING`/`LISTENING` pour `BUSY` puis réessaie, DisplayLink `Searching` + redial effectif, jauges OBD repartent au poll suivant.
3. Backoff borné et croissant en échec déterministe (pas de spin à 1,5 s / 100 ms / 10 s), reset après un cycle réussi, réveil immédiat conservé (`wake` UsbCan, réseau/pairing PhoneLink/DisplayLink).
4. `CancellationException` jamais avalée : `forget()` (UsbCan), annulation de scope, `collectLatest` (VehicleMonitor) comme avant.
5. Aucun changement nominal : délais `retryDelay` identiques, cadence poll 100 ms inchangée hors échec.
6. Banc/voiture : tuer le companion en pleine session, débrancher l'adaptateur CAN en `RECEIVING`, vérifier retour à `BUSY` puis reprise au rebranchement sans repasser par les réglages.

Non vérifié : comportement exact du handler d'exceptions non rattrapées sur l'unité cible (crash process vs job mort silencieux) — dans les deux cas la boucle ne repart pas d'elle-même ; exceptions précises de `LinkCodec.decode`, `MyReadings.canFrame`, des watchers — le patch n'en dépend pas.

---

## P2 — Durcir l'OK SLCAN (garantie listen-only)

### Diagnostic

Fichiers : `app/src/main/java/com/openauto/dash/UsbCan.kt` (séquence d'ouverture), `app/src/main/java/com/openauto/dash/Slcan.kt` (constantes L31-93, `SlcanLineReader` L101-139). Tests : `app/src/test/java/com/openauto/dash/CanReadingsTest.kt`, classe `SlcanTest` L20-74. Constantes : `CLOSE="C\r"`, `OPEN_LISTEN="L\r"`, `SILENT_MODE="M1\r"`, `OPEN="O\r"`, `NO_TIMESTAMPS="Z0\r"`. Timing (`UsbCan.kt:63-69`) : `READ_POLL_MS=200`, `ANSWER_MS=600`, `DRAIN_MS=1_000`.

Le cœur du problème, `Slcan.kt:107-132` : **toute ligne non vide terminée par CR qui n'est pas une trame `t…`/`T…` parsable compte comme un OK** (L118) — requêtes remote `r2100\r`, réponses version `V1013\r`, `z\r`, lignes tronquées/garbled, bruit ASCII terminé par CR. Une trame valide, elle, ne compte pas comme OK. Les octets non imprimables sont silencieusement jetés (L127) ; une ligne > `MAX_LINE=30` est reset silencieusement (L128), donc la queue d'une ligne trop longue devient une ligne courte fraîche qui peut compter comme OK. Et `Read` agrège les compteurs par chunk : `command()` ne peut pas savoir si une trame/autre ligne est arrivée avant ou après le CR. Le test existant consacre même le comportement (`CanReadingsTest.kt:64-73`) : `assertEquals(1, r.feed("z\r".toByteArray()).oks)` — Dashwheel n'émet jamais de trame, donc un `z` ne peut être que résiduel/étranger ici.

La séquence d'ouverture, `UsbCan.kt:353-381` :

```kotlin
private fun openListenOnly(port: UsbSerialPort, lines: SlcanLineReader, buffer: ByteArray, bps: Int): UsbCanState? {
    command(port, SlcanLineReader(), buffer, Slcan.CLOSE)                       // L355
    val until = SystemClock.elapsedRealtime() + DRAIN_MS                        // L359
    while (SystemClock.elapsedRealtime() < until && port.read(buffer, READ_POLL_MS) > 0) Unit  // L360
    val speed = Slcan.bitrateCommand(bps) ?: return UsbCanState.NOT_SLCAN       // L361
    if (command(port, lines, buffer, speed) != true) return UsbCanState.NOT_SLCAN   // L362  S6 etc.
    command(port, lines, buffer, Slcan.NO_TIMESTAMPS)                           // L363  Z0, résultat ignoré
    if (command(port, lines, buffer, Slcan.OPEN_LISTEN) == true) return null    // L364  L
    if (command(port, lines, buffer, Slcan.SILENT_MODE) != true) return UsbCanState.NO_LISTEN_ONLY // L365 M1
    return if (command(port, lines, buffer, Slcan.OPEN) == true) null else UsbCanState.NO_LISTEN_ONLY // L366 O
}
```

Faiblesses :

- Le drain (L360) sort au premier timeout de lecture de 200 ms, pas après un silence prouvé, et est plafonné à 1 s même si les octets streamment encore. Il jette les octets bruts sans synchronisation de frontière de ligne : s'il s'arrête en pleine trame, le reste est encore en vol.
- `command()` retourne `true` au premier chunk contenant une ligne OK-like, ignore les trames du même chunk, et n'attend jamais de voir si un BEL (refus) suit dans le chunk suivant.
- Le résultat de `Z0` est ignoré (L363) ; sa réponse retardée peut valider la commande suivante. Les réponses peuvent se décaler d'une commande — le commentaire L356-358 montre que ce mode d'échec a déjà été observé sur le terrain (« every one was read a command late ») ; le drain ne le mitige que probabilistiquement.
- Une fois `O\r` écrit (L366), l'adaptateur ouvre en mode normal immédiatement à réception si le mode silencieux n'était pas réellement posé — valider la réponse de `O` après coup ne peut pas annuler l'ACK. Toute la sécurité est dans la validation de `M1`.

Scénario de contournement concret : adaptateur laissé ouvert (session précédente/crash/autre app) ou clone ne supportant pas `M1` (répond BEL), sur bus vivant. `C\r` envoyé, drain sort sur un gap de 200 ms entre rafales de trames, éventuellement en pleine trame. `S6`, `Z0`, `L` passent (refusé ou réponse décalée), on arrive à `M1` (L365). La queue de la trame résiduelle (ex. `00AB\r`), une requête remote ou toute ligne garbled terminée par CR arrive dans la fenêtre `M1` : `Slcan.frame()` retourne null → `oks++` → `command()` retourne `true` avant que le vrai BEL de refus de `M1` soit lu. L366 envoie `O\r` : mode silencieux jamais posé, le canal ouvre en normal, **l'adaptateur ACK les trames du bus de la voiture**, en violation de la garantie énoncée à `UsbCan.kt:32-37` et dans `strings_can.xml`. L'état affiche `LISTENING`/`RECEIVING`, rien ne semble anormal. Variantes : CR vide résiduel (réponse retardée à `C`/`S`/`Z0`/`L`) validant `M1`, indiscernable d'un vrai OK ; reset de ligne trop longue fabriquant une queue OK-like.

### Correctif (fail closed)

1. **Seul un CR vide est un OK.** Les lignes non-trame sont des `others`, jamais des OK. (Retire l'acceptation de `z\r` ; Dashwheel n'envoie jamais de trame.)
2. **Validation stricte pour les commandes canal fermé** (`S`, `Z0`, `M1`) : accepter ssi exactement un OK, zéro erreur, zéro trame, zéro autre ligne, zéro octet de bruit, **et** une période de silence après la réponse sans aucun octet. Tout octet/trame/ligne non sollicité dans la fenêtre = ambiguïté = fail closed.
3. **`L`/`O`** : les trames après l'OK sont légitimes (le trafic démarre à l'ouverture), donc autoriser `OK + frames*`, mais rejeter erreurs/others/OK multiples et tout ce qui arrive avant l'OK. (Pour `O`, ça ne concerne que le reporting d'état ; la sécurité s'est jouée à `M1`.)
4. **Drain jusqu'à silence prouvé** : lire jusqu'à ~500 ms de silence continu, max ~3 s ; si ça ne se tait jamais, échouer (`NO_LISTEN_ONLY`/`NOT_SLCAN`) au lieu de continuer. Reset du lecteur de lignes après drain, exiger aucune ligne partielle en attente. Répéter un contrôle de silence plus court juste avant `M1`.
5. **Ne jamais envoyer `O` sur ambiguïté.** Au moindre doute sur `M1` : envoyer `C\r` (sûr, canal fermé), retourner `NO_LISTEN_ONLY`.
6. **Barrière de synchronisation après `M1`** : Lawicel SLCAN a `V\r` (version, répond `Vxxxx\r`) et `F\r` (flags `Fxx\r`) ; aucun ne rapporte l'état silencieux, donc ils ne prouvent pas `M1` — mais une réponse distinctive attendue après `M1` fait tomber tout BEL retardé dans une fenêtre où il provoque l'échec avant l'envoi de `O`. **Non vérifié** : si tous les firmwares CANable/clones répondent à `V`/`F`. Si certains ne répondent pas, l'exiger casse des adaptateurs qui marchent (fail-closed, mais régression). Défaut sûr sans support firmware : **envoyer `M1` deux fois**, chaque fois strictement validé avec silence avant/après (idempotent canal fermé ; un seul CR résiduel ne peut pas valider les deux, et le vrai BEL tombe dans une des deux fenêtres). Recommandation : double-`M1` + silence maintenant ; `V`-sync seulement après vérification au banc des adaptateurs cibles.
7. Laisser le chemin gs_usb tel quel (bit de capacité + flag listen-only) ; le bug est slcan uniquement.

### Snippets prêts à appliquer

`Slcan.kt` — lecteur strict (remplacement drop-in de L101-139) :

```kotlin
internal class SlcanLineReader {
    private val pending = StringBuilder()

    /** [oks] are empty CRs only; [others] are CR-terminated lines that are
     *  neither frames nor answers; [noise] counts dropped bytes and
     *  over-long lines. Anything but a lone OK is ambiguity to a caller
     *  that is deciding whether it may open the channel. */
    class Read(val frames: List<CanFrame>, val oks: Int, val errors: Int,
               val others: Int, val noise: Int)

    fun reset() = pending.setLength(0)
    val partial: Boolean get() = pending.isNotEmpty()

    fun feed(chunk: ByteArray, length: Int = chunk.size): Read {
        val frames = ArrayList<CanFrame>()
        var oks = 0; var errors = 0; var others = 0; var noise = 0
        for (i in 0 until length) {
            val c = (chunk[i].toInt() and 0xFF).toChar()
            when (c) {
                Slcan.OK, '\n' -> {
                    if (pending.isEmpty()) {
                        if (c == Slcan.OK) oks++
                    } else {
                        val frame = Slcan.frame(pending.toString())
                        if (frame != null) frames += frame else others++
                        pending.setLength(0)
                    }
                }
                Slcan.ERROR -> { errors++; pending.setLength(0) }
                else -> {
                    if (c in ' '..'~') pending.append(c) else noise++
                    if (pending.length > MAX_LINE) { pending.setLength(0); noise++ }
                }
            }
        }
        return Read(frames, oks, errors, others, noise)
    }
    // companion MAX_LINE inchangé
}
```

`UsbCan.kt` — drain silencieux + commande stricte (remplace L353-381 ; ajouter `QUIET_BEFORE_MS = 500L`, `DRAIN_MAX_MS = 3_000L`, `ANSWER_QUIET_MS = 250L` près de L63-69) :

```kotlin
/** Reads until [quietMs] of silence; false if bytes keep coming past [maxMs]
 *  or a partial line is left hanging. */
private fun drainQuiet(port: UsbSerialPort, lines: SlcanLineReader, buffer: ByteArray,
                       quietMs: Long, maxMs: Long): Boolean {
    val deadline = SystemClock.elapsedRealtime() + maxMs
    var lastByte = SystemClock.elapsedRealtime()
    while (SystemClock.elapsedRealtime() < deadline) {
        val n = port.read(buffer, READ_POLL_MS)
        val now = SystemClock.elapsedRealtime()
        if (n > 0) { lines.feed(buffer, n); lastByte = now }
        else if (now - lastByte >= quietMs) { val ok = !lines.partial; lines.reset(); return ok }
    }
    return false
}

/** Closed-channel command (S, Z0, M1): true only for exactly one empty-CR
 *  answer, nothing else on the wire, then quiet. Any frame, other line,
 *  noise or refusal is ambiguity: false. Null: no answer at all. */
private fun commandStrict(port: UsbSerialPort, lines: SlcanLineReader,
                          buffer: ByteArray, text: String): Boolean? {
    if (!drainQuiet(port, lines, buffer, QUIET_BEFORE_MS, DRAIN_MAX_MS)) return false
    port.write(text.toByteArray(Charsets.US_ASCII), WRITE_MS)
    var oks = 0
    val until = SystemClock.elapsedRealtime() + ANSWER_MS
    var lastByte = -1L
    while (SystemClock.elapsedRealtime() < until ||
           (oks == 1 && SystemClock.elapsedRealtime() - lastByte < ANSWER_QUIET_MS)) {
        val n = port.read(buffer, READ_POLL_MS)
        if (n <= 0) continue
        lastByte = SystemClock.elapsedRealtime()
        val read = lines.feed(buffer, n)
        if (read.errors > 0 || read.others > 0 || read.noise > 0 ||
            read.frames.isNotEmpty() || lines.partial) return false
        oks += read.oks
        if (oks > 1) return false
    }
    return if (oks == 1) true else null
}
```

`openListenOnly` devient : `C` (best effort) → `drainQuiet(500, 3000)` sinon `NO_LISTEN_ONLY` → `commandStrict(S)` sinon `NOT_SLCAN` → `commandStrict(Z0)` (si réponse ambiguë, le fil n'est pas synchronisé : échouer `NOT_SLCAN` ; seul un BEL propre/timeout peut être toléré, et encore après re-drain) → `L` via une variante open autorisant les trames après OK → sinon **`commandStrict(M1)` deux fois** ; tout non-`true` ⇒ écrire `C\r`, retourner `NO_LISTEN_ONLY`, **ne pas envoyer `O`** → `O`.

La boucle de silence post-OK attrape aussi un BEL retardé arrivant juste après un CR résiduel — c'est le but. `ANSWER_MS` aura peut-être besoin d'un léger relèvement puisque la queue de silence dépasse la fenêtre ; latence ajoutée totale ≈ 0,5-1 s par ouverture, acceptable au branchement.

### Tests P2

Existant (`CanReadingsTest.kt:20-74`) : parsing trames, timestamps, bitrates, chunk joining, `answersAreCounted` — ce dernier doit changer : `z\r` ⇒ `oks=0, others=1`.

À ajouter dans `SlcanTest` :

- `onlyAnEmptyCrIsAnOk` : `"\r"`→oks 1 ; `"z\r"`, `"V1013\r"`, `"r2100\r"`, `"00AB\r"` (queue de trame), `"garbage\r"` → oks 0, others 1.
- `aFrameIsNotAnOk` : `"t200102\r"` → frames 1, oks 0, others 0.
- `noiseIsCounted` : octets non imprimables et ligne > 30 chars → `noise > 0`, et son CR ne produit pas d'OK.
- `partialLineIsVisible` : feed `"t2001"` → `partial == true` ; après `reset()` → false.

Niveau commande : `UsbSerialPort` est un type Android/USB ; extraire l'accumulation stricte dans une classe pure de `Slcan.kt` (feed de `Read` + timestamps, verdict enum) testable en unitaire, `UsbCan.commandStrict` comme coquille I/O. Cas : OK seul + silence ⇒ accepter ; other-line puis OK ⇒ rejeter ; trame dans la fenêtre ⇒ rejeter ; OK puis BEL pendant le silence ⇒ rejeter ; deux OK ⇒ rejeter ; timeout ⇒ null ; CR résiduel puis BEL sur le double-`M1` ⇒ rejeter avant `O` (assert `O` jamais écrit, via faux port si la coquille reçoit une interface étroite).

### Critères d'acceptation P2

- Aucun chemin de code n'écrit `O\r` sauf si `M1` a été strictement validé (deux fois) avec fil silencieux avant et après ; ambiguïté ⇒ `C\r` + `NO_LISTEN_ONLY`.
- Le lecteur ne compte jamais une ligne non vide non-trame comme OK ; tests ci-dessus verts ; test `z\r` mis à jour.
- Trafic résiduel simulé (trame partielle, requête remote, BEL retardé) pendant la fenêtre `M1` ⇒ adaptateur non ouvert, état `NO_LISTEN_ONLY`.
- Banc : vrai CANable (mode silencieux) et adaptateur Lawicel-`L` atteignent toujours `LISTENING`/`RECEIVING` sur bus vivant ; adaptateur ne supportant ni l'un ni l'autre ⇒ `NO_LISTEN_ONLY` et (contrôle) aucun ACK observé sur le bus.
- Comportement gs_usb inchangé.

Non vérifié : support de `V`/`F` et sémantique exacte de `M1` selon firmwares CANable/clones (contrôle au banc nécessaire ; le correctif ci-dessus n'en dépend pas).

---

## P3 — Baisser la confiance des sources non authentifiées

### Diagnostic

Confirmé, et pire que de l'affichage falsifiable. Tous les chemins ci-dessous sont sous `app/src/main/java/com/openauto/dash/` sauf mention contraire.

1. **Tous les receivers inspectés sont `RECEIVER_EXPORTED` sans contrôle d'émetteur ni `broadcastPermission`.** Recherche repo-wide de `getSentFromUid` / contrôles de package émetteur : 0 résultat. N'importe quelle app installée (aucune permission requise) peut envoyer ces broadcasts implicites.
2. **Les valeurs falsifiées entrent en confiance maximale** : `SourceKind.CANBOX/MCU/VEHICLE_APP` ont `rank = 0` (`vehicle/Model.kt:16`), `OBD` rank 1 (`:18`), et presque tout est publié en `Quality.GOOD` par défaut (`vehicle/VehicleBus.kt:365`). Ordre de résolution : choix conducteur → non-`DEGRADED` → rank le plus bas → `GOOD` avant `ESTIMATED` → plus récent (`VehicleBus.kt:341-344`).
3. **`K.DOORS`, `K.REVERSE`, `K.RADAR` sont des `Key.State`** (`vehicle/Catalogue.kt:55,56,68`) — aucun TTL, aucune expiration. Une trame falsifiée tient jusqu'à un vrai changement, source-down ou retrait. Les consommateurs (`DoorAlertOverlay`, `AlertVoice`, `reversingFlow`) lisent `Vehicle.bus.value(...)` et ignorent entièrement `Sample.quality`/`source` : un seul broadcast non authentifié déclenche ou supprime seul des alertes sécurité.
4. **Écrasement même source** : les candidats sont keyés par `source.id` (`VehicleBus.kt:200,253`). Un faux publié via l'id légitime remplace le vrai candidat — donc dégrader la qualité sur le même id ne suffit pas (voir design ci-dessous).
5. **`VehicleBus.put` ne valide presque rien** (`VehicleBus.kt:241-257`) : seule la monotonie des compteurs. NaN/Infinity, `atMs` futur, `ttlMs` absurde acceptés ; `maxHz = 0` diviserait par zéro (`:154`).
6. **Logcat falsifiable par tag** : `McuReader.tail()` lance `su -c "exec logcat -s mcu_services:D"` (`McuReader.kt:403`) et regex-match `dispatchToClients - cmdId: …` n'importe où dans la ligne (`:301,450`) sans contrôle PID/UID. N'importe quelle app peut `Log.d("mcu_services", "dispatchToClients - cmdId: 65 - data : [41 fd 0c 38 80]")` et injecter une porte ouverte en `qf.mcu` rank 0 / `GOOD`. Les lignes historiques (avant démarrage) publient aussi les portes (`:395-412,502-505`).

Détail par source :

- **`CarBox.kt`** (app véhicule QF, impact max) : receiver exporté L185, actions `com.qf.vehicle.action.DATA_SHARE`, `RADAR`, `com.qf.action.BACKCAR_START/STOP`, `com.qf.vehicle.action.swa` (L44-53). Source `qf.car_app` rank 0, `GOOD` (seuls les phares sont `ESTIMATED`, L259). Signaux : vitesse véhicule (SAFETY, TTL 6 s), RPM, phares/feux/clignotants/ceinture/frein à main (états), conso/niveau carburant, autonomie, odomètre, climat, radar, portes (L320-323), marche arrière (L240,283-293), angle volant avec TTL 1 h (L69,143). **Déclenche seul une alerte sécurité : oui.** Une fausse trame portes → `K.DOORS` ouvert pour toujours (le retrait sur silence `bodyLive` L103-108 exclut délibérément portes/climat/radar/reverse/steering L99-101) ; overlay + voix, et inversement un faux « tout fermé » masque une vraie porte. Un faux `BACKCAR_START` → `REVERSE=true` ; `reversing()` exige seulement `ignition != false` (inconnu passe, `vehicle/Body.kt:25`) : vue arrière, alertes portes/pneus retenues, voix retenue, événement automation. Le failsafe `watchReverse` (L219-236) ne termine que si le flag ROM `sys.qf.backcar_state` a été vu on puis lu off 3×, ou vitesse ≥ 30 km/h 3× (L391-397) ; si le flag n'est jamais posé sur l'unité et vitesse inconnue/basse, **le faux reverse persiste indéfiniment**. Le broadcast angle volant persiste aussi une valeur full-lock empoisonnée en prefs si `rate in 90f..900f` (L146-153) : calibration durablement fausse. La vitesse body falsifiée (rank 0, TTL 6 s, répétable) bat OBD/GPS et peut défaire le failsafe reverse.
- **`DeepObdSource.kt`** : receiver exporté L250, action `de.holeschak.bmw_deep_obd.Notification.Info`. Package émetteur connu (`PACKAGE`, L122) mais jamais vérifié. Publie via `ObdBluetoothManager.deepObdWrite()` comme source `obd` rank 1 `GOOD`, TTL plancher 10 s ; bornes partielles seulement (vitesse/rpm sans borne haute, tension non bornée, L98-108). Pas de portes/reverse, mais vitesse falsifiée SAFETY là où aucune source rank 0 n'existe, faux `disconnect` qui down la source OBD, et usurpation de l'adaptateur réel (même id `obd`).
- **`unit/HcnAdapter.kt`** : receiver exporté L140 pour `android.mcu.device.action.REVSTATUS` et `hcn.air.outdoor_temp`. Publie via `unit.bus` rank 0 `GOOD`. **Reverse falsifiable seul : oui**, et `HcnBus.silenceMs = 24 h` (L125) — un faux `REVSTATUS=true` peut tenir la marche arrière jusqu'à un jour si le vrai MCU ne contredit jamais ; pas d'équivalent `watchReverse`. Les portes HCN, elles, sont pollées depuis les propriétés `persist.vendor.cem.cardoor*` (L142-184) : beaucoup moins falsifiables. Émetteurs non vérifiés : reverse attribué au service MCU, temp à `com.hcn.autocan` ; à capturer sur unité avant allowlist.
- **`unit/mtc/MtcAdapter.kt`** : receiver exporté touches `com.microntek.irkeyDown/irkeyUp/report.event` (L125-130) = injection de touches non authentifiée (volume/navi/voix/power). Bus sync `com.microntek.sync` (L203) : ne publie rien aujourd'hui (`layout` UNKNOWN permanent, L184-198), risque latent quand un layout sera confirmé (vitesse/rpm/volts/temp en rank 0 `GOOD` sans contrôle). Déjà aujourd'hui, une fausse trame sync pose `_listening = true` et `markUsed(Cap.VEHICLE_BUS)` (L212-213). Et `stop() = Unit` (L206) : receiver jamais désenregistré.
- **`unit/NwdBus.kt`** : receiver exporté L51, tension batterie (bornée 9-16 V, TTL 10 min) et temp extérieure (TTL 2 h) via `unit.bus` rank 0 `GOOD`. Pas d'alerte sécurité directe, mais fausse batterie saine / masquage d'alerte basse tension 10 min par trame. Package émetteur même pas noté dans le protocole.
- **`unit/PlainAdapters.kt`** : `KeyBroadcastSource` exporté (L122-123), injection de touches volant, pas de publication bus. `AccBroadcastIgnition` (L98-106) décode les broadcasts ACC ; enregistrement ailleurs (non inspecté) — l'ignition falsifiée interagit avec le gate reverse (`Body.kt:25`).
- **`McuReader.kt` + `McuFeed.kt`** : deux entrées, confiance très différente, **même id** `qf.mcu` rank 0 (L52), plus `learned.can` LEARNED rank −1 pour carburant/autonomie (L58,261-265). `McuFeed` (Binder vers le service `mcu_service`, `McuFeed.kt:91-114`) : pas de contrôle `Binder.getCallingUid()` dans `onTransact` (L64-75), mais le binder n'est remis qu'à ce service — risque faible en pratique, c'est le chemin quasi authentifié. `McuReader.tail()` (logcat) : filtre par tag seul, parsing non ancré ; trame injectée cmdId 65 → portes `GOOD`/rank 0 (L502-505), mappings learned publiés en rank −1 (bat tout sauf demo), `_changes` (boutons volant…). Rejeu historique : lignes d'avant démarrage ingérées en `live=false`, ce qui ne supprime que `_changes`/`heardMcu` — portes et mappings learned sont quand même publiés (L395-412,448-457,498-505) ; un attaquant peut pré-semer le buffer log avant le démarrage de Dashwheel. Flood : aucun rate limit, aucune borne de taille de ligne/trame (liste `bytes` non bornée L453-456), `heardMcu()` garde la source « vivante » (L452, silence 10 min L292). Précondition : chemin logcat root seulement quand `McuFeed` n'écoute pas et hors édition Play/autre famille (L358,391-403). Là où il tourne, **une ligne de log de n'importe quelle app déclenche seule l'alerte portes** et peut masquer les vraies portes par écrasement du candidat `qf.mcu`. Adjacent, même pattern : `SignalSources.kt:87,150` receivers exportés alimentant `LearnedSignals` (rank −1, publie `K.DOORS`/`K.REVERSE` en `GOOD`, `LearnedSignals.kt:118,241`) — mérite son propre passage.

Pourquoi « dégrader » seul ne suffit pas : `DoorAlertOverlay.alert` (L91-96), la voix portes `AlertVoice` (L75-97), `reversingFlow()` (`Body.kt:30-31`) et ses consommateurs ne lisent que la valeur résolue. Un `DEGRADED` seul candidat se résout quand même (`VehicleBus.kt:264-272`), et le `choose()` conducteur bat la qualité entièrement (L267-269). Le correctif doit donc gater à la couche alerte et/ou faire expirer les états non vérifiés, pas seulement relabeler la qualité.

### Correctif A — ids de source non vérifiés séparés + qualité DEGRADED (cœur)

Les candidats étant keyés par `source.id`, les données non vérifiées ne doivent pas partager l'id de confiance, sinon un faux écrase le vrai. Enregistrer des publishers parallèles et router selon la confiance émetteur :

- `qf.car_app` (vérifié/propriété/flag) vs `qf.car_app.unverified`
- `qf.mcu` (Binder `McuFeed`) vs `qf.mcu.log` (logcat)
- `obd` (adaptateur) vs `obd.deepobd.unverified` (arrête aussi l'usurpation de l'adaptateur par Deep OBD)
- `unit.bus` (propriétés/settings : portes HCN, phares NWD) vs `unit.bus.unverified` (tous les puts issus de broadcasts : reverse/temp HCN, volts/temp NWD, sync MTC quand activé)

Les publishers non vérifiés publient toujours `Quality.DEGRADED` : toute vraie valeur `GOOD`/`ESTIMATED` de n'importe quel rank les bat (`VehicleBus.kt:342-343` l'implémente déjà). Pour `UnitBus`, `VehicleBusSource.start(context, publisher, raw)` reçoit un second publisher (ou `Publisher` gagne `fun unverified(): Publisher`) ; `WatchedPublisher` enveloppe les deux pour la liveness.

Vérification d'émetteur là où la plateforme le permet — `BroadcastReceiver.getSentFromUid()` (API 34+ ; minSdk 28, targetSdk 36, autoradios souvent plus vieux : chemin d'upgrade, pas la baseline) :

```kotlin
// BroadcastTrust.kt — GOOD only if the sender UID belongs to an expected package.
internal fun BroadcastReceiver.trust(context: Context, vararg packages: String): Quality {
    if (Build.VERSION.SDK_INT < 34) return Quality.DEGRADED
    val uid = sentFromUid                       // API 34; -1 if unavailable
    if (uid <= 0) return Quality.DEGRADED
    val senders = context.packageManager.getPackagesForUid(uid) ?: return Quality.DEGRADED
    return if (senders.any { it in packages }) Quality.GOOD else Quality.DEGRADED
}
```

Usage, ex. CarBox (faire passer `quality` + choix du publisher dans `onShare`/`publishBody`/`setReversing` ; `putState` prend déjà une qualité, L244) :

```kotlin
ACTION_REVERSE_ON -> {
    val q = trust(context, RomPopups.VEHICLE_PACKAGE /* + émetteur BACKCAR capturé */)
    publisherFor(q).put(K.REVERSE, true, q)
}
```

Émetteurs connus/attendus : CarBox share/radar/steering → `com.qf.vehicle` ; Deep OBD → `de.holeschak.bmw_deep_obd` (`DeepObdSource.PACKAGE` existe déjà) ; temp HCN → `com.hcn.autocan`. **Non vérifiés** : émetteur QF `BACKCAR_*`, reverse HCN (service MCU), sync MTC, volts/temp NWD — capturer `sentFromUid` (ou `dumpsys activity broadcasts`) sur unités réelles avant allowlist ; en attendant ils restent `DEGRADED`. Ne jamais faire confiance aux extras/`intent.package` pour l'identité : contrôlés par l'émetteur. Une `broadcastPermission` sur `registerReceiver` n'aide que si l'émetteur vendor détient une permission que Dashwheel peut nommer ; une permission signature définie par Dashwheel bloquera simplement l'app vendor, donc ne pas l'utiliser comme mécanisme (à revisiter seulement si une permission signature vendor est documentée par famille).

Aussi : ne plus persister de calibration depuis des données non vérifiées — n'écrire `PREF_FULL_LOCK` (`CarBox.kt:149-152`) que si confiance `GOOD`.

### Correctif B — corroboration / gate de confiance à la couche alerte

Des données dégradées seules peuvent piloter une pastille/tuile passive, mais pas l'overlay plein écran, la voix, la suppression d'alertes, ni les événements automation. Implémenter à un seul endroit, ex. `vehicle/Body.kt`, via `candidates()` (`VehicleBus.kt:84`) :

```kotlin
/** Doors an alert may be built on: a trusted source says open, or two
 *  independent sources agree open. A lone unverified broadcast never alerts. */
fun alertDoorsFlow(bus: VehicleBus = Vehicle.bus): Flow<McuReader.DoorState?> =
    bus.candidates(K.DOORS).map { cands ->
        val trustedOpen = cands.firstOrNull { it.quality != Quality.DEGRADED && it.value.anyOpen }
        val agreeing = cands.filter { it.value.anyOpen }.distinctBy { it.source.id }
        trustedOpen?.value ?: agreeing.takeIf { it.size >= 2 }?.first()?.value
    }.distinctUntilChanged()
```

Même forme pour le reverse (`alertReverseFlow`), consommée par `DoorAlertOverlay`, `AlertVoice`, et les consommateurs de `reversingFlow` qui suppriment d'autres alertes / retiennent la voix / déclenchent l'automation. Afficher la caméra de recul sur reverse non vérifié est défendable fail-safe et peut rester ; supprimer les alertes portes/pneus et retenir la voix doit exiger un reverse de confiance/corroboré. Sur QF, la corroboration est réaliste (`qf.car_app` + `qf.mcu` publient tous deux les portes) ; sur les familles mono-source, le chemin de confiance est la source propriété/Binder, et le reverse broadcast-only (HCN) aura besoin soit de la vérification API 34, soit de l'expiration du correctif C plus plausibilité vitesse/ignition (`ignition == true` explicitement, vitesse < `REVERSE_MAX_KMH` ou inconnue mais ignition on) — décider par famille, ne pas casser silencieusement le reverse HCN.

### Correctif C — faire expirer les états non vérifiés

`Key.State` n'a pas de TTL ; ajouter des timers de retrait côté provider pour `DOORS`/`REVERSE`/`RADAR` non vérifiés : retrait après ~30 s (portes/radar) / ~10 s (reverse) sauf répétition ou corroboration. Généraliser le failsafe `watchReverse` de QF (`CarBox.kt:219-236`) au reverse HCN. Alternative : étendre le bus pour honorer les overrides `ttlMs` sur les clés State pour les puts `DEGRADED` seulement (le test `anOverrideOnAStateKeyIsIgnored` serait alors à mettre à jour délibérément).

### Correctif D — durcir `VehicleBus.put`

État actuel (`vehicle/VehicleBus.kt:241-257,322-325`) : NaN/Infinity acceptés pour toute clé Double (compteur : `NaN < last` est faux, NaN est stocké et devient `lastCounter`, ensuite `v < NaN` toujours faux — monotonie définitivement désactivée pour cette source ; `roundToInt()` sur NaN throw chez les consommateurs) ; `atMs` futur « vivant » jusqu'à `atMs + ttl` (`live()` L259-261) et gagne les égalités même rank comme « plus récent » (L344) — un faux daté dans le futur épingle la valeur et défait l'expiration (le passé est légitime : vieillissement temp extérieure, ne clamper que le futur) ; override `ttlMs` quelconque accepté, y compris négatif/énorme (`Long.MAX_VALUE` = n'expire jamais) ; `maxHz = 0`/négatif → `periodMs = 1000L / maxHz` (L154) `ArithmeticException` (latent : le catalogue n'utilise que `10` ou `null`, `Catalogue.kt:25-33`) ; aucune plage de plausibilité par clé dans le bus.

```kotlin
fun put(source: Source, value: T?, quality: Quality, atMs: Long, ttlMs: Long?) {
    if (value == null) { /* withdraw as today */ }
    else {
        if (value is Double && !value.isFinite()) return          // NaN/Infinity never enter
        if (value is Float && !value.isFinite()) return
        // …counter check as today (now NaN-safe)…
        val now = clock()
        val stamped = atMs.coerceAtMost(now + MAX_CLOCK_SKEW_MS)  // future can't pin/expiry-proof; past ageing still works
        cands[source.id] = Sample(value, source, stamped, quality)
        val ttl = ttlMs?.coerceIn(0L, MAX_TTL_OVERRIDE_MS)
        if (ttl != null && this.ttlMs != null) ttlOverride[source.id] = ttl else ttlOverride.remove(source.id)
    }
    refresh(clock())
}
```

avec `MAX_CLOCK_SKEW_MS = 1_000`, `MAX_TTL_OVERRIDE_MS = 24 h` (au-dessus des holds légitimes 1 h steering/carburant). Plus gardes constructeur :

```kotlin
// vehicle/Key.kt — Measurement
init { require(ttlMs > 0); require(maxHz == null || maxHz > 0) }
```

et défensivement `periodMs = if (maxHz == null || maxHz <= 0) 0 else 1000L / maxHz` (`VehicleBus.kt:154`). Optionnel, deuxième ligne : plages de plausibilité par clé dans le bus (vitesse 0-350 km/h, rpm 0-12 000, volts 0-20, carburant 0-100 %, steering ±1000°) — rejeter, ne pas clamper, logger une fois par source/clé ; valider les plages sur voitures réelles avant d'enforcer (une mauvaise borne tue silencieusement un signal légitime).

### Correctif E — durcir le chemin logcat (`McuReader`)

1. Publier portes/learned issus du logcat uniquement via `qf.mcu.log` + `DEGRADED` (le Binder garde `qf.mcu` `GOOD`) — à lui seul, ça rétrograde la falsification par tag sous toute source authentique et permet la corroboration avec `qf.car_app`.
2. Lignes historiques (`live=false`) : ne pas publier d'états sécurité du tout (ou `DEGRADED` vers `qf.mcu.log` seulement) ; aujourd'hui elles posent les portes (L502-505).
3. Ancrer le parsing : exiger le préfixe threadtime et, si le `logcat` vendor le supporte, format `-v uid` avec contrôle de l'UID contre celui du service MCU capturé sur unité (`logcat -v uid -s mcu_services:D`) ; rejeter les lignes dont l'UID n'est pas celui du service. Faisabilité sur ROM vendor non vérifiée — défense en profondeur, pas le correctif.
4. Limites débit/taille dans `parse`/`ingest` : token bucket (légitime « des dizaines par seconde », L480 ; plafond ~200 lignes/s, jeter l'excès), borner les octets de trame (≤ 256) et la longueur de ligne, valider la plage `cmdId`.
5. `McuFeed.onTransact` : enregistrer/contrôler `Binder.getCallingUid()` contre l'UID du service une fois capturé sur unité ; au minimum le logger pour le rapport debug.

### Correctif F — rate limiting des receivers exportés

Intervalle minimum/coalescing par action avant tout `put` : body CarBox légitimement ≤ 0,5 Hz (commentaire L39-40), portes/radar/reverse en change-only, tension NWD interrogée toutes les 10 s (`NwdProtocol.QUERY_PERIOD_MS`), trames Deep OBD au rythme des pages. Un simple gate `lastAt[action]` (body 250 ms, portes/reverse 100 ms, radar/steering 50 ms, Deep OBD 100 ms, sync/voltage 500 ms) borne le CPU flood et le churn du bus ; compter les drops dans le debug log. Aussi corriger `MtcSyncBus.stop()` pour désenregistrer (`MtcAdapter.kt:206`), et ne pas `markUsed`/poser listening sur des trames MTC indécodables.

### Tests P3

`app/src/test/java/com/openauto/dash/vehicle/VehicleBusTest.kt` existe (618 lignes) avec déjà : `degradedLosesFromAnyRank` (L77), `sameRankPrefersTheNewest` (L66), `measurementExpiresAfterItsTtl` (L139), `counterRejectsAValueBelowTheSameSourcesLast` (L460), `fastKeysAreConflatedToMaxHz` (L371). À ajouter :

- `nanAndInfinityAreRejected` (Measurement + Counter ; compteur toujours monotone après tentative NaN)
- `futureAtMsIsClampedAndStillExpires` / `futureAtMsDoesNotPinSameRankWinner`
- `ttlOverrideIsCapped` (ttl énorme/négatif)
- `measurementRejectsZeroOrNegativeMaxHzAndTtl` (constructeur)
- `unverifiedSourceDoesNotOverwriteTrustedCandidate` (ids séparés ; le `GOOD` de confiance survit à un faux `DEGRADED` ultérieur, et ordre inverse)
- Tests du gate alerte (nouveau, ex. `BodyTest`) : portes ouvertes `DEGRADED` seules → pas de valeur d'alerte ; ouvert de confiance → alerte ; deux `DEGRADED` indépendantes d'accord → alerte ; reverse `DEGRADED` seul → pas de reverse niveau suppression ; « fermé » `DEGRADED` ne masque pas « ouvert » de confiance
- Tests parse `McuReader` : ligne historique ne publie pas les portes ; trame surdimensionnée jetée ; rate limiter jette le flood (extraction fonction pure peut être nécessaire)
- Test du helper trust avec mapping UID/package factice (branche API 34 derrière une seam injectable)

### Critères d'acceptation P3

1. Depuis une app de test sans permission, en envoyant chaque action ci-dessus (`DATA_SHARE` portes/body, `RADAR`, `BACKCAR_START/STOP`, `swa`, Deep OBD `obd_data`/`disconnect`, HCN `REVSTATUS`, volts/temp NWD, sync/touches MTC) et en écrivant une fausse ligne `mcu_services` : **aucun overlay portes plein écran, aucune alerte portes parlée, aucune suppression d'alertes portes/pneus, aucune retenue de voix, aucun événement automation reverse, aucune calibration steering persistée** ; les valeurs, si affichées, seulement en `DEGRADED`/non vérifiées dans les diagnostics.
2. Avec une source authentique publiant aussi, la vraie valeur gagne toujours quel que soit le timing/ordre des faux (y compris datés futur et répétés).
3. Comportement légitime inchangé sur QF (portes/reverse/radar/steering), HCN (reverse, portes propriété), NWD (volts/temp), Deep OBD (jauges) — vérifié sur unité ou fakeunit ; reverse non vérifié affiche toujours la caméra si cette décision produit est prise, mais expire selon le correctif C.
4. `VehicleBus` rejette NaN/Infinity, clampe `atMs` futur, plafonne `ttlMs`, `maxHz<=0`/`ttlMs<=0` échouent vite à la construction de clé ; suite `VehicleBusTest` existante verte avec les nouveaux tests.
5. Test flood : 1 000 broadcasts/s ou lignes de log/s pendant 60 s, CPU/batterie bornés, drops comptés/loggés, première vraie trame après le flood résolue correctement.

Non vérifié / à capturer sur unité : package/UID émetteur réel par action (QF `BACKCAR_*`, reverse + temp HCN, sync MTC, volts/temp NWD) ; disponibilité de `getSentFromUid()` (API 34) sur les autoradios cibles ; bornes internes de `parseCarBody`/`parseRadar`/`parseDoorBits` (`CarBoxData.kt` non lu) ; `MtcSync.decode` retournant null pour `UNKNOWN` (inféré du commentaire `MtcAdapter.kt:184-198`) ; gate exact de `RadarOverlay` ; enregistrement du receiver ignition ACC ; profondeur de falsification `SignalSources`/`LearnedSignals` (signalée, non tracée en entier) ; support vendor de `logcat -v uid` et UID du process `mcu_services`.

---

## P4 — Quick wins sécurité

### 4.1 Exclure `api_keys.xml` du backup Android

Confirmé : `ApiKeys.kt:62-63` (`PREFS = "api_keys"` → `shared_prefs/api_keys.xml`, clés Gemini/Tankerkönig/Mapbox L55-59). `SetupBackup.kt:40-41` le traite déjà comme secret pour le fichier de setup manuel. Mais côté backup Android : `AndroidManifest.xml:155-157` pose `allowBackup="true"`, `fullBackupContent="@xml/backup_rules"`, `dataExtractionRules="@xml/data_extraction_rules"`, et **aucun des deux XML n'exclut `api_keys.xml`**, alors que les deux excluent `ai_prefs.xml` (`backup_rules.xml:12` ; `data_extraction_rules.xml:12` cloud-backup et `:23` device-transfer). Les clés service partent donc via cloud backup / device transfer, contrairement à la politique énoncée dans les commentaires des XML (L2-4 des deux).

Changement exact — une ligne après la ligne `ai_prefs.xml`, aux trois endroits :

```xml
<exclude domain="sharedpref" path="api_keys.xml" />
```

c.-à-d. `backup_rules.xml` après L12 ; `data_extraction_rules.xml` après L12 et après L23. Mettre aussi à jour les commentaires d'en-tête (« the Gemini key » → « the Gemini and service keys ») pour que le prochain fichier prefs secret déclenche la même réflexion. Note de fond : le modèle denylist fera fuir la prochaine pref sensible par défaut ; envisager à terme une allowlist, mais ce n'est pas ce patch.

Test de cohérence : nouveau `app/src/test/java/com/openauto/dash/BackupRulesTest.kt` lisant `src/main/res/xml/backup_rules.xml` et `data_extraction_rules.xml` en texte (working dir du test unitaire = module `app` — à vérifier dans ce build), extrayant les `path="…"` par section, assertant : (a) les trois ensembles d'exclusion sont identiques ; (b) ils contiennent l'ensemble secret `{ai_prefs.xml, api_keys.xml, phone_link.xml, display_link.xml}`. Ne pas asserter l'égalité avec `SetupBackup.SKIP_FILES` — cette liste contient aussi des fichiers d'état appareil dont le traitement backup est une décision séparée ; encoder seulement le sous-ensemble secret, avec un commentaire pointant sur `SetupBackup` L28-45.

### 4.2 Épingler les GitHub Actions par SHA

Jobs `build.yml` : `checks` (L29), `debug-build` (L88), `build` = « Signed build » (L129, secrets keystore L206, L220-222), `release` (L269, `permissions: contents: write` L275-276). Top-level `permissions: contents: read` (L25-26). `car-report.yml` job `fix` (L21) avec `contents/pull-requests/issues: write` + `id-token: write` (L27-31) et clé API Anthropic en secret (L53).

Tags mobiles à épingler :

| Fichier:ligne | Job | Action |
|---|---|---|
| build.yml:52, 96, 149, 282 | checks, debug-build, **build (signé)**, release | `actions/checkout@v4` |
| build.yml:55, 99, 184 | checks, debug-build, **build (signé)** | `actions/setup-java@v4` |
| build.yml:80, 116, 238, 259 | checks, debug-build, **build (signé)** ×2 | `actions/upload-artifact@v4` |
| build.yml:290 | release (write) | `actions/download-artifact@v4` |
| car-report.yml:34 | fix (write + id-token) | `actions/checkout@v4` |
| car-report.yml:39 | fix | `actions/setup-java@v4` |
| car-report.yml:51 | fix | `anthropics/claude-code-action@v1` |

Déjà épinglées par SHA (laisser, éventuellement rafraîchir le commentaire) : `android-actions/setup-android@9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407 # v3` (build.yml:61, 105, 193 ; car-report.yml:45) ; `gradle/actions/setup-gradle@ed408507eac070d1f99cc633dbcf757c94c7933a # v4` (build.yml:70, 110, 202) ; `softprops/action-gh-release@3bb12739c298aeb8a4eeaf626c5b8d85266b0e65 # v2` (build.yml:319, 335).

Risque max d'abord : les actions mobiles du job **signé** (checkout/setup-java/upload-artifact tournent à côté des secrets keystore) et de **car-report** (tokens write + clé API ; `claude-code-action@v1` est un tag mobile tiers dans le job le plus privilégié — oui Claude, c'est toi, épinglé pour ton propre bien).

SHA résolus via l'API GitHub le 15/12/2026 (tip actuel du tag majeur) :

- `actions/checkout@v4` → `11d5960a326750d5838078e36cf38b85af677262`
- `actions/setup-java@v4` → `cf277c60eb25467037889841efdb72551f06f6c3` (le message de ce commit dit v4 déprécié au profit de v5 — épingler fige un majeur déprécié ; monter en v5 est un changement séparé et délibéré)
- `actions/upload-artifact@v4` → `ea165f8d65b6e75b540449e92b4886f43607fa02`
- `actions/download-artifact@v4` → `d3f86a106a0bac45b974a628896c90dbdf5c8093`
- `anthropics/claude-code-action@v1` → `bbf0250c9672175517039bce8e01e0ec1dfc7b23`

Format de remplacement, dans le style existant du repo :

```yaml
uses: actions/checkout@11d5960a326750d5838078e36cf38b85af677262 # v4
```

**Re-résous et vérifie chaque SHA au moment d'appliquer** (les tags bougent, c'est le but) via `gh api repos/<owner>/<repo>/git/ref/tags/<tag> --jq .object.sha`, en déréférençant les tags annotés (`git/tags/<sha>` → `.object.sha`) pour que le pin soit un SHA de commit ; confirme que le commit appartient au repo/release attendu. Les numéros exacts `v4.x.y` pour les commentaires n'ont pas pu être déterminés en review, d'où `# v4`/`# v1` — mets la version précise en résolvant. Note de périmètre : d'autres workflows existent (`pi-image.yml`, `promote.yml`, `prune-betas.yml`), non audités en review ; épingle-les dans le même passage pour cohérence.

### 4.3 Optionnel : `maxSdkVersion` Bluetooth legacy

`AndroidManifest.xml:6` `BLUETOOTH` et `:9` `BLUETOOTH_ADMIN`, aucun avec `maxSdkVersion` ; `BLUETOOTH_CONNECT` L10. Le fichier utilise déjà le pattern L54 (`WRITE_EXTERNAL_STORAGE` avec `android:maxSdkVersion="28"`). Proposé :

```xml
<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30" />
```

(31 = Android 12, où `BLUETOOTH_CONNECT`/`SCAN`/`ADVERTISE` remplacent la paire legacy.) Non vérifié : si une ROM d'autoradio de la flotte dépend des déclarations legacy au-dessus de l'API 30 — tester sur unité avant d'appliquer ; c'est de l'hygiène (politique Play/lint), pas un correctif fonctionnel. minSdk 28 / targetSdk 36 confirmés dans `app/build.gradle.kts`.

### Critères d'acceptation P4

- Les trois sections d'exclusion backup contiennent `api_keys.xml` ; `BackupRulesTest` vert.
- Plus aucun `uses:` sur tag mobile dans `build.yml` et `car-report.yml` (et idéalement les trois autres workflows) ; CI verte sur un run complet, y compris job signé et release.
- Si 4.3 appliqué : Bluetooth toujours fonctionnel sur unité API 31+ et sur la plus vieille unité de la flotte.

---

## P5 — Filet UI puis extraction de `AutomotiveDashboard()` (plan par étapes)

Pas de refactoring complet dans cette spec : d'abord le filet, ensuite l'extraction mécanique par panneaux. `AutomotiveDashboard()` (`AutomotiveDashboard.kt`, 137 Ko) fait ~2 360 lignes d'une traite (38 `mutableStateOf`, 50 `LaunchedEffect`, 93 `remember`). Aucun `androidTest`, ni Compose UI Test, ni screenshot tests, `testTag` : 0. Les 24 skins, les réglages (102 Ko), la grille et le drag/resize ne sont vérifiés que manuellement sur l'autoradio, alors que la valeur du produit est visuelle et multi-résolutions.

### Étape 5.1 — Screenshot tests avant tout refactoring

- Ajouter Roborazzi ou Paparazzi (JVM, pas d'émulateur — cohérent avec la culture tests logique pure du repo ; Paparazzi est le plus simple à brancher sur un module Compose existant, Roborazzi s'intègre mieux si des tests instrumentés arrivent plus tard). Décision à prendre avec Alex si les deux conviennent ; défaut recommandé : Paparazzi.
- Matrice minimale : chaque skin × {paysage autoradio type 1280×720, portrait} × {jour, nuit} sur un état dashboard figé (données factices déterministes : heure fixe, jauges fixes, pas de carte réseau — tuile carte remplacée ou masquée dans le harnais). 24 skins × 4 = 96 images de référence, générées en CI en mode record sur demande, vérifiées en mode verify dans le job `checks`.
- Ajouter des `testTag` sur les éléments interactifs critiques au fil de l'eau (grille, tuiles, réglages) — pas un chantier séparé, juste la convention dès maintenant.
- Critère : un changement visuel involontaire dans un skin fait échouer la CI ; régénération des références explicite et relue en PR (diff d'images).

### Étape 5.2 — Extraire `AutomotiveDashboard` par panneaux

- Suivre le modèle existant `DashboardUiState.kt` : état hoisté, composables feuilles sans état propre quand possible.
- Extraction mécanique, un panneau par commit, sans changement de comportement, screenshot tests verts à chaque étape : d'abord les panneaux les plus isolés (barre supérieure/statut, panneaux latéraux, overlays), en dernier le cœur grille/drag-resize.
- Objectif chiffré : `AutomotiveDashboard()` sous ~400 lignes d'orchestration ; chaque panneau extrait dans son fichier, paramètres explicites (pas de lecture de singletons globaux dans les feuilles — passer l'état en paramètre, ce qui rend aussi les screenshot tests possibles sans harnais lourd).
- Ne pas en profiter pour introduire MVVM/DI dans le même passage : c'est un chantier séparé (la review le signale : ~40 singletons, `getSharedPreferences` dans 116 fichiers). L'extraction par panneaux avec état en paramètre prépare ce terrain sans le mélanger.

### Étape 5.3 — Mutualiser les skins (après 5.1)

63 fichiers `*Skin*.kt` ≈ 2,55 Mo (32 % du package), 24 skins réimplémentent les mêmes 7 tuiles ; `SkinKit.kt` mutualise les valeurs mais pas la logique d'état. Un correctif de tuile = jusqu'à 24 ports. Après le filet screenshot : déplacer la logique d'état des tuiles dans `SkinKit`, les skins ne gardent que le dessin, un skin pilote d'abord, puis migration skin par skin avec les références d'images comme garde-fou. Chaque nouveau skin avant cette mutualisation augmente le coût — à signaler à Alex si un 25e skin est demandé entre-temps.

### Critères d'acceptation P5

- Screenshot tests en CI (verify) sur la matrice skins × orientation × jour/nuit ; échec CI sur diff visuel non régénéré.
- Extraction par panneaux sans diff visuel (références inchangées, ou diffs expliqués et régénérés dans la PR).
- `AutomotiveDashboard()` réduit à de l'orchestration ; aucun nouveau `testTag`-free composable interactif critique.

---

## Ordre d'exécution suggéré

1. **P4.1 + P4.2** (quick wins, diffs minuscules, risque nul) — un commit.
2. **P2** (listen-only, petit diff, sécurité véhicule) — un commit + tests `SlcanTest`.
3. **P1** (gardes de boucles, 4 fichiers + helper + tests) — un commit par boucle ou un seul si le helper `guardedLoop` est partagé d'emblée.
4. **P3** en sous-étapes : D (`VehicleBus.put`, isolé, testable) → A (ids non vérifiés + DEGRADED) → B (gate alerte) → C (expiration) → E (logcat) → F (rate limiting). Chaque sous-étape testée ; B et C changent le comportement visible des alertes sur familles mono-source, à valider avec Alex/fakeunit avant merge.
5. **P5.1** (filet screenshot) dès que possible en parallèle, **P5.2/P5.3** ensuite, au rythme des autres travaux.

## Ce qui n'a pas pu être vérifié (review lecture seule, sans clone ni build)

- Aucun snippet compilé ni test relancé ; imports/signatures à confirmer au premier build (`CancellationException` dans VehicleMonitor/UsbCan/DisplayLink, `Log`+`TAG` dans VehicleMonitor, présence de `kotlinx-coroutines-test`, working dir des tests unitaires pour `BackupRulesTest`).
- Comportement du handler d'exceptions non rattrapées sur les unités cibles ; si `port.close()` ferme la `UsbDeviceConnection` dans `UsbCan.read`.
- Support `V`/`F` et sémantique `M1` selon firmwares CANable/clones (banc nécessaire ; P2 n'en dépend pas).
- Émetteurs réels par broadcast (QF `BACKCAR_*`, HCN reverse/temp, MTC sync, NWD volts/temp), disponibilité API 34 `getSentFromUid()` sur les autoradios, support vendor `logcat -v uid`, UID du process `mcu_services`.
- Bornes internes `CarBoxData.kt`, `MtcSync.decode`, gate exact `RadarOverlay`, receiver ignition ACC, profondeur `SignalSources`/`LearnedSignals`.
- Versions exactes `v4.x.y` des Actions pour les commentaires de pin ; workflows `pi-image.yml`/`promote.yml`/`prune-betas.yml` non audités.
- Historique Git non scanné (secrets anciens — gitleaks recommandé, hors périmètre), wiki hors repo non relu, gros fichiers UI échantillonnés.

Bon courage Claude — et merci pour le code commenté, la review a été un plaisir. — Ama
