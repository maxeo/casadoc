package net.maxeo.casadoc.content

/** Un contenuto che non lascia tracce ma sa tenere da sé il punto a cui si era: [kind] dice quale (la pagina, i secondi). */
interface KeepsPlace {
    fun place(kind: String): String?
    fun keep(kind: String, value: String?)

    companion object {
        const val SECONDS = "seconds"
        const val PAGE = "page"
    }
}
