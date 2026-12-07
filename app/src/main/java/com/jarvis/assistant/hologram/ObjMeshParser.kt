package com.jarvis.assistant.hologram

import java.io.InputStream
import kotlin.math.max

/**
 * Parses Wavefront .OBJ 3D files (v x y z + f triangles/quads) into normalized OpenGL line segments
 * so users can import custom 3D meshes into the Holographic Workspace.
 */
object ObjMeshParser {

    fun parseToNormalizedLines(input: InputStream, maxLines: Int = 18000): FloatArray? {
        return try {
            val vertices = ArrayList<FloatArray>()
            val lineCoords = ArrayList<Float>()
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

            input.bufferedReader().forEachLine { raw ->
                val line = raw.trim()
                if (line.startsWith("v ")) {
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 4) {
                        val x = parts[1].toFloatOrNull() ?: 0f
                        val y = parts[2].toFloatOrNull() ?: 0f
                        val z = parts[3].toFloatOrNull() ?: 0f
                        vertices.add(floatArrayOf(x, y, z))
                        if (x < minX) minX = x; if (x > maxX) maxX = x
                        if (y < minY) minY = y; if (y > maxY) maxY = y
                        if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                    }
                } else if (line.startsWith("f ") && lineCoords.size < maxLines * 6) {
                    val parts = line.split(Regex("\\s+"))
                    val idxList = ArrayList<Int>(parts.size - 1)
                    for (i in 1 until parts.size) {
                        val vToken = parts[i].substringBefore('/')
                        val rawIdx = vToken.toIntOrNull() ?: continue
                        val resolved = if (rawIdx > 0) rawIdx - 1 else vertices.size + rawIdx
                        if (resolved in vertices.indices) idxList.add(resolved)
                    }
                    if (idxList.size >= 2) {
                        for (i in idxList.indices) {
                            val a = vertices[idxList[i]]
                            val b = vertices[idxList[(i + 1) % idxList.size]]
                            lineCoords.add(a[0]); lineCoords.add(a[1]); lineCoords.add(a[2])
                            lineCoords.add(b[0]); lineCoords.add(b[1]); lineCoords.add(b[2])
                        }
                    }
                }
            }

            if (lineCoords.isEmpty()) return null
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val cz = (minZ + maxZ) * 0.5f
            val extent = max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(0.001f)
            val normScale = 1.6f / extent

            val result = FloatArray(lineCoords.size)
            var i = 0
            while (i + 2 < lineCoords.size) {
                result[i] = (lineCoords[i] - cx) * normScale
                result[i + 1] = (lineCoords[i + 1] - cy) * normScale
                result[i + 2] = (lineCoords[i + 2] - cz) * normScale
                i += 3
            }
            result
        } catch (_: Exception) {
            null
        }
    }
}
