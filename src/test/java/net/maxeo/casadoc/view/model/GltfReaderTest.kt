package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.view.model.ModelSamples.CORNERS
import net.maxeo.casadoc.view.model.ModelSamples.FACES
import net.maxeo.casadoc.view.model.ModelSamples.assertCube
import net.maxeo.casadoc.view.model.ModelSamples.assertUnreadable
import net.maxeo.casadoc.view.model.ModelSamples.file
import net.maxeo.casadoc.view.model.ModelSamples.little
import net.maxeo.casadoc.view.model.ModelSamples.mesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class GltfReaderTest {
    @Test fun glb() {
        val m = mesh(GltfReader.read(file("a.glb", cube())))
        // un centimetro in metri, con l'asse Y in alto e il nodo spostato di 2 cm in su
        assertCube(m, 10.0, listOf(0.0, -10.0, 20.0))
        assertEquals("Cubo", m.groups.single().name)
        assertEquals(Rgba.of(255, 0, 188), m.groups.single().color)
    }

    @Test fun texture() {
        val m = GltfReader.read(file("a.glb", cube(textured = true)))
        assertEquals("image/png", m.images.single().type)
        assertEquals(0, mesh(m).groups.single().texture)
        assertEquals(mesh(m).positions.size / 3 * 2, mesh(m).uv!!.size)
        assertCube(mesh(m), 10.0, listOf(0.0, -10.0, 20.0))
    }

    @Test fun embedded() {
        val text = json(false).replace("{\"byteLength\":$SIZE}", "{\"byteLength\":$SIZE,\"uri\":\"data:application/octet-stream;base64,${Base64.getEncoder().encodeToString(numbers())}\"}")
        assertCube(mesh(GltfReader.read(file("a.gltf", text))), 10.0, listOf(0.0, -10.0, 20.0))
    }

    @Test fun refused() {
        assertUnreadable("altri file") { GltfReader.read(file("a.gltf", json(false).replace("{\"byteLength\":$SIZE}", "{\"byteLength\":$SIZE,\"uri\":\"forma.bin\"}"))) }
        assertUnreadable("compresso") { GltfReader.read(file("a.gltf", "{\"extensionsRequired\":[\"KHR_draco_mesh_compression\"]}")) }
        assertUnreadable { GltfReader.read(file("a.gltf", "{")) }
        assertUnreadable { GltfReader.read(file("a.gltf", "{}")) }
    }

    @Test fun lies() {
        // più numeri di quanti ce ne sono, e un nodo che contiene sé stesso
        assertUnreadable { GltfReader.read(file("a.glb", pack(json(false).replace("\"count\":8", "\"count\":2000000000")))) }
        assertUnreadable { GltfReader.read(file("a.glb", pack(json(false).replace("\"mesh\":0", "\"mesh\":0,\"children\":[0]")))) }
        val wild = GltfReader.read(file("a.glb", pack(json(false), numbers().also { it[96] = 200.toByte() })))
        assertTrue(wild.warnings.any { "rovinati" in it })
    }

    companion object {
        private const val SIZE = 96 + 72 + 64 + 12

        private fun numbers() = little(SIZE) {
            for (c in CORNERS) for (v in c) putFloat((v * 0.01).toFloat())
            for (i in FACES) putShort(i.toShort())
            for (i in 0 until 16) putFloat(i / 16f)
            put(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 0))
        }

        private fun json(textured: Boolean) = """{"asset":{"version":"2.0","generator":"prova"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"name":"Cubo","mesh":0,"translation":[0,0.02,0]}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":2},"indices":1,"material":0}]}],
            "materials":[{"pbrMetallicRoughness":{"baseColorFactor":[1,0,0.5,1]${if (textured) ",\"baseColorTexture\":{\"index\":0}" else ""}}}],"textures":[{"source":0}],"images":[{"bufferView":3,"mimeType":"image/png"}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":8,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":36,"type":"SCALAR"},{"bufferView":2,"componentType":5126,"count":8,"type":"VEC2"}],
            "bufferViews":[{"buffer":0,"byteLength":96},{"buffer":0,"byteOffset":96,"byteLength":72},{"buffer":0,"byteOffset":168,"byteLength":64},{"buffer":0,"byteOffset":232,"byteLength":12}],"buffers":[{"byteLength":$SIZE}]}"""

        private fun pack(json: String, numbers: ByteArray = numbers()): ByteArray {
            val text = json.toByteArray().let { it + ByteArray((4 - it.size % 4) % 4) { 32 } }
            return little(28 + text.size + numbers.size) {
                put("glTF".toByteArray())
                putInt(2)
                putInt(28 + text.size + numbers.size)
                putInt(text.size)
                putInt(0x4e4f534a)
                put(text)
                putInt(numbers.size)
                putInt(0x004e4942)
                put(numbers)
            }
        }

        fun cube(textured: Boolean = false) = pack(json(textured))
    }
}
