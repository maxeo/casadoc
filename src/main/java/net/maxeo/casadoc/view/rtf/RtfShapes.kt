package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.view.word.flow.DrawnShape

/** Le parole di controllo che descrivono una forma. */
internal object RtfShapes {
    /** Una parola del gruppo della forma: dove sta e come il testo le gira attorno. */
    fun word(shape: DrawnShape, word: String, number: Int) {
        when (word) {
            "shpleft" -> shape.left = number / 15.0
            "shptop" -> shape.top = number / 15.0
            "shpright" -> shape.right = number / 15.0
            "shpbottom" -> shape.bottom = number / 15.0
            "shpwr" -> shape.wrap = number
            "shpfblwtxt" -> shape.behind = number == 1
            "shpbxpage" -> shape.horizontal = "page"
            "shpbxmargin" -> shape.horizontal = "margin"
            "shpbxcolumn" -> shape.horizontal = "column"
            "shpbypage" -> shape.vertical = "page"
            "shpbymargin" -> shape.vertical = "margin"
            "shpbypara" -> shape.vertical = "paragraph"
        }
    }

    /** Una proprietà scritta con nome e valore: le versioni nuove di Word dicono così, meglio, da dove si misura. */
    fun property(shape: DrawnShape, name: String, value: String) {
        when (name) {
            "posrelh" -> listOf("margin", "page", "column", "character").getOrNull(value.toIntOrNull() ?: -1)?.let { shape.horizontal = it }
            "posrelv" -> listOf("margin", "page", "paragraph", "line").getOrNull(value.toIntOrNull() ?: -1)?.let { shape.vertical = it }
            "fBehindDocument" -> shape.behind = value == "1"
            else -> shape.properties[name] = value
        }
    }
}
