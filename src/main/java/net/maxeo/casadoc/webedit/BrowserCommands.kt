package net.maxeo.casadoc.webedit

/** Perché un comando si dà solo dal telefono: usa qualcosa che dalla rete non si deve poter accendere. */
enum class PhoneOnly { MICROPHONE, CAMERA }

/**
 * Quali comandi degli editor si possono dare dal browser, e perché gli altri no. Sono scritti a mano, e non presi dagli elenchi dell'app: chi aggiunge un comando
 * deve decidere anche qui, se no una prova non passa.
 */
object BrowserCommands {
    val photo = setOf(
        "select", "show", "rename", "tag", "lock", "opacity", "blend", "duplicate", "remove", "shift", "clip", "group", "ungroup", "into", "out", "merge",
        "merge-down", "merge-group", "merge-all", "add-empty", "add-pictures", "add-art", "art", "backdrop-none", "backdrop-color", "backdrop-blur",
        "backdrop-photo", "add-adjustment", "adjust", "swap-filter", "improve", "move", "crop", "turn", "mirror", "resize", "canvas", "select-all",
        "select-none", "select-inverted", "select-rectangle", "select-ellipse", "select-shape", "select-brush", "select-wand", "wand-again", "grow",
        "feather", "erase", "separate", "mask-on", "mask-remove", "mask-selection", "mask-invert", "mask-to-selection", "brush", "mask-brush", "patch",
        "draw", "cutout", "cutout-middle",
    )
    val photoNot = emptyMap<String, PhoneOnly>()

    val video = setOf(
        "rename", "shape", "fill", "ends", "show-track", "hear-track", "hear-sounds", "split", "delete", "remove", "copy", "copy-piece", "paste", "trim",
        "move", "lift", "turn", "mirror", "speed", "transition", "freeze", "effect", "add-effect", "remove-effect", "improve", "sound", "piece-sound",
        "add-sound", "music", "place-sound", "move-sound", "trim-sound", "split-sound", "remove-sound", "look", "layout", "frame", "border", "swap",
        "reset-look", "split-looks", "separate", "zones", "keep", "patch-edge", "patch-nudge", "remove-patch", "photo-original", "add-text", "text",
        "remove-text", "add-captions", "remove-captions", "add", "relink", "remove-missing",
    )

    val audio = setOf("split", "keep", "cut", "copy", "paste", "remove", "move", "trim", "volume", "fades", "filters", "speed", "tone", "silence", "pauses", "add", "bed", "bed-set", "bed-remove")
    val audioNot = emptyMap<String, PhoneOnly>()

    /** Microfono e fotocamera del telefono non si comandano mai dal browser: chi entra dalla rete non deve poter ascoltare o vedere la casa. */
    val videoNot = mapOf("add-voice" to PhoneOnly.MICROPHONE, "record" to PhoneOnly.CAMERA)
}
