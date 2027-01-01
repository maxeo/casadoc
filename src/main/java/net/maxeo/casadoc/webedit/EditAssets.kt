package net.maxeo.casadoc.webedit

/** I file delle pagine degli editor, in `web-access`: percorso e tipo. Un elenco chiuso; come la pagina, li può leggere chiunque. */
val EDIT_ASSETS: Map<String, String> = listOf("photo.html" to "text/html; charset=utf-8", "audio.html" to "text/html; charset=utf-8", "edit.css" to "text/css; charset=utf-8", "audio.css" to "text/css; charset=utf-8").plus(
    listOf("adding", "adjust", "brushes", "controls", "hand", "icons", "launch", "layers", "looks", "model", "open", "pens", "photo", "pick", "place", "saving", "session", "shell", "shortcuts", "sight", "wire", "audio", "tape", "wave")
        .map { "$it.js" to "text/javascript; charset=utf-8" }).associate { (name, type) -> "/edit/$name" to type }
