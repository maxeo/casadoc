# Formato casadoc, versione 1

Specifica del **casadoc** (`.casadoc`), un formato per i documenti vivi: appunti, liste di domande, promemoria, con
registrazioni audio e file allegati. Un casadoc è un archivio TAR compresso con Brotli dietro una firma di pochi byte: un
testo in Markdown (un sottoinsieme chiuso), un manifesto in JSON e, se servono, immagini, audio e allegati.

Lo leggono e lo scrivono l'app CasaDoc (`src/main/java/net/maxeo/casadoc/format/`) e lo strumento per il computer
`tools/casadoc.mjs` (crea e verifica). Le parole «deve», «non deve», «può» hanno il senso delle specifiche. I nomi dei campi
del manifesto sono in italiano e fanno parte del formato: non si traducono.

## 1. Scopo

- Un testo da leggere e aggiornare su tablet e telefono: titoli, elenchi, caselle da spuntare, citazioni, immagini.
- Un file solo, con dentro tutto quello che riguarda il documento: si scarica e si ricarica com'è.
- Aperto: chi non conosce un'aggiunta la conserva senza rompere il resto (§7).
- Sicuro da aprire: nessun HTML, nessuno script, nessun percorso fuori posto, nessun collegamento. Un file che non
  rispetta le regole si rifiuta intero, con il motivo.

## 2. Contenitore

| Byte | Contenuto |
|---|---|
| 0–7 | la firma: `CASADOC` in ASCII e uno zero (`43 41 53 41 44 4F 43 00`) |
| 8 | la versione del contenitore: `1` |
| da 9 | uno stream Brotli con un archivio TAR (ustar) |

- Si riconosce dai primi byte, non dall'estensione. Tipo MIME: `application/vnd.casa.casadoc`.
- La versione del contenitore è separata da quella del manifesto (§4): cambia solo se cambia l'involucro. Un lettore
  rifiuta un contenitore che non conosce.
- Nel TAR solo file normali e cartelle: niente collegamenti (simbolici o no), dispositivi o altri tipi. Nomi solo ASCII.
- Chi scrive usa Brotli a qualità 11 e finestra 24 sotto i 5 MB decompressi, qualità 5 sopra: l'audio e le foto sono già
  compressi, la qualità alta costerebbe minuti senza guadagno. Per una visita con audio basta la qualità 0. Chi legge
  accetta qualsiasi qualità.

## 3. Voci dell'archivio

| Voce | Contenuto |
|---|---|
| `casadoc.json` | il manifesto (§4), obbligatorio |
| `testo.md` | il testo in UTF-8 (§5), obbligatorio per la tipologia `appunti` |
| `images/<nome>` | immagini citate nel testo: `.jpg`, `.png`, `.webp` |
| `audio/<nome>` | registrazioni: `.webm`, `.ogg`, `.m4a`, `.mp3`, `.wav`, tutte nell'elenco `audio` del manifesto (le copie per l'ascolto di una visita stanno in `visit.json`, §8) |
| `attachments/<nome>` | allegati di qualsiasi tipo, tutti nell'elenco `allegati` del manifesto |
| `extensions/<nome>/…` | dati di un'aggiunta (§7): si conservano senza interpretarli |
| `<nome>.json` | dati in più di una tipologia (§8), nella radice: minuscole, cifre e trattini |

- I nomi dei file sono `[A-Za-z0-9][A-Za-z0-9._-]*`, al più 120 caratteri, senza `..`; `images/`, `audio/` e
  `attachments/` non hanno sottocartelle, `extensions/` al più 8 livelli.
- Le voci delle cartelle possono esserci o no. Niente voci ripetute (senza distinguere maiuscole e minuscole).

## 4. casadoc.json

Un oggetto JSON in UTF-8:

```json
{
  "formato": "casadoc",
  "versione": 1,
  "tipologia": "appunti",
  "titolo": "Domande per il sopralluogo",
  "data": "2026-12-18",
  "lingua": "it",
  "creato": "2026-12-18T10:00:00Z",
  "modificato": "2026-12-18T10:20:00+01:00",
  "audio": [
    { "id": "3f0c…", "file": "audio/3f0c….webm", "titolo": "Registrazione 1", "inizio": "2026-12-18T10:05:00+01:00", "durata_s": 754.2 }
  ],
  "allegati": [
    { "id": "b71e…", "file": "attachments/b71e….pdf", "titolo": "Planimetria di prova", "tipo": "application/pdf", "dimensione": 48213, "aggiunto": "2026-12-18T10:06:00+01:00" }
  ]
}
```

| Campo | Obbligatorio | Regola |
|---|---|---|
| `formato` | sì | la stringa `"casadoc"` |
| `versione` | sì | intero ≥ 1; la versione del formato (§9) |
| `tipologia` | no | che documento è (§8): `[a-z][a-z0-9-]*`, al più 40 caratteri; senza vale `"appunti"` |
| `titolo` | sì | testo, da 1 a 200 caratteri senza contare gli spazi in testa e in coda |
| `data` | no | il giorno del documento, `aaaa-mm-gg`, anche con l'ora: `aaaa-mm-ggThh:mm[:ss]`, ora locale senza fuso |
| `lingua` | no | codice della lingua del testo (BCP 47), es. `"it"` |
| `creato`, `modificato` | no | data e ora ISO 8601; `modificato` lo aggiorna ogni modifica |
| `audio` | no | elenco di `{id, file, titolo, inizio, durata_s}`: `file` in `audio/`, `inizio` ISO 8601, `durata_s` in secondi (≥ 0) |
| `allegati` | no | elenco di `{id, file, titolo, tipo, dimensione, aggiunto}`: `file` in `attachments/`, `tipo` MIME, `dimensione` in byte, `aggiunto` ISO 8601. Un video sostituito da una copia più leggera ha anche `ridotto`: `{dimensione_prima, quando}`, i byte dell'originale e quando è stato sostituito. Facoltativo `folder`: la cartella in cui l'allegato si mostra (sotto) |
| `richiede`, `usa` | no | elenchi di nomi di funzioni (§7) |

`id` è unico nel suo elenco (`[A-Za-z0-9][A-Za-z0-9-]*`, al più 64 caratteri; di solito un UUID), `titolo` va da 1 a 200
caratteri. Ogni file di `audio/` e `attachments/` è nel suo elenco, e ogni voce dell'elenco ha il suo file. Gli altri
campi, qui e dentro le voci degli elenchi, si ignorano e si conservano (§7).

**`folder` di un allegato**: un percorso relativo coi pezzi separati da `/`, es. `"folder": "Bollette/2026"`; senza, l'allegato sta in
cima. Serve solo a mostrare e a estrarre gli allegati in cartelle: nell'archivio il file sta comunque in `attachments/`. Due allegati
con lo stesso titolo in cartelle diverse vanno bene, e le cartelle vuote non si conservano. Al più 1000 caratteri e 32 livelli; niente
percorsi assoluti (`/…`, `C:/…`), pezzi vuoti, `.`, `..`, `\` o caratteri di controllo. È un dato di cui non fidarsi: se non
rispetta la regola l'allegato si mostra in cima, e l'archivio non si rifiuta. Non va in `richiede`: chi non lo conosce mostra gli
allegati tutti insieme.

## 5. testo.md: il sottoinsieme Markdown

UTF-8 (un BOM in testa si toglie), a capo `\n` o `\r\n`. Si riconoscono solo le forme qui sotto; **tutto il resto si
mostra come testo semplice**, carattere per carattere. L'**HTML grezzo non si interpreta mai**: `<script>`, `<img>`,
`<b>` scritti nel testo si vedono così come sono.

### Blocchi

Una riga vuota separa i blocchi.

| Forma | Risultato |
|---|---|
| `# Titolo`, `## Titolo`, `### Titolo` | titoli di tre livelli (il `#` seguito da uno spazio) |
| righe di testo di seguito | un paragrafo; un a capo dentro il paragrafo vale uno spazio |
| `---` (tre o più trattini, da soli sulla riga) | riga orizzontale |
| `- voce` (anche `* voce`) | elenco puntato |
| `1. voce` | elenco numerato (parte dal primo numero scritto) |
| `- [ ] voce`, `- [x] voce` | caselle da fare e fatte; un lettore può farle toccare |
| `> testo` | citazione; continua sulle righe con `>` e su quelle di seguito senza; dentro valgono gli stessi blocchi |

Una riga non vuota che non comincia un altro blocco continua la voce di elenco precedente. Le voci non si annidano.

```markdown
# Domande per il sopralluogo

Appunti presi **prima** dell'incontro.

## Da chiedere

- [ ] Quanto dura il lavoro?
- [x] Serve un permesso?

1. Portare il metro
2. Portare la planimetria

> Arrivare dieci minuti prima,
> con le chiavi.

---
```

### In linea

| Forma | Risultato |
|---|---|
| `**grassetto**` | grassetto |
| `*corsivo*` | corsivo |
| `++sottolineato++` | sottolineato |
| `~~barrato~~` | barrato |
| `==evidenziato==` | evidenziato |
| `[testo](https://…)` | collegamento, solo verso `http://`, `https://` e `mailto:`; con altri indirizzi resta il testo |
| `![testo alternativo](images/nome.webp)` | immagine, solo verso un file di `images/` dentro l'archivio; altrimenti resta il testo alternativo |
| `\*`, `\[`, `\\`… | il carattere così com'è (una barra rovesciata davanti a `` \ ` * _ [ ] ( ) # ! > + . ~ = - ``) |

Sottolineato, barrato ed evidenziato si sono aggiunti il 21/12/2026: un lettore di prima li mostra come testo, con i
segni, senza perdere niente. Un'immagine da sola in un paragrafo è una figura a tutta larghezza. Codice, tabelle, note, HTML, titoli sottolineati
con `===` e le altre forme di CommonMark non fanno parte della versione 1: si vedono come testo.

## 6. Sicurezza e limiti

All'apertura un lettore deve controllare tutto prima di usare il contenuto, e rifiutare il file intero se:

- mancano la firma o la versione del contenitore del §2, o Brotli e TAR sono rovinati;
- un nome contiene `..`, `\`, `:`, caratteri non ASCII o comincia con `/`;
- c'è una voce che non è un file normale o una cartella, una voce fuori da quelle del §3, o una voce ripetuta;
- un'immagine o un audio non è davvero del tipo della sua estensione (si guardano i primi byte);
- il manifesto non rispetta il §4, o gli elenchi non corrispondono ai file;
- `testo.md` non è UTF-8 valido, o un `.json` non è JSON (tranne `video.json` di un [video](#video): lì si mostrano le riprese);
- mancano `casadoc.json` o, per gli appunti, `testo.md`;
- la versione è più alta di quella che il lettore conosce (§9).

**Misure.** L'archivio, le registrazioni, gli allegati e il numero delle voci non hanno limiti: vanno letti e scritti a
pezzi, mai interi in memoria. Hanno un tetto solo le parti che si leggono in memoria o si mostrano nel testo: 1 MB per
`testo.md`, 1 MB per ogni JSON, 20 MB per testo, JSON e immagini insieme, contando i byte decompressi davvero.

**Allegati.** Il tipo dichiarato non fa fede: contano i primi byte. Un lettore sul web mostra solo foto (JPEG, PNG, WebP) e
video (MP4, WebM); tutto il resto, HTML e SVG compresi, lo fa scaricare (`Content-Disposition: attachment`, `nosniff`) senza
interpretarlo mai.

Chi mostra il testo deve escapare ogni carattere e ogni attributo (HTML non interpretato, collegamenti e immagini solo
come nel §5); i collegamenti si aprono in una finestra nuova con `rel="noopener noreferrer"`.

## 7. Estensioni e compatibilità

Il formato cresce senza rompere i file di prima né i lettori di prima.

- **Campi sconosciuti** del manifesto e delle voci degli elenchi: si ignorano e, riscrivendo il file, si **conservano**.
- **`extensions/<nome>/`** (`nome` in minuscolo, cifre e trattini): i dati di un'aggiunta. Chi non la conosce li conserva
  byte per byte, senza interpretarli.
- **`usa: ["nome", …]`**: le funzioni usate dal documento, solo per informazione.
- **`richiede: ["nome", …]`**: le funzioni senza le quali modificare il documento lo rovinerebbe. Se ce n'è una
  sconosciuta il documento si apre in **sola lettura**, con un avviso, e le modifiche si rifiutano. Copiarlo o
  esportarlo si può sempre.

Le funzioni definite oggi sono `caselle`, `audio`, `allegati`, `video` (solo in `usa`, per la tipologia `video`), `tracce` (un video con più
di una traccia sopra la A, o più di una di audio: §8) e `montaggio-2` (un video che usa le novità del montaggio della 0.4.14: §8). Un'aggiunta nuova prende un nome nuovo, mette i
suoi dati in `extensions/<nome>/` o in campi facoltativi, e si scrive in `richiede` solo se serve davvero.

## 8. Tipologie

`tipologia` dice come mostrare il documento. I dati propri di una tipologia stanno nel manifesto o in file JSON nella
radice dell'archivio.

| Tipologia | Stato | Contenuto |
|---|---|---|
| `appunti` | in uso, è quella predefinita | `testo.md` con caselle, registrazioni e allegati |
| `visita` | in uso, per lo scambio | una visita registrata: dialogo trascritto con interlocutori e tempi, riassunto, appunti, cose da fare, sezioni libere, audio facoltativo |
| `video` | in uso | un [video](#video) da montare: le riprese intere fra gli allegati, il montaggio in `video.json` |

Una tipologia che il lettore non conosce si mostra come gli appunti, senza modificarla, se c'è `testo.md`; altrimenti
come l'elenco dei suoi file.

### Visita

Un incontro registrato (una riunione, un sopralluogo, un colloquio), per scambiarlo o conservarlo. L'archivio ha **solo** queste voci: `casadoc.json`,
`visit.json` (obbligatorio), `testo.md` e `audio/`. Chi la
importa può non avere dove tenere altro: un archivio con immagini, allegati, `extensions/`, altri JSON o una funzione sconosciuta in `richiede` si rifiuta,
invece di perderne un pezzo in silenzio. I campi sconosciuti del manifesto e di `visit.json` si ignorano, e qui **non** si
conservano.

- `casadoc.json`: titolo, `data` con l'ora se si sa, `audio` con le registrazioni **originali** nell'ordine in cui si
  mostrano (`durata_s` 0 se non si sa). Senza registrazioni `audio` non c'è.
- `audio/`: gli originali e, se c'è, la **copia per l'ascolto** di ognuno (più leggera). Le copie non sono
  nell'elenco `audio`: le dice `listening` in `visit.json`. Senza copia si ascolta l'originale.
- `testo.md`: la visita da leggere (riassunto, appunti, cose da fare, sezioni, dialogo), per chi non conosce la tipologia.
  La fonte vera è `visit.json`: al caricamento il testo non si guarda.
- `visit.json`: tutto il resto, con i nomi dei campi in inglese.

```json
{
  "version": 2,
  "meetingType": "Sopralluogo",
  "summary": "La sala si ritinteggia, il pavimento resta. Si sceglie il colore entro la settimana.",
  "notes": ["La parete nord ha una crepa", "Il garage è libero dal lunedì"],
  "noteSources": [["t2"], []],
  "todos": [
    { "id": "d1", "text": "Scegliere il colore", "when": "2026-12-23T10:30", "done": false },
    { "id": "d2", "text": "Misurare la sala", "done": true }
  ],
  "sections": [
    { "title": "Decisioni", "symbol": "✅", "key": "decisions", "type": "list",
      "items": [{ "text": "Ritinteggiare la sala", "sources": ["t3"] }, { "text": "Tenere il pavimento" }] },
    { "title": "Accesso", "type": "text", "text": "Si entra dal cortile, dalle 8 alle 17." },
    { "title": "Preventivi", "symbol": "🧾", "type": "entries",
      "items": [
        { "title": "Vernice lavabile", "text": "Due mani, colore da scegliere", "date": "2026-12-18", "sources": ["t3"],
          "details": [
            { "key": "cost", "label": "Costo", "type": "money", "value": 1240.5 },
            { "label": "Litri", "type": "number", "value": 12.5 },
            { "label": "Consegna", "type": "date", "value": "2027-01-08" },
            { "value": "Colorificio Prova" }
          ] }
      ] }
  ],
  "people": [
    { "id": "tecnica", "name": "Bruna Neri", "role": "geometra", "color": "#138275",
      "voice": { "preferences": ["Isabella"], "gender": "f", "pitch": 1.1 } },
    { "id": "ada", "name": "Ada" }
  ],
  "turns": [
    { "id": "t1", "person": "tecnica", "audio": "recording-1", "start": 0, "end": 4.5,
      "clean": "Cominciamo dalla sala?", "verbatim": "Allora, ehm, cominciamo dalla sala?" },
    { "id": "t2", "person": "ada", "audio": "recording-2", "start": 0, "end": 3, "clean": "Sì, la parete nord ha una crepa." },
    { "id": "t3", "person": "tecnica", "audio": "recording-1", "start": 5, "end": 9, "clean": "Allora la ritinteggiamo con la vernice lavabile." }
  ],
  "listening": { "recording-1": "audio/listening-1.ogg" }
}
```

| Campo | Regola |
|---|---|
| `version` | obbligatorio: `2`, la versione di `visit.json`; un lettore apre anche la [1](#versione-1) e rifiuta le altre |
| `meetingType` | il tipo d'incontro, al più 300 caratteri |
| `summary` | il riassunto, al più 20.000 caratteri |
| `notes` | elenco di testi non vuoti, al più 20.000 caratteri l'uno |
| `noteSources` | per ogni voce di `notes`, nello stesso ordine, gli id dei `turns` in cui se ne parla; `[]` se non si sa |
| `todos` | `{id, text, when?, done?, sources?}`: `when` è un giorno o un giorno con l'ora, ora locale senza fuso; senza `done` è da fare; `sources` sono gli id dei `turns` in cui se ne parla |
| `sections` | al più 30 sezioni, nell'ordine in cui si mostrano: vedi [Sezioni](#sezioni) |
| `people` | chi parla: `{id, name, role?, color?, voice?}`; `color` è `#rrggbb`; `voice` `{preferences?, gender?, pitch?}` serve alla voce sintetica |
| `turns` | il dialogo: `{id, person, audio?, start, end, clean?, verbatim?}`; `person` è un `id` di `people`; tempi in secondi dall'inizio della sua registrazione, `end` ≥ `start`, uguali se la fine non si sa; `clean` è il testo ripulito, `verbatim` quello fedele, al più 20.000 caratteri |
| `listening` | da `id` di un audio del manifesto a file in `audio/`: la copia per l'ascolto |

Tutto è facoltativo tranne `version`; un elenco vuoto vale come assente. Gli `id` sono `[A-Za-z0-9][A-Za-z0-9_-]*`, al più
64 caratteri, unici nel loro elenco.

#### Sezioni

Quello che non è riassunto, appunti o cose da fare sta in sezioni, coi titoli scritti nel documento. Il lettore sa com'è fatta una
sezione, non di che cosa parla. Una sezione è `{title, symbol?, key?, type, …}`:

| Campo | Regola |
|---|---|
| `title` | obbligatorio, su una riga, al più 80 caratteri |
| `symbol` | una sola emoji, mostrata accanto al titolo; senza, un'icona neutra |
| `key` | `[A-Za-z0-9][A-Za-z0-9_-]{0,63}`, unico fra le sezioni: serve a chi ha scritto il file per ritrovare la sua sezione, gli altri non lo interpretano |
| `type` | obbligatorio: `text`, `list` o `entries`; un altro tipo è un errore |

- `text`: il campo `text`, non vuoto, al più 20.000 caratteri.
- `list`: `items`, al più 200 `{text, sources?}`; `text` non vuoto, al più 20.000 caratteri.
- `entries`: `items`, al più 200 `{title, text?, date?, details?, sources?}`; `title` non vuoto, al più 200 caratteri, `text` al più
  20.000, `date` un giorno `aaaa-mm-gg`.
- `details`: al più 12 `{key?, label?, type?, value}`. `label`, su una riga e al più 40 caratteri, sta prima del valore; `key` come
  quello delle sezioni, unico nella voce. `value` dipende da `type`: `text` (predefinito) una riga di al più 120 caratteri, `date` un
  giorno `aaaa-mm-gg`, `number` un numero, `money` un numero in euro. Date, numeri e importi li scrive il lettore nella lingua di chi
  legge: un anno o un codice sono testi, non numeri.
- `sources` come nelle cose da fare. Una sezione con `items` vuoto vale come assente.

Un'emoji è una di queste sequenze, così ogni lettore accetta le stesse: due indicatori regionali (`U+1F1E6`–`U+1F1FF`, una bandiera);
una cifra, `#` o `*`, con o senza `U+FE0F`, e `U+20E3`; da uno a otto segni uniti da `U+200D`. Un segno è un carattere fra
`U+00A9`, `U+00AE`, `U+203C`, `U+2049`, `U+2122`, `U+2139`, `U+2194`–`21AA`, `U+231A`–`23FF`, `U+24C2`, `U+25AA`–`25FE`,
`U+2600`–`27BF`, `U+2934`, `U+2935`, `U+2B05`–`2B55`, `U+3030`, `U+303D`, `U+3297`, `U+3299`, `U+1F000`–`1F1E5` e
`U+1F200`–`1FAFF`; può seguirlo `U+FE0F` o un tono della pelle (`U+1F3FB`–`1F3FF`), poi da 1 a 10 caratteri fra `U+E0020` e
`U+E007E` chiusi da `U+E007F`.

#### Versione 1

I file con `"version": 1` si leggono ancora, ma non si scrivono più. Sono uguali, senza `sections` e con tre elenchi fissi, che si
mostrano come sezioni; aprirli o spuntare una cosa da fare non li porta alla versione 2.

| Campo | Regola |
|---|---|
| `medicines` | `{name, decision?, sources?}`: nome al più 200 caratteri, decisione al più 20.000 |
| `vaccinations` | al più 50 `{date, vaccine, dose?, booster?, batch?}`: giorni `aaaa-mm-gg`, `booster` non prima di `date`; testi su una riga, al più 80, 40 e 40 caratteri |
| `works` | al più 50 `{date, kind, description, km?, cost?, where?, next?}`: `kind` uno fra `tagliando`, `revisione`, `riparazione`, `gomme`, `visita`, `vaccino`, `trattamento`, `altro`; descrizione al più 120 caratteri, luogo 60; `km` intero, al più 10.000.000; `next` non prima di `date` |

In una versione i campi dell'altra sono campi sconosciuti: si ignorano.

#### Audio e dialogo

**Più audio.** Una visita può avere più registrazioni. `turns[].audio` è l'`id` dell'audio nel manifesto: obbligatorio se
sono più d'una, facoltativo con una sola. La vista mostra il selettore **Flusso audio**, che cambia lettore e interventi;
con una registrazione o nessuna il selettore non c'è.

**Collegamenti all'audio.** `noteSources` e i `sources` di cose da fare e voci delle sezioni portano una voce al punto della registrazione in
cui se ne parla.

- **Chi scrive** mette solo id di `turns`, per ogni voce di una registrazione sola, e in `noteSources` tanti elenchi quanti
  sono gli appunti. Un collegamento incerto non si scrive.
- **Chi legge** ignora gli id sconosciuti, e tutto `noteSources` se la lunghezza non è quella di `notes`: meglio nessun
  collegamento che collegamenti spostati di una riga. Un tipo sbagliato resta un errore, come negli altri campi.

Il passaggio da ascoltare si ricava così, uguale per tutti; la funzione è `visit-view/src/passages.mjs` e gli esempi sono in
`visit-view/test/passages.json`:

1. Si tengono gli id che esistono, una volta sola. Con una registrazione gli interventi sono tutti suoi, anche senza `audio`; con più
   d'una vale il loro `audio`; con nessuna non c'è niente da ascoltare.
2. Se gli id toccano più registrazioni vale la prima nell'ordine del manifesto; gli altri interventi si lasciano.
3. Un intervento finisce a `end`, se è maggiore di `start`; se no dove comincia il primo che, nella stessa registrazione, comincia
   strettamente dopo, qualunque sia l'ordine nel file; se no alla fine della registrazione, se la durata si sa ed è maggiore di
   `start`; se no si lascia. Un tempo non finito vale come non saputo; se è `start`, l'intervento si lascia.
4. In ordine di tempo, due interventi citati diventano un tratto solo se si toccano, si sovrappongono o distano al più 1,5
   secondi, ma non se nella pausa si sente, anche in parte, un intervento non citato. I tratti si ascoltano di seguito.
5. In evidenza c'è, fra i citati in corso, l'ultimo cominciato; nelle pause l'ultimo finito; prima dell'inizio del passaggio il primo
   intervento. Un intervento conta come in corso già 0,05 secondi prima di `start`, perché il tempo del lettore arriva a scatti.

`casadoc.mjs verifica` avvisa dei collegamenti che chi legge ignorerebbe. Un lettore che non conosce questi campi li ignora.

**Dialogo da solo.** Il solo dialogo, nella versione che si sta guardando, si può dare come testo o come JSON:

```json
{
  "formato": "casa-dialogo",
  "versione": 1,
  "titolo": "Sopralluogo in sala",
  "data": "2026-11-14T09:08",
  "dialogo": "fedele",
  "persone": [{ "id": "tecnica", "nome": "Bruna Neri" }],
  "interventi": [{ "inizio_s": 0, "fine_s": 5, "persona": "tecnica", "nome": "Bruna Neri", "testo": "Buongiorno." }]
}
```

`dialogo` è `"ripulito"` o `"fedele"`; i tempi sono in secondi dall'inizio dell'audio; `nome` ripete quello della
persona, per chi legge gli interventi da soli. Con più registrazioni ci sono anche `registrazioni` (`[{id, titolo,
inizio}]`) e, in ogni intervento, `audio` con l'`id` della sua. La versione in testo ha titolo, data e versione in testa,
poi una riga `[mm:ss] Nome: testo` per intervento; con più registrazioni un pezzo per ognuna, sotto il suo titolo.

### Video

Un video con tutto quello che serve per rimontarlo. Chi conosce la tipologia lo mostra montato e lascia cambiare il montaggio; gli
altri mostrano `testo.md` e gli allegati, da guardare uno per uno.

- `casadoc.json`: `"tipologia": "video"`, `"usa": ["video"]`, e in `allegati` ogni ripresa, foto e musica: **intere**, una volta sola
  anche se nel montaggio ne compaiono più pezzi.
- `video.json`: il montaggio, coi nomi dei campi in inglese. I file si dicono con l'`id` del loro allegato, mai con un percorso.
- `testo.md`: il titolo e due righe che dicono che cos'è, per chi non conosce la tipologia. Il montaggio vero è `video.json`.
- `images/cover.jpg`: un fotogramma, l'immagine del documento. Può mancare.

```json
{
  "version": 1,
  "cover": "images/cover.jpg",
  "clips": [
    {
      "id": "c1", "source": "take-1", "start": 0, "end": 4000000,
      "second": {
        "source": "take-2", "offset": -42700, "layout": "inset", "x": 0.78, "y": 0.28, "size": 0.32, "shape": "circle", "border": "white",
        "moves": [{ "at": 2000000, "look": { "layout": "halves" } }]
      },
      "effects": [{ "kind": "sepia", "start": 1000000, "end": 2500000 }],
      "sound": { "gain": -3.5, "voice": true }
    },
    { "id": "c2", "source": "take-1", "start": 6000000, "end": 9000000, "transition": { "kind": "dissolve", "length": 500000 },
      "framing": { "initial": { "x": 0.5, "y": 0.5, "zoom": 1 }, "moves": [{ "at": 7000000, "framing": { "x": 0.4, "y": 0.5, "zoom": 1.8 } }] } },
    { "id": "c3", "source": "photo-1", "start": 0, "end": 3000000, "still": true }
  ],
  "overlays": [
    { "id": "o1", "source": "take-2", "at": 4500000, "start": 0, "end": 2000000, "layout": "inset", "x": 0.5, "y": 0.4, "size": 0.4, "shape": "circle",
      "border": "none", "feather": 0.3, "opacity": 0.9, "sound": { "gain": -6 } }
  ],
  "titles": [{ "id": "t1", "text": "La sala, prima e dopo", "start": 0, "end": 2000000, "x": 0.5, "y": 0.85 }],
  "sounds": [{ "id": "s1", "source": "music-1", "at": 0, "start": 0, "end": 10000000, "gain": -12, "duck": true }]
}
```

I tempi sono **microsecondi**, numeri interi fino a diecimila miliardi (10¹³). Un tratto va da `start` a `end`, con `end` maggiore di `start`
e `start` da 0. Posizioni e misure sono parti dell'immagine, da 0 a 1.

| Campo | Regola |
|---|---|
| `version` | obbligatorio: `1`, la versione di `video.json` |
| `cover` | l'immagine del documento, in `images/` |
| `clips` | obbligatorio: i pezzi, uno dopo l'altro: `{id, source, start, end, still?, second?, effects?, transition?, sound?, framing?, made?, speed?, zones?, patches?, keep?}`. Il tratto è nei tempi del file; per una foto (`still`) conta solo quanto dura |
| `clips[].second` | l'altra ripresa, senza audio: `{source, offset, moves?, effects?, zones?, keep?}` e una disposizione. L'istante t del file del pezzo è l'istante t + `offset` di questo. `moves` `{at, look}` la cambia dall'istante `at` del file del pezzo. `effects` sono gli effetti di questa ripresa, nei tempi del file del pezzo; se manca valgono quelli del pezzo |
| `overlays` | i pezzi sopra la striscia A: `{id, source, at, start, end, still?, moves?, effects?, sound?, track?, made?, speed?, zones?, patches?, keep?}` e una disposizione, riferita a quello che c'è sotto. `at` è dove comincia nel montaggio; il tratto, `moves` ed `effects` sono nei tempi del suo file. `track` è la traccia, un intero da 1; se manca è 1, la B. La più alta sta sopra, e non c'è un numero massimo. Nella stessa traccia non si sovrappongono; nella B nemmeno alle riprese con `second`. Quello che va oltre la fine dei `clips` non si vede |
| `hiddenFirst`, `hiddenSecond`, `mutedFirst` | `true` se la striscia A, o la B, non si vede, e se non si sente l'audio di A: nell'editor e nel video esportato |
| `hiddenTracks`, `mutedTracks`, `mutedSounds` | elenchi di numeri, solo se servono: le tracce di `overlays` che non si vedono (per la B c'è `hiddenSecond`), quelle che non si sentono, e le tracce di `sounds` che non si sentono |
| disposizione | `layout` `inset`, `halves`, `first` o `second`; `x`, `y` centro del riquadro, che può uscire dai bordi; `size` da 0,18 a 5; `shape` `tall`, `square` o `circle`; `corner` gli angoli; `border` `none`, `white` o `accent`; `swapped` scambia le due; `first` e `other` le loro inquadrature; con `halves`, `split` da 0,15 a 0,85 è dove passa la linea (0,5 a metà) lungo la sua perpendicolare, e `tilt` di quanti gradi è girata in senso orario, anche più di un giro; `feather` da 0 a 1 è quanto sfuma il bordo del riquadro, o la linea fra le due metà (0 netto; con la sfumatura il bordo colorato non si vede); `opacity` da 0 a 1 quanto è pieno il riquadro (1 del tutto) |
| inquadratura | `{x, y, zoom}`: il punto al centro e l'ingrandimento, da 1 a 4 |
| `clips[].framing` | l'inquadratura del pezzo: `{initial, moves}`, con `moves` `{at, framing}` nei tempi del file |
| `effects`, di un pezzo di `clips`, di `overlays` o di `second` | `{kind, start, end, amount?, tuning?, key?, grade?, style?, size?}` nei tempi del file. `kind`: `gray`, `sepia`, `brighter`, `vivid`, `film`, `blur`, `color`, `sharpen`, `glow`, `vignette`, `mosaic`, `grain`, `split` (colori sdoppiati), `key` (toglie un colore), `grade` (le regolazioni del colore delle foto) o `style` (un disegno). `amount` è l'intensità, da 0 a 1; se manca, 1. In un istante ne vale uno per tipo |
| `effects[].grade` | solo per `grade`: le regolazioni, da fare nell'ordine in cui sono scritte, una per tipo. Ognuna è `{kind, …, strength?}`: `strength` è quanto si vede, da 0 a 1; se manca, 1. `kind` e il resto: `light` `{light, contrast, shadows, highlights, saturation, warmth}` da -1 a 1; `levels` `{ranges}`, per tutto, rosso, verde e blu `[nero, gamma, bianco, nero in uscita, bianco in uscita]`; `curves` `{curves}`, per tutto, rosso, verde e blu i punti `[x, y]` da 0 a 255; `hue` `{all, each, bands, colorize?}` con `[tinta, saturazione, luminosità]`, i sei colori e per ognuno i quattro gradi della sua banda; `balance` `{tones, keepLight}`, per ombre, mezzi toni e luci tre valori da -100 a 100; `gray` `{each, tint?}`, sei valori per i sei colori e il colore `0xRRGGBB` scritto come numero; `exposure` `{exposure, offset, gamma}`; `mixer` `{rows}`, tre righe di rosso, verde, blu e costante in percento; `filter` `{mood}`: `VIVID`, `WARM`, `COLD`, `GOLDEN`, `PASTEL`, `FADED`, `VINTAGE`, `CINEMA`, `DRAMA`, `NIGHT`, `SEPIA`, `MONO`, `NOIR` o `SILVER`. Si applicano dopo gli altri colori |
| `effects[].style`, `effects[].size` | solo per `style`: `dots` (retino), `sketch` (matita), `poster` (pochi toni) o `mosaic` (tessere), e quanto sono grandi i pezzi, da 0 a 1; se manca, 0.3 |
| `effects[].tuning` | solo per `color`: `{brightness, contrast, saturation, warmth}`, da -1 a 1; quello che manca è 0, cioè com'era |
| `effects[].key` | solo per `key`: `{color, tolerance, softness, spill}`: il colore `#rrggbb` che diventa trasparente, quanto gli si può essere lontani, quanto sfuma il bordo e quanto si toglie il riflesso, da 0 a 1. Vale per la ripresa che sta davanti: quella nel riquadro, o l'altra ripresa con `second`; negli `overlays` toglie il colore solo da quel pezzo, quando è davanti. Sotto si vede quello che c'è nelle tracce più basse, o la prima ripresa. Altrove non fa niente |
| `clips[].transition` | il passaggio dal pezzo prima, a cavallo del taglio: `{kind, length}`, `dissolve`, `black`, `wipe`, `streak`, `flash` o `blur` |
| `clips[].sound` | `{gain, muted?, clean?, voice?}`: volume da −60 a 24 decibel, muto, meno rumore, voce più chiara |
| `made`, di un pezzo di `clips` o di `overlays` | solo con `still`: la foto è stata cambiata nell'editor avanzato. `{original, layers}` sono gli `id` di due allegati: la foto di partenza, intatta, e il file coi livelli da cui si riprende. `source` è il risultato, e basta lui per mostrare il montaggio. Se manca un campo o non si capisce, `made` si ignora |
| `titles` | le scritte: `{id, text, start, end, x, y, style?, caption?}`, nei tempi del montaggio, al più 20.000 caratteri; `x` e `y` sono il centro. Senza `style` sono bianche, in grassetto, con l’ombra e centrate. `style`: `size` (da 0,5 a 2,5 volte la misura di sempre, che è il 7,5% del lato corto), `color` (`0xRRGGBB` scritto come numero), `back` (`none`, `shadow`, `box`), `bold`, `align` (`left`, `center`, `right`); quello che manca è come di sempre. `caption: true`: viene da un file di sottotitoli |
| `fadeIn`, `fadeOut` | solo se servono: in quanti microsecondi il video compare dal nero e ci ritorna, immagine e audio, da 0 a 10.000.000. Vedi le novità del montaggio |
| `sounds` | gli audio sotto il video: `{id, source, at, start, end, gain, duck?, track?, recorded?, clean?, voice?, fadeIn?, fadeOut?}`: `fadeIn` e `fadeOut` sfumano l'inizio e la fine di quell'audio soltanto, in microsecondi, da 0 a 10.000.000; il tratto è nei tempi del file, `at` è dove comincia nel montaggio; con `duck` si abbassa quando qualcuno parla. `recorded` è una voce registrata guardando il montaggio: gli audio con `duck` si abbassano anche sotto di lei, e lei mai. `clean` e `voice` come in `clips[].sound`. `track` è la traccia, un intero da 1; se manca è 1. Due che si sovrappongono nella stessa traccia, come nei file di prima, si leggono lo stesso: chi legge ne sposta uno nella prima traccia libera |
| `unused` | gli `id` degli allegati che il montaggio ha appena smesso di usare: servono ad annullare finché l'editor è aperto, poi si tolgono |

Gli `id` di `clips`, `overlays`, `titles` e `sounds` sono unici nel loro elenco.

**Tracce.** `track` si scrive solo se è maggiore di 1: con una traccia B e una di audio il file è quello di sempre. Se anche un solo pezzo o audio ha
una `track` maggiore di 1 il manifesto deve dire `richiede: ["tracce"]`, e si toglie quando non serve più: una versione che non le conosce
metterebbe tutto sulla B e, salvando, perderebbe dei pezzi, invece così apre il documento in sola lettura. Fra i numeri non restano buchi: una
traccia vuota non esiste, tranne la B.

**Novità del montaggio.** I campi di `video.json` nati nella 0.4.14 sono facoltativi e si scrivono solo se servono. Se il montaggio ne usa anche uno
solo il manifesto deve dire `richiede: ["montaggio-2"]`, e si toglie quando non serve più: una versione che non li conosce li salterebbe e, salvando,
li perderebbe, invece così apre il documento in sola lettura. Il nome è uno per tutti. Lo richiedono:

- `shape`, la forma del video: `vertical` (9:16), `square` (1:1), `portrait` (4:5) o `horizontal` (16:9); se manca è quella del primo pezzo. Il lato corto resta quello che avrebbe, e il lato lungo non supera 3840 punti.
- `fill: true`: i pezzi a tutto schermo riempiono il fotogramma tagliando i lati, invece di starci interi con le bande. Le inquadrature fatte a mano (`framing`, disposizioni) vincono.
- `turn` (`90`, `180` o `270` gradi in senso orario) e `mirror: true` (poi specchiato da sinistra a destra), di un pezzo di `clips` o di `overlays`: il primo passaggio, sopra il giro che il file dichiara di suo. Valgono anche per l'altra ripresa di `second`. Inquadrature e movimenti sono riferiti all'immagine già dritta.
- `made`, di una foto cambiata nell'editor avanzato.
- `speed`, di una ripresa di `clips` o di `overlays`, anche per la sua `second`: quante volte va più veloce, da `0.25` a `4`; se manca, `1`. Conta fino ai millesimi. `start`, `end`, `moves`, `effects` e `framing` restano nei tempi del file; `at`, le scritte e la durata della transizione sono in quelli del montaggio. Il pezzo dura `(end − start) × 1000 ÷ millesimi`, arrotondato per difetto al microsecondo, con `millesimi = speed × 1000`. Il tono dell'audio non cambia.
- `style` o `caption` di una scritta.
- `zones`, le zone nascoste di un pezzo di `clips`, della sua `second` o di `overlays`, al più 8: `{id, start, end, kind, shape, points, keys}`.
  - `kind`: `cover` (colore pieno), `pixels` o `blur`. Con questi due i colori vengono solo da intorno alla zona: quello che c'è sotto non si deve poter ricostruire.
  - `start` ed `end` sono nei tempi del file del pezzo, anche per la `second` (come i suoi `effects`), e possono uscire dal suo tratto. Una zona che arriva a un bordo del pezzo copre anche il fotogramma a cavallo.
  - `shape`: `oval`, `rectangle` o `free`. `points` è la forma intorno al suo centro, coi numeri di seguito, x e y: metà larghezza e metà altezza per le prime due, 32 punti lungo il bordo per `free`.
  - `keys` `{at, x, y, scale, turn, points?}`, almeno una: il centro, quante volte più grande e di quanti gradi girata in senso orario all'istante `at` del file; `points` se lì la forma non è quella della zona. Fra due la forma va dall'una all'altra in linea retta, girando per la via più breve; prima della prima e dopo l'ultima sta ferma.
  - Le misure vanno da 0 a 1 dell'immagine già dritta (dopo `turn` e `mirror`), larghezza e altezza ognuna per conto suo. La zona si disegna prima di effetti, inquadrature e passaggi.
  - Gli allegati restano le riprese intere, **senza le zone**: per nasconderle davvero si esporta il video.
- `patches`, i fotogrammi ritoccati di una ripresa di `clips` o di `overlays`, al più 8, dal primo fatto: `{id, source, at, start, end, seen?}`. La `second` non ne ha.
  - `source` è un'immagine PNG con la forma della ripresa come la dichiara il file (prima di `turn` e `mirror`, che la girano con lei), trasparente dove non è cambiato niente. Sta ferma sui fotogrammi da `start`, compreso, a `end`, escluso, nei tempi del file.
  - Si disegna prima delle `zones` e di tutto il resto: una zona nascosta copre anche il ritocco.
  - `at` è il fotogramma da cui viene, `seen` quelli degli altri ritocchi che ci si vedevano sopra. Dove una zona, a uno di quegli istanti, copriva qualcosa, il ritocco è trasparente; e finché si vede una zona che a uno di quegli istanti non c'era, il ritocco non si disegna. Se no farebbe rivedere, da fermo, quello che la zona copre mentre si muove.
- `keep`, la sola parte che si vede di un pezzo di `clips`, della sua `second` o di `overlays`: `{shape, points, keys, soft}`.
  - `shape`, `points` e `keys` sono come in `zones`, coi tempi del file del pezzo. Ce n'è una sola per ripresa e vale per tutto il pezzo.
  - `soft`, obbligatorio, da 0 a 1: quanto sfuma il bordo, verso l'interno, sulla metà del lato corto della forma. Fuori dalla forma non si vede mai niente, nemmeno le bande.
  - Fuori la ripresa è trasparente e si vede quello che ha sotto, se sta davanti come per `key`; dove sotto non c'è niente, come nella striscia A, è nero.
  - Si applica dopo le `zones` e gli effetti e prima di inquadrature e passaggi: una zona nascosta copre anche dentro la parte tenuta.
- `fadeIn` e `fadeOut`, del montaggio o di un audio di `sounds`. Quella del montaggio copre tutto, tracce di `overlays` e scritte comprese, e vale anche sul suono mescolato. L'immagine e il suono cambiano in linea retta: dal nero (o dal silenzio) all'inizio, e l'ultimo fotogramma è nero. Se le due insieme non stanno nella durata si accorciano in proporzione, così non si accavallano.
- `second` di un pezzo con `still`: un fermo immagine di due riprese, dove anche l'altra è una foto.

**Chi legge.** I limiti sono quelli del §6: gli allegati, riprese comprese, non ne hanno; `video.json` sta in 1 MB. Un effetto o una
transizione che non conosce si salta; una zona nascosta no: se non si capisce, tutto il montaggio non si legge, perché saltandola si vedrebbe
quello che copre. Lo stesso vale per `keep`: si vedrebbe quello che era rimasto fuori. Un effetto, una scritta o un audio con tempi impossibili anche. Se un pezzo cita un allegato che non
c'è, il suo tratto resta, senza immagine. Se `video.json` manca, non è JSON, è di un'altra versione o ha un pezzo sbagliato, il documento
**si apre lo stesso** in sola lettura, col testo e le riprese fra gli allegati.

**Chi scrive** conserva i campi sconosciuti di primo livello, non cita allegati che non ci sono e non lascia allegati che nessuno usa.
`casadoc.mjs verifica` è più severo di chi legge: un `video.json` che non rispetta la tabella è un errore.

## 9. Versionamento

- `versione` dice con quale versione del formato è scritto il manifesto. Questa è la **1**.
- Un lettore che conosce le versioni fino a N apre i file con `versione` ≤ N e **rifiuta** quelli con `versione` > N, con
  un messaggio chiaro. Non prova a indovinare: una versione nuova può cambiare il significato di quello che c'è già.
- Campi facoltativi, tipologie, funzioni ed estensioni nuove non cambiano la versione: ci pensano il §7 e il §8.
- Chi scrive usa la versione più bassa che basta per quello che scrive.

## 10. Creare un casadoc

Con lo strumento del PC (Node, senza dipendenze):

```bash
node tools/casadoc.mjs crea domande.md --titolo "Domande per il sopralluogo" --data 2026-12-18 --immagini immagini --allegati allegati -o domande.casadoc
node tools/casadoc.mjs crea visit.json --tipologia visita --titolo "Sopralluogo in sala" --data 2026-12-18 --testo testo.md -o sopralluogo.casadoc
node tools/casadoc.mjs verifica domande.casadoc
```

- `crea` legge il testo (UTF-8), mette in `images/` i file `.jpg`, `.png`, `.webp` di `--immagini` e in `attachments/`
  quelli di `--allegati` (il nome del file diventa il titolo), scrive il manifesto e controlla il risultato con le stesse
  regole dell'apertura prima di scriverlo. `--tipologia` per una tipologia diversa da `appunti`.
- Con `--tipologia visita` legge un `visit.json` in versione 2 e, con `--testo`, il suo `testo.md`: una visita senza registrazioni.
- `verifica` applica le regole del §6 e avvisa di quello che si vedrà come testo semplice: righe con HTML,
  collegamenti non ammessi, immagini citate ma non nell'archivio. Di una visita controlla anche `visit.json` (§8), con le
  stesse regole, e dice quanti interventi, appunti, cose da fare e sezioni contiene. Di un video controlla `video.json`.
- Le registrazioni si aggiungono dall'app, che fa anche i video.
