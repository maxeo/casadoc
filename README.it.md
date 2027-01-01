# CasaDoc

*[Read in English](README.md)*

Un gestore di file per Android con i visori già dentro, e una libreria privata per appunti, registrazioni e documenti. Tocchi un file e si
apre lì. Non chiede account, non ha pubblicità né statistiche.

- **Che cosa apre**: PDF (anche da compilare e firmare), documenti d'ufficio, libri, email, testi e codice, foto, video, audio, archivi,
  modelli 3D. I testi, il Markdown e i CSV si modificano.
- **Fotocamera**: foto e video con griglia, livella, timer, raffica e accelerato. Dove il telefono lo permette, anche comandi manuali, notte, HDR,
  ritratto, rallentatore e due fotocamere insieme. CasaDoc usa la fotocamera solo mentre la sua schermata è aperta. I video registrati da
  Strumenti restano sul telefono in `Movies/CasaDoc`; niente viene inviato a nessuno.
- **Editor video**: più tracce video e audio, tagli, effetti, transizioni, testi, due fotocamere, musica, riduzione del rumore e la tua voce
  registrata mentre guardi, tutto sul telefono. Nasconde volti e targhe mentre si muovono, e fa di foto e riprese un video pronto.
- **Editor foto**: livelli, maschere, selezioni, regolazioni, cerotto e timbro, testi e forme. Apre e salva PSD, OpenRaster, GIMP e Krita coi
  loro livelli. Scontorna quello che tocchi, nasconde i dati privati e fa collage.
- **Codici**: legge e crea codici QR e a barre.
- **Conversioni**: documenti, foto, libri, tabelle, video, audio e archivi in altri formati.
- **Scanner**: i fogli diventano un PDF col testo da cercare, o immagini. Usa i servizi di Google del telefono; senza, bastano le foto.
- **Libreria**: file, appunti con caselle, foto e registrazioni, in cartelle. Il formato `.casadoc` è [aperto](docs/casadoc-format.md).
- **Cassaforte**: una cartella della libreria coi documenti cifrati, che si apre con l'impronta, il volto o il PIN ([come](docs/vault-format.md)).
- **Copie di sicurezza**: tutta la libreria in un file, anche in automatico, sul telefono o su un server, e se vuoi con una password.
- **Server e cloud**: aggiungi i tuoi collegamenti e ne sfogli, apri, modifichi e copi i file come quelli del telefono.
- **Taglio degli audio**: dividi, tieni o togli una parte, sposta, volume e sfumature. L'originale non cambia mai.
- **Dal computer**: i file del telefono in un browser sulla stessa rete, senza cavo. Si aprono senza scaricarli, si modificano testi, tabelle, foto,
  video e audio, si caricano cartelle intere. Da un altro telefono o da un tablet si usa l'app intera. È spento finché non lo accendi; il
  collegamento non è cifrato, e la Cassaforte, le impostazioni e le copie di sicurezza non si raggiungono mai.
- **Testo e voce**: riconosce il testo nelle immagini e legge i documenti ad alta voce, evidenziando la parola.

Che cosa succede ai tuoi dati è scritto nell'[informativa](store/privacy/it.md).

**Installare**: Android 10 o successivo, a 64 bit. Si scarica l'APK dalla pagina delle release, si confronta l'impronta SHA-256 e lo si apre
sul telefono. Disinstallando l'app si cancella la sua libreria, a meno di dire ad Android di tenerne i dati: prima fai una copia di sicurezza.

**Compilare**: JDK 17 e Android SDK, poi `./gradlew testDebugUnitTest assembleDebug`. Il resto è in
[docs/development.md](docs/development.md) (in inglese).

**Sostienimi**: l'app è gratuita e completa. Se ti piace puoi offrirmi un caffè su [Ko-fi](https://ko-fi.com/maxeo): è facoltativo e non
sblocca niente.

**Licenza**: [MIT](LICENSE). Le librerie di altri mantengono le loro licenze e i loro avvisi
([elenco](src/main/assets/THIRD-PARTY-NOTICES.txt)); Google ML Kit, che riconosce il testo e scansiona i documenti, non è libero.
