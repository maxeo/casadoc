package net.maxeo.casadoc.camera

import net.maxeo.casadoc.CameraTarget
import java.io.File

/** Dove si possono usare due fotocamere: la seconda si sceglie prima e si accende e spegne anche mentre si registra. */
internal val CameraTarget.twoCameras get() = this !is CameraTarget.Photo

internal enum class CameraOwner { NEW_PHOTO, NEW_VIDEO, ATTACHMENT, PAGES, LAYER }
internal enum class CameraStep { LIVE, REVIEW, FALLBACK, EXTERNAL }

internal data class CameraRequest(
    val owner: CameraOwner,
    val file: File,
    val document: String? = null,
    val step: CameraStep = CameraStep.LIVE,
    val pagesTaken: Int = 0,
    val lastPage: File? = null,
) {
    val target get() = if (owner == CameraOwner.NEW_VIDEO) CameraTarget.Video(file) else CameraTarget.Photo(file)
    /** Aperta da «Nuovo»: foto o video si può ancora decidere. */
    val switchable get() = step == CameraStep.LIVE && (owner == CameraOwner.NEW_PHOTO || owner == CameraOwner.NEW_VIDEO)
    val burst get() = owner == CameraOwner.PAGES

    fun captured(file: File): Boolean = step == CameraStep.LIVE && this.file == file

    fun next(next: CameraStep): CameraRequest? = when (step to next) {
        CameraStep.LIVE to CameraStep.REVIEW, CameraStep.LIVE to CameraStep.FALLBACK,
        CameraStep.REVIEW to CameraStep.LIVE, CameraStep.FALLBACK to CameraStep.EXTERNAL -> copy(step = next)
        else -> null
    }

    fun result(done: Boolean): Boolean = done && step in listOf(CameraStep.REVIEW, CameraStep.EXTERNAL)

    fun withPage(next: File) = copy(file = next, pagesTaken = pagesTaken + 1, lastPage = file)

    fun encode() = arrayListOf(owner.name, file.path, document.orEmpty(), step.name, pagesTaken.toString(), lastPage?.path.orEmpty())

    companion object {
        fun decode(values: List<String>): CameraRequest? = runCatching {
            CameraRequest(CameraOwner.valueOf(values[0]), File(values[1]), values[2].ifEmpty { null },
                CameraStep.valueOf(values[3]), values[4].toInt(), values[5].takeIf(String::isNotEmpty)?.let(::File))
        }.getOrNull()
    }
}
