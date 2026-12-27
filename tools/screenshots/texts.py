"""Nomi e testi dei file di prova nelle due lingue. Persone, indirizzi e luoghi sono inventati (example.com non è di nessuno)."""

IT = {
    "names": {"trip": "Costa dei fari", "photos": "Foto", "lighthouse": "Faro al tramonto", "mountains": "Monti al mattino", "lake": "Lago rosa", "aurora": "Notte verde", "dunes": "Dune", "meadow": "Prato in fiore",
              "form": "Iscrizione laboratorio", "book": "La guardiana del faro", "model": "Faro", "vase": "Vaso a spirale", "costs": "Spese", "recipe": "Focaccia", "archive": "Foto da stampare", "song": "Risacca"},
    "artist": "Sala prove",
    "video": {"title": "Tre giorni al mare", "caption": "Tramonto", "voice": "Racconto",
              "takes": {"cliff": "Scogliera al tramonto", "bike": "In bici sul mare", "waves": "Onde", "harbor": "Porto", "gull": "Gabbiano"}},
    "parts": {"rock": "Scoglio", "tower": "Torre", "bands": "Fasce e cupola", "gallery": "Ballatoio", "windows": "Finestre", "lantern": "Lanterna"},
    "form": {"title": "Laboratorio di ceramica", "subtitle": "Modulo di iscrizione · primavera 2027", "intro": "Compila i campi, scegli i turni e firma in fondo. Il posto si conferma entro una settimana.",
             "who": "Chi partecipa", "what": "Turni", "name": "Nome e cognome", "name_value": "Elena Fiordaliso", "email": "Email", "email_value": "elena@example.com", "phone": "Telefono", "phone_value": "555 0134",
             "date": "Data di inizio", "date_value": "6 marzo 2027", "people": "Partecipanti", "people_value": "2", "signature": "Firma",
             "choices": ["Sabato mattina, tornio", "Sabato pomeriggio, smalti", "Prestito degli attrezzi", "Cottura dei pezzi finiti"], "footer": "Documento di prova. Nomi e indirizzi sono inventati."},
    "book_cover": "La guardiana\ndel faro", "book_title": "La guardiana del faro", "book_author": "Racconto di prova",
    "chapters": [("La lanterna", [
        "La prima sera sull’isola il vento era così forte che Irma dovette salire la scala con una mano sul muro. Centododici gradini, li contò uno per uno, e in cima trovò la lanterna spenta e il mare già scuro.",
        "Accese la fiamma come le avevano insegnato: prima l’olio, poi lo stoppino, infine il vetro. La luce uscì piano, girò una volta su sé stessa e andò a posarsi sull’acqua, lontano, dove una barca aspettava solo quello.",
        "Il giorno dopo trovò sulla porta un cesto di mele e un biglietto senza firma. Diceva soltanto: grazie, ci siamo visti a casa.",
        "Da allora tenne un quaderno. Non ci scriveva le tempeste, che tutti ricordano, ma le sere tranquille, quelle in cui non succede niente e qualcuno torna lo stesso.",
        "In primavera il quaderno era pieno a metà. Le rondini avevano fatto il nido sotto il ballatoio, e la mattina la svegliavano prima del sole."]),
        ("Il quaderno", ["Quando arrivò la nebbia, Irma scoprì che la luce da sola non bastava. Prese la campana dalla cantina, la appese alla ringhiera e la suonò ogni dieci minuti, fino all’alba.", "Al decimo rintocco qualcuno, dal mare, rispose."]),
        ("La campana", ["Era un suono piccolo, di latta, ma veniva verso di lei."])],
    "costs": "Voce;Giorni;Prezzo;Totale\nTraghetto;1;24,00;24,00\nBicicletta;3;12,00;36,00\nStanza;3;58,00;174,00\nMuseo del mare;1;7,50;7,50\n",
    "recipe": "# Focaccia\n\n- 500 g di farina\n- 350 g d’acqua\n- 10 g di sale\n- 4 g di lievito\n\n1. Impasta e lascia riposare due ore.\n2. Stendi nella teglia con l’olio.\n3. Inforna a 230° per 20 minuti.\n",
    "documents": [
        {"title": "Gita al faro", "language": "it", "date": "2026-12-18", "photo": True, "recording": "Idee per il percorso", "attachment": "Iscrizione laboratorio",
         "text": "![Il faro al tramonto](images/photo.jpg)\n\nTre giorni sulla costa, in bici e a piedi. Si parte **sabato** col traghetto delle 9.\n\n## Da fare\n\n- [x] Prenotare il traghetto\n- [x] Gonfiare le gomme\n- [ ] Scaricare la mappa\n- [ ] Comprare le mele\n\n## Da vedere\n\n1. Il faro, ==meglio al tramonto==\n2. Il museo del mare\n"},
        {"title": "Orto di primavera", "language": "it", "date": "2026-12-14", "text": "## Semine\n\n- [x] Fave\n- [ ] Piselli\n- [ ] Ravanelli\n\nI pomodori aspettano aprile, in vaso.\n"},
        {"title": "Libri da leggere", "language": "it", "date": "2026-12-09", "text": "- [x] La guardiana del faro\n- [ ] Le mappe del vento\n- [ ] Un inverno in collina\n"},
        {"title": "Prove del coro", "language": "it", "date": "2026-12-03", "recording": "Seconda voce", "text": "Riascoltare la seconda voce prima di **giovedì**.\n"}],
}

EN = {
    "names": {"trip": "Lighthouse coast", "photos": "Photos", "lighthouse": "Lighthouse at sunset", "mountains": "Morning mountains", "lake": "Pink lake", "aurora": "Green night", "dunes": "Dunes", "meadow": "Meadow in bloom",
              "form": "Workshop sign-up", "book": "The lighthouse keeper", "model": "Lighthouse", "vase": "Spiral vase", "costs": "Expenses", "recipe": "Focaccia", "archive": "Photos to print", "song": "Undertow"},
    "artist": "Practice room",
    "video": {"title": "Three days by the sea", "caption": "Sunset", "voice": "Narration",
              "takes": {"cliff": "Cliff at sunset", "bike": "Cycling by the sea", "waves": "Waves", "harbor": "Harbor", "gull": "Seagull"}},
    "parts": {"rock": "Rock", "tower": "Tower", "bands": "Bands and dome", "gallery": "Gallery", "windows": "Windows", "lantern": "Lantern"},
    "form": {"title": "Pottery workshop", "subtitle": "Sign-up form · spring 2027", "intro": "Fill in the fields, pick your sessions and sign at the bottom. We confirm your place within a week.",
             "who": "Who is coming", "what": "Sessions", "name": "Full name", "name_value": "Ellen Cornflower", "email": "Email", "email_value": "ellen@example.com", "phone": "Phone", "phone_value": "555 0134",
             "date": "Start date", "date_value": "6 March 2027", "people": "People", "people_value": "2", "signature": "Signature",
             "choices": ["Saturday morning, wheel", "Saturday afternoon, glazing", "Borrow the tools", "Firing of finished pieces"], "footer": "Sample document. Names and addresses are made up."},
    "book_cover": "The lighthouse\nkeeper", "book_title": "The lighthouse keeper", "book_author": "A sample story",
    "chapters": [("The lantern", [
        "On her first evening on the island the wind was so strong that Irma climbed the stairs with one hand on the wall. A hundred and twelve steps, she counted them one by one, and at the top she found the lantern out and the sea already dark.",
        "She lit the flame the way she had been taught: first the oil, then the wick, and last the glass. The light came out slowly, turned once around itself and settled on the water, far away, where a boat was waiting for just that.",
        "The next day she found a basket of apples at the door and a note with no name. It only said: thank you, we made it home.",
        "From then on she kept a notebook. She did not write down the storms, which everyone remembers, but the quiet evenings, when nothing happens and someone comes back all the same.",
        "By spring the notebook was half full. The swallows had built a nest under the gallery, and in the morning they woke her before the sun."]),
        ("The notebook", ["When the fog came, Irma learned that light alone was not enough. She took the bell from the cellar, hung it on the railing and rang it every ten minutes until dawn.", "At the tenth stroke someone answered from the sea."]),
        ("The bell", ["It was a small sound, made of tin, but it was coming towards her."])],
    "costs": "Item,Days,Price,Total\nFerry,1,24.00,24.00\nBicycle,3,12.00,36.00\nRoom,3,58.00,174.00\nSea museum,1,7.50,7.50\n",
    "recipe": "# Focaccia\n\n- 500 g flour\n- 350 g water\n- 10 g salt\n- 4 g yeast\n\n1. Knead and let it rest for two hours.\n2. Spread it in an oiled tray.\n3. Bake at 230 °C for 20 minutes.\n",
    "documents": [
        {"title": "Lighthouse trip", "language": "en", "date": "2026-12-18", "photo": True, "recording": "Ideas for the route", "attachment": "Workshop sign-up",
         "text": "![The lighthouse at sunset](images/photo.jpg)\n\nThree days on the coast, by bike and on foot. We leave on **Saturday** with the 9 o’clock ferry.\n\n## To do\n\n- [x] Book the ferry\n- [x] Pump up the tires\n- [ ] Download the map\n- [ ] Buy apples\n\n## To see\n\n1. The lighthouse, ==best at sunset==\n2. The sea museum\n"},
        {"title": "Spring garden", "language": "en", "date": "2026-12-14", "text": "## Sowing\n\n- [x] Broad beans\n- [ ] Peas\n- [ ] Radishes\n\nTomatoes wait until April, in pots.\n"},
        {"title": "Books to read", "language": "en", "date": "2026-12-09", "text": "- [x] The lighthouse keeper\n- [ ] Maps of the wind\n- [ ] A winter in the hills\n"},
        {"title": "Choir practice", "language": "en", "date": "2026-12-03", "recording": "Second voice", "text": "Listen to the second voice again before **Thursday**.\n"}],
}

TEXTS = {"it-IT": IT, "en-US": EN}
