package net.maxeo.casadoc.webedit

/** I file delle pagine degli editor, in `web-access`: percorso e tipo. Un elenco chiuso; come la pagina, li può leggere chiunque. */
val EDIT_ASSETS: Map<String, String> = (listOf("photo", "video", "audio").map { "$it.html" to "text/html; charset=utf-8" } + listOf("edit", "video", "audio").map { "$it.css" to "text/css; charset=utf-8" }).plus(
    listOf("adding", "adjust", "audio", "bench", "brushes", "compose", "controls", "effects", "exporting", "film", "hand", "icons", "launch", "layers", "looks", "marks", "model", "montage", "more", "names", "open",
        "pair", "pens", "photo", "pick", "piece", "place", "saving", "scene", "screen", "session", "shell", "shortcuts", "sight", "strip", "tape", "thumbs", "video", "wave", "wire", "words", "zones")
        .map { "$it.js" to "text/javascript; charset=utf-8" }).associate { (name, type) -> "/edit/$name" to type }
