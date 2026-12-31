package net.maxeo.casadoc.ui.files

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Si salva sempre col selettore di CasaDoc: nessun contratto di Android per creare un file o scegliere una cartella. Per aprire, quelli di
 * Android stanno solo in `PickFiles.kt`, dietro la voce «Altre app». La rubrica è un'altra cosa: lì si sceglie una persona, non un file.
 */
class AndroidPickersTest {
    private val sources = File("src/main/java")

    private fun found(words: List<String>, allowed: Set<String>, root: File = sources) = root.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.flatMap { f ->
        val path = f.relativeTo(root).invariantSeparatorsPath
        if (path.substringAfterLast('/') in allowed) emptySequence()
        else f.readLines().withIndex().filter { (_, line) -> !line.trimStart().startsWith("*") && !line.trimStart().startsWith("//") && words.any { Regex("\\b$it(?!\\w)").containsMatchIn(line) } }
            .map { (i, line) -> "$path:${i + 1}: ${line.trim()}" }.asSequence()
    }.toList()

    @Test fun nothingCreatesFilesOrPicksFoldersWithAndroid() {
        assertTrue(sources.isDirectory)
        val bad = found(listOf("CreateDocument", "OpenDocumentTree", "ACTION_CREATE_DOCUMENT", "ACTION_OPEN_DOCUMENT_TREE"), emptySet())
        assertTrue(bad.joinToString("\n", "Selettori di Android per salvare:\n"), bad.isEmpty())
    }

    @Test fun androidOpensFilesOnlyFromOtherApps() {
        val bad = found(listOf("OpenDocument\\(\\)", "OpenMultipleDocuments", "GetContent", "GetMultipleContents", "ACTION_OPEN_DOCUMENT", "ACTION_GET_CONTENT", "ACTION_PICK", "PickVisualMedia", "PickMultipleVisualMedia"), setOf("PickFiles.kt")).filterNot { "ACTION_PICK).setType(Phone.CONTENT_TYPE)" in it }
        assertTrue(bad.joinToString("\n", "Selettori di Android fuori da PickFiles:\n"), bad.isEmpty())
    }

    @Test fun findsWhatItShould() {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            File(root, "Prova.kt").writeText("val x = ActivityResultContracts.CreateDocument(\"a/b\")\nval y = ActivityResultContracts.OpenDocument()\nclass OpenDocument(val d: Int)\n")
            assertTrue(found(listOf("CreateDocument"), emptySet(), root).size == 1)
            assertTrue(found(listOf("OpenDocument\\(\\)"), emptySet(), root).size == 1)
            assertTrue(found(listOf("OpenDocument\\(\\)"), setOf("Prova.kt"), root).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
