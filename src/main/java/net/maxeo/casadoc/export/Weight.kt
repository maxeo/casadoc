package net.maxeo.casadoc.export

/** La qualità più alta, da 1 a 100, con cui il file non supera [target] byte: per bisezione, [weigh] dice quanto pesa a una qualità. Null se non basta neanche 1. */
fun bestQuality(target: Long, weigh: (Int) -> Long): Int? {
    var low = 1
    var high = 100
    var found: Int? = null
    while (low <= high) {
        val middle = (low + high) / 2
        if (weigh(middle) <= target) {
            found = middle
            low = middle + 1
        } else high = middle - 1
    }
    return found
}
