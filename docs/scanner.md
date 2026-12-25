# Scanner di documenti

La ripresa la fa lo scanner di Google (ML Kit Document Scanner), che sta nei servizi di Google del telefono: CasaDoc non chiede la
fotocamera. Dalle pagine in poi è tutto nostro: `PhotoPdfMaking` le tiene, `PagesSaving` le mette al loro posto, `pdf/PhotoPdf.kt` fa il PDF
e `pdf/HiddenText.kt` ci mette sotto il testo riconosciuto.

## Peso

A4 inventato di 2480 × 3508 punti, portato a 2339 punti di lato lungo (200 per pollice). Emulatore Android 15, 25/12/2026.

| Pagina | qualità 60 | **qualità 75** | qualità 85 |
|---|---|---|---|
| ripulita, fondo bianco | 315 KB | **383 KB** | 466 KB |
| come una foto, con ombra e grana | 321 KB | **457 KB** | 656 KB |

| PDF col testo | 1 pagina | 10 pagine | 30 pagine |
|---|---|---|---|
| ripulite | 388 KB | 3,8 MB | 11,4 MB |
| come foto | 462 KB | 4,5 MB | 13,5 MB |

Si usa 75. Il testo si riconosce prima di comprimere, quindi la qualità non lo tocca. La memoria non cresce con le pagine: 138 MB sia con 10
sia con 30, perché se ne apre una per volta. Quasi tutto il tempo è riconoscimento: 4-6 secondi a pagina sull'emulatore, sul telefono da misurare.

## Che cosa non si perde

Le pagine si copiano in `files/shots/pages` e l'elenco si scrive a ogni cambiamento, comprese quelle ancora da copiare. Se l'app muore si
ritrovano alla riapertura; si buttano solo quando il file è salvato o si lascia perdere.

## Da provare su un telefono vero

Senza la schermata di Google le prove (`ScanDeviceTest`) partono da pagine finte. Restano da vedere:

1. lo scaricamento al primo uso, con l'avanzamento, e l'apertura da sola alla fine;
2. la ripresa di più pagine, e quanti punti hanno le immagini che tornano;
3. la chiusura dell'app con lo scanner davanti (Opzioni sviluppatore, «Non conservare attività»): al ritorno le pagine devono arrivare;
4. la ricerca e la lettura ad alta voce su un foglio vero, e i secondi per pagina.

`./gradlew assembleDebug assembleDebugAndroidTest`, poi `am instrument` su `ScanDeviceTest` con `-s emulator-…`. Le prove svuotano la libreria
dell'app di debug: mai su un telefono con documenti veri.
