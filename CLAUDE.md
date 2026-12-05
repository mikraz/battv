# BatTV — istruzioni per Claude Code

Leggi questo file prima di toccare il codice. Riassume tutto quello che è stato deciso e provato nelle sessioni precedenti.

## Cos'è e per chi

BatTV è un player IPTV personale e leggerissimo di Michele (GitHub `mikraz`). Si collega a un abbonamento **Xtream Codes** (server + utente + password) oppure a un file **M3U**, e mostra **Live**, **Film** e **Serie TV** con le categorie del provider.

Lo usano tre tipi di dispositivo:

| Dove | Come | Chi |
|---|---|---|
| **Browser della Tesla** | sito su GitHub Pages: `https://mikraz.github.io/battv/` | Michele, in auto (il video parte solo in P) |
| **Box Android TV / Amazon Fire TV Stick** | app Android in `android/`, installata con *Downloader* da `mikraz.github.io/battv/apk.html` | Michele e suo papà (utente non tecnico: le istruzioni vanno scritte semplici) |
| **Telefono** | stessa app Android (vista touch) o lo stesso sito | Michele |

Requisito che vale sopra tutti gli altri: **deve restare semplice e leggero**. Niente framework, niente build della pagina, niente backend. Michele ha rifiutato idee che aggiungevano peso, per esempio i voti IMDb.

La lingua dell'interfaccia, dei commenti, dei commit e della documentazione è l'**italiano**. Michele va chiamato "Signor Batman" e gli si dà del tu.

## Architettura

```
index.html  ← tutta l'app web: HTML + CSS + JS in un solo file (~1.200 righe)
   │
   ├── nel browser (Tesla, PC, telefono)
   │      liste: fetch a player_api.php ──(se http)──► worker.js su Cloudflare (ponte https)
   │      video: <video> + hls.js 1.5.13 (cdnjs) per i .m3u8
   │
   └── nell'app Android (stesso file, copiato negli asset dalla build)
          WebView ──► window.BatTVNative (bridge Kotlin)
          liste: https://appassets.androidplatform.net/proxy?url=…  (ponte interno, niente Cloudflare)
          video: PlayerActivity con ExoPlayer (media3), non il <video>
```

### File

| File | Contenuto |
|---|---|
| `index.html` | Tutta l'app web. Sezioni segnate da commenti `/* ---------- Nome ---------- */`: Xtream, Server che cambia (DNS), M3U, Preferiti, Download, UI, Categorie, Serie (progressi), Episodio successivo, Eventi, Versione e novità, Telecomando, App Android TV, Accesso automatico. |
| `worker.js` | Ponte https per Cloudflare Workers (`iptv-ponte` sul workers.dev di Michele). Riceve `?k=CHIAVE&url=…`, gira la richiesta al provider in http, aggiunge CORS e **riscrive i link interni delle playlist HLS** perché passino anche loro dal ponte. Nel repo `KEY` resta `'cambia-questa-chiave'`: la chiave vera è solo su Cloudflare. |
| `apk.html` | Redirect a `releases/latest/download/BatTV.apk` (indirizzo corto da digitare in Downloader). |
| `android/` | App Kotlin. `MainActivity.kt`: WebView, ponte interno (`shouldInterceptRequest` su `/proxy`), bridge `BatTVNative`, tasto Indietro (chiede prima a `window.battvBack()`). `PlayerActivity.kt`: ExoPlayer. `Downloads.kt`: download offline con DownloadManager. `Updater.kt`: aggiornamenti dalle Release. `Net.kt`: un solo OkHttpClient (UA `Mozilla/5.0 (Linux; Android TV) BatTV`). |
| `.github/workflows/apk.yml` | A ogni push su `main` che tocca `index.html`, `android/**` o il workflow: compila, firma e pubblica la Release `apk-N`. |
| `README.md` | Documentazione per l'utente (in italiano). Va aggiornato quando cambia una funzione visibile. |

### Bridge `window.BatTVNative` (solo nell'app)

`play(url, title, startMs)`, `isTv()`, `version()` (numero N della Release installata), `checkUpdate()`, `keyboard(show)`, `dlStart/dlList/dlRemove`, `toast(msg)`. Nella pagina: `NATIVE = !!window.BatTVNative`, `TV = NATIVE && isTv()`. Il player nativo richiama la pagina con `window.battvNativeError(pos, dur)` e al ritorno passa la posizione per salvare i progressi.

Classi su `<body>`: `native` (app: nasconde `.webonly`, cioè campo Ponte e caricamento M3U), `tv` (vista compatta e telecomando).

### Stato e dati salvati

Tutto è in `localStorage`, nel dispositivo, tramite `store.get/set/del`, che è già protetto da try/catch. Non esiste sincronizzazione tra dispositivi, ed è una scelta voluta.

- `xt`: credenziali salvate (`base`, `u`, `p`, `px` ponte, `dns`).
- Preferiti, ordine categorie, categorie nascoste e progressi delle serie: chiavi legate all'**account** (`acct()` = `(S.home||S.base)+'|'+utente`, oppure `m3u`), **non al server**. Se il provider cambia server non si perde niente.
- Lo stato in memoria è nell'oggetto globale `S` (`mode` 'x' o 'm', `base`, `u`, `p`, `px`, `tab`, `cat`, `q`, `items`, `cats`, …).

### Versioni

- La Release GitHub `apk-N` ha `run_number = N`. L'APK ha `versionCode = N+1` e `versionName = 1.(N+1)`. Nell'interfaccia si mostra **`v.N`**, cioè `versionCode - 1`, uguale al tag che Michele vede su GitHub.
- La pastiglia `v.N` accanto a **Esci** apre l'elenco delle novità. Lo costruisce la pagina da due chiamate all'API GitHub: le Release, il cui `body` contiene lo SHA del commit compilato, e gli ultimi 100 commit. Ogni commit va nella prima versione compilata da lui o da un commit successivo. **Per questo il titolo del commit è il testo che l'utente legge come novità** (vedi Convenzioni).
- Nel browser la pagina è sempre l'ultima, quindi l'etichetta mostra l'ultima Release.
- Nell'app, all'avvio `Updater.check` confronta la Release più recente con la versione installata e propone l'aggiornamento. Sulla Fire TV il permesso "installa app sconosciute" sta in *Opzioni sviluppatore*: c'è una finestra apposta che lo spiega.

## Stack e vincoli

- **Niente backend e niente build per il web.** `index.html` si pubblica così com'è con GitHub Pages (branch `main`, root). Unica dipendenza esterna: hls.js da cdnjs. Il font Bricolage Grotesque è da Google Fonts e serve solo per il marchio.
- **Contenuto misto.** Il server del provider è in **http** e la pagina è in https, quindi nel browser tutte le richieste http passano dal ponte Cloudflare. Nell'app passa tutto dal ponte interno, che ha anche `usesCleartextTraffic=true`.
- **Provider Xtream.** API `player_api.php?username&password&action=…` (`get_live_categories`, `get_live_streams`, `get_vod_*`, `get_series*`, `get_series_info`). URL dei video: `/{live|movie|series}/u/p/{id}.{ext}`; le dirette nel web sono `.m3u8`.
- **Server che cambia.** Campo facoltativo "Indirizzo DNS del provider" (un `dns.php` che restituisce `{"servers":[{"dns":"http://…"}]}`). All'accesso legge il server, prova prima https e poi http. Se un canale non parte, rilegge il DNS e riprova una volta.
- **Cataloghi enormi.** L'elenco film supera i 10 MB e a volte arriva troncato. Si riprova una volta, poi si carica una categoria alla volta. Il ponte interno legge la risposta intera prima di passarla alla pagina.
- **Android.** minSdk 21, target/compile 35, media3 1.5.1, OkHttp 4.12, androidx.webkit 1.12.1. Leanback launcher con banner. **La chiave di firma non deve mai cambiare** (secret `BATTV_KEYSTORE_B64` e `BATTV_KEYSTORE_PASSWORD`), altrimenti gli aggiornamenti non si installano sopra la versione precedente.
- **Privacy.** Nel repo pubblico non vanno mai server, utente, password, indirizzo DNS o chiave del ponte. Si inseriscono solo nel player.

## Decisioni prese e perché

- **Un solo `index.html` condiviso** tra web e app: una modifica arriva ovunque. L'app ci aggiunge solo ciò che il browser non sa fare: player nativo, ponte, download, tastiera, aggiornamenti.
- **Da Netlify a GitHub Pages**: si aggiorna da solo a ogni push, senza trascinare file. Il vecchio sito Netlify è stato cancellato.
- **Ponte Cloudflare invece di un server**: gratuito e senza manutenzione, e il player resta senza backend.
- **App nativa sulla TV invece del browser del box**: ExoPlayer legge MKV, AC3 e TS, che il WebView non legge, e il telecomando è gestito bene.
- **Preferiti e progressi in `localStorage`**: semplicità prima di tutto, niente account. Ogni dispositivo ha i suoi, e Michele lo sa.
- **Riordinare con pulsanti ⤒ ↑ ↓, senza trascinamento**: è più preciso sul touchscreen della Tesla e utilizzabile col telecomando.
- **Sulla TV i preferiti si mettono con OK tenuto premuto**: la stella non si raggiunge col telecomando, e un OK breve apre il contenuto.
- **Sulla TV la tastiera si apre solo premendo OK** sul campo. Passandoci sopra con le frecce non deve aprirsi: i campi di testo restano `readOnly` finché non si preme OK.
- **Dirette sulla TV come flusso TS**: vedi Problemi noti.
- **Niente voti IMDb**: valutato e scartato per peso, limiti delle API e licenza dei dataset.
- **Design system mikraz**: in alto a sinistra il marchio `mikraz▪BatTV`, cioè la scritta SVG "mikraz", un quadratino nel colore dell'app (`--accent`, azzurro `#4fb3ff`) e il nome in Bricolage Grotesque 700. Lo stesso schema è usato dalle altre app di Michele (Budget, Patrimonio, Magazzino Filamenti). Il tema è unico, scuro, pensato per lo schermo della Tesla.

## Problemi noti e soluzioni già provate

| Problema | Causa | Soluzione (stato) |
|---|---|---|
| Liste vuote su GitHub Pages: "Mixed Content" | server provider in http, pagina in https | ponte `worker.js` (**risolto**) |
| `dns.php` non leggibile dalla pagina | niente CORS | passa sempre dal ponte (**risolto**) |
| Elenco film troncato o lista lenta nell'app | risposta > 10 MB interrotta | ponte interno con lettura completa e nuovo tentativo, caricamento per categoria (**risolto**) |
| Indirizzi digitati con la tastiera TV non funzionanti | spazi e caratteri invisibili | pulizia dell'input, accesso tollerante (**risolto**) |
| Nomi delle categorie in verticale, una lettera per riga, nel pannello "Riordina" | colonna stretta occupata dai pulsanti | nome su una riga sopra i pulsanti (**risolto**) |
| Sulla TV la tastiera si apriva passando sul campo Cerca | il focus su un input apre l'IME | input `readOnly` finché non si preme OK (**fatto, v.12**) |
| …e poi con OK non si apriva, e il fuoco saltava su "Preferiti" | `web.requestFocus()` nel bridge sposta il fuoco DOM sul primo elemento; l'IME non si aggancia a un campo diventato scrivibile dopo | niente `requestFocus`; sblocco del campo + blur/focus + `showSoftInput(SHOW_FORCED)` dopo 60 ms (**v.13, da confermare sul televisore**) |
| Dirette sulla TV che ripetono gli stessi ~30 secondi e poi si bloccano | HLS Xtream: a ogni rinnovo della playlist il server apre una sessione nuova e rimanda gli stessi segmenti | `PlayerActivity`: le dirette `/live/…/ID.m3u8` diventano `.ts` (flusso continuo); se il TS dà errore si torna all'HLS originale; un watchdog ricollega se il buffering dura più di 15 s, se l'immagine resta ferma più di 10 s o se il flusso finisce; dopo 6 ricollegamenti in 60 s torna alla lista (**v.14, da confermare sul televisore**) |
| Stessi blocchi delle dirette nel browser (Tesla) | stesso HLS, ma il browser non legge il TS | **non affrontato**: Michele non l'ha segnalato sulla Tesla |
| MKV nel browser | il browser non lo decodifica | messaggio "Formato MKV…"; nell'app lo legge ExoPlayer |

## Fatto

Accesso Xtream e M3U, ponte https e DNS del provider; Live, Film e Serie con categorie e ricerca; preferiti per canali, film e serie (schermata dedicata divisa per tipo); categorie riordinabili e nascondibili; serie con progressi, Riprendi/Prossimo, spunta sui visti, "Continua a guardare", episodio successivo automatico con conto alla rovescia di 10 s; mini player e Picture in Picture nel browser; vista telefono (sezioni in basso, categorie a scorrimento); app Android TV con telecomando, vista compatta, player nativo, ponte interno, download offline (scheda Scaricati, usabile anche senza rete), aggiornamenti in app; marchio mikraz; pastiglia `v.N` con elenco delle novità e "Aggiorna ora".

## Da fare, in ordine di priorità

1. **Confermare sul televisore le correzioni v.13 (tastiera) e v.14 (dirette TS).** Se OK non apre ancora la tastiera, chiedere la marca o il modello del box (il papà ha una Fire TV Stick) e provare un'altra via. Esempi: un dialog nativo con `EditText` che restituisce il testo alla pagina, oppure `inputmode` al posto di `readOnly`. Se le dirette si bloccano ancora, controllare se il provider dà davvero `.ts` (in caso contrario si ricade sull'HLS) e valutare `DefaultLoadControl` o `LiveConfiguration` di ExoPlayer.
2. **Dirette nel browser (Tesla)**, solo se Michele segnala lo stesso blocco: configurare hls.js (`liveSyncDurationCount`, `liveMaxLatencyDurationCount`, ricarica su `LEVEL_LOADED` senza segmenti nuovi) o ricreare `Hls` al blocco.
3. **Limite dell'API GitHub per la pastiglia `v.N` nel browser.** A ogni apertura della pagina c'è una chiamata a `releases`, e il limite senza autenticazione è di 60 richieste l'ora per IP. Se diventa un problema, mettere in cache in `sessionStorage` o `localStorage` con scadenza.
4. **Elenco novità limitato agli ultimi 100 commit**: le versioni più vecchie mostreranno meno voci. Se serve, paginare.
5. **README** da allineare: non cita ancora la pastiglia versione/novità, la tastiera su TV e le dirette TS.

## Convenzioni di codice

- **Tutto in un file**: niente moduli, bundler o librerie nuove senza un motivo forte. JS "vanilla" compatto nello stile esistente: `$` = `querySelector`, funzioni piccole, oggetto globale `S`.
- **Commenti in italiano** che spiegano il *perché*, nello stile `/* … */` già usato.
- **Colori solo da variabili CSS** (`--bg`, `--panel`, `--line`, `--fg`, `--mute`, `--accent`, `--accent-ink`, `--bad`, `--star`).
- **Responsive.** Telefono: `@media (max-width:700px)`. Telefono in orizzontale: `@media (max-height:500px) and (min-width:701px)`. TV: regole `body.tv …`.
- **Telecomando.** Ogni nuovo elemento interattivo deve essere un `<button>` o un `<input>`, perché `focusables()` considera solo quelli. Indietro passa da `window.battvBack()`, che deve restituire `true` se ha chiuso qualcosa. Un nuovo riquadro va aggiunto alla `root` di `focusables()` e a `battvBack`.
- **Testo** semplice e diretto, pensato anche per il papà. Gli errori spiegano cosa fare.
- **Commit.** Titolo in italiano, breve e comprensibile da un utente, perché **diventa la voce dell'elenco novità**. Esempio: "Dirette sulla TV: flusso TS continuo, …". Autore usato finora: `Michele Razzi <mikraz@users.noreply.github.com>`. Il push va direttamente su `main`.
- Dopo ogni modifica visibile, aggiorna il README se serve.

## Come testare

**Web, logica e grafica.** Non ci sono test automatici. Per controllare la sintassi:

```bash
python3 -c "import re;s=open('index.html').read();open('/tmp/a.js','w').write('\n'.join(re.findall(r'<script>(.*?)</script>',s,re.S)))" && node --check /tmp/a.js
```

Per vedere la pagina si usa Playwright (Chromium) su `file://…/index.html`. Si simula l'accesso senza provider, preparando lo stato e chiamando `enterApp()`:

```js
S.mode='m'; S.items.live=[{name:'Rai 1',cat:'G',url:'http://x/1',type:'live'}];
S.items.vod=[]; S.items.series=[]; S.cats.live=[{id:'G',name:'G'}]; enterApp();
document.body.classList.add('tv'); // per la vista TV
```

Le chiamate a `api.github.com` si simulano con `page.route(...)`. Controlla almeno tre larghezze: 1100 px (PC/Tesla), 390 px (telefono) e la classe `tv`.

**Android.** In locale non c'è l'SDK: la compilazione la fa la GitHub Action, e controllarne l'esito è la verifica che il Kotlin compili:

```bash
gh api repos/mikraz/battv/actions/runs --jq '.workflow_runs[0] | .head_sha[0:7]+" "+.status+" "+(.conclusion//"")'
gh api repos/mikraz/battv/releases --jq '.[0].tag_name'
```

Il comportamento reale (telecomando, tastiera, ExoPlayer, Fire TV) si può verificare solo sul televisore: chiedi a Michele di provare e di riferire.

## Come pubblicare

- **Web**: push su `main`. GitHub Pages pubblica in 1–2 minuti su `https://mikraz.github.io/battv/`.
- **App**: lo stesso push, se tocca `index.html` o `android/`, avvia `apk.yml`, che pubblica la Release `apk-N` con `BatTV.apk`. Le app installate la propongono al prossimo avvio, oppure subito con "Aggiorna ora" dalla pastiglia `v.N`.
- **Installazione da zero sul box**: Downloader → `mikraz.github.io/battv/apk.html` → consentire l'installazione → Installa → inserire server, utente e password (nell'app non serve il ponte).
- **Ponte**: se cambia `worker.js`, va incollato a mano su Cloudflare (*Workers & Pages* → `iptv-ponte` → *Edit code* → *Deploy*), mantenendo la chiave reale.
