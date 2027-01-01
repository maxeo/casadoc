package net.maxeo.casadoc.webedit

import net.maxeo.casadoc.format.JsonObject

/** Le frasi della pagina che modifica [kind], `photo` o `video`, nella lingua del telefono; null se è altro. */
fun editTexts(kind: String): JsonObject? = if (kind == "photo" || kind == "video") JsonObject() else null
