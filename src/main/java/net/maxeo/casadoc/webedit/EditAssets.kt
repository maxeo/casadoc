package net.maxeo.casadoc.webedit

/** I file delle pagine degli editor, in `web-access`: percorso e tipo. Un elenco chiuso; come la pagina, li può leggere chiunque. */
val EDIT_ASSETS: Map<String, String> = listOf("photo.html" to "text/html; charset=utf-8", "video.html" to "text/html; charset=utf-8", "edit.css" to "text/css; charset=utf-8", "video.css" to "text/css; charset=utf-8").plus(
    listOf("adding", "adjust", "bench", "brushes", "controls", "effects", "exporting", "film", "hand", "icons", "launch", "layers", "looks", "model", "montage", "more", "names", "open",
        "pair", "pens", "photo", "pick", "piece", "place", "saving", "screen", "session", "shell", "shortcuts", "sight", "strip", "thumbs", "video", "wire", "words", "zones")
        .map { "$it.js" to "text/javascript; charset=utf-8" }).associate { (name, type) -> "/edit/$name" to type }
