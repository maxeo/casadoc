package net.maxeo.casadoc.convert

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.EOFException
import java.util.concurrent.CancellationException
import java.util.zip.ZipException

/** Fa [work] su un file altrui: in qualunque modo sia rovinato, l'errore che esce si può mostrare. Lo spazio che manca resta un errore di scrittura. */
internal inline fun <T> reading(work: () -> T): T = try {
    work()
} catch (e: OutOfMemoryError) {
    throw UnreadableException(tr(R.string.common_file_too_large), e)
} catch (e: StackOverflowError) {
    throw UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
} catch (e: ZipException) {
    throw UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
} catch (e: EOFException) {
    throw UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
} catch (e: RuntimeException) {
    if (e is CancellationException || e is ShownProblem) throw e
    throw UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
}
