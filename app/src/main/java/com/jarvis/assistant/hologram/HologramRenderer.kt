package com.jarvis.assistant.hologram

import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CopyOnWriteArrayList
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-accelerated OpenGL ES 2.0 Tony Stark 3D Hologram Renderer.
 * Draws the Virtual Engineering Table grid, animated scan plane, 3D Human Dummy,
 * Arc Reactor, Engineering Core, and imported custom .OBJ meshes in real time.
 */
class HologramRenderer : GLSurfaceView.Renderer {

    val objects = CopyOnWriteArrayList<HologramObject>()
    val installedTools = CopyOnWriteArrayList<InstalledHoloTool>()

    @Volatile var selectedObjectId: String = ""
    @Volatile var activeLayer: Int = 1
    @Volatile var autoSpinEnabled: Boolean = true
    @Volatile var scannerActive: Boolean = true

    private var program = 0
    private var posHandle = 0
    private var colorHandle = 0
    private var mvpHandle = 0

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)

    private lateinit var gridBuffer: FloatBuffer
    private var gridVertexCount = 0

    private lateinit var humanBuffer: FloatBuffer
    private var humanVertexCount = 0

    private lateinit var reactorBuffer: FloatBuffer
    private var reactorVertexCount = 0

    private lateinit var cubeBuffer: FloatBuffer
    private var cubeVertexCount = 0

    private lateinit var scanPlaneBuffer: FloatBuffer
    private var scanPlaneVertexCount = 0

    private val customBuffers = HashMap<String, Pair<FloatBuffer, Int>>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.015f, 0.035f, 0.085f, 1.0f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val vShader = compileShader(
            GLES20.GL_VERTEX_SHADER,
            """
            uniform mat4 uMVP;
            attribute vec4 aPos;
            void main() {
                gl_Position = uMVP * aPos;
            }
            """.trimIndent()
        )
        val fShader = compileShader(
            GLES20.GL_FRAGMENT_SHADER,
            """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
            """.trimIndent()
        )
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vShader)
            GLES20.glAttachShader(it, fShader)
            GLES20.glLinkProgram(it)
        }
        posHandle = GLES20.glGetAttribLocation(program, "aPos")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        mvpHandle = GLES20.glGetUniformLocation(program, "uMVP")

        buildStaticMeshes()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1)
        Matrix.perspectiveM(projMatrix, 0, 48f, ratio, 0.5f, 40f)
        Matrix.setLookAtM(viewMatrix, 0, 0f, 1.45f, 4.9f, 0f, 0.05f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (program == 0) return

        GLES20.glUseProgram(program)
        val tSec = SystemClock.uptimeMillis() * 0.001f

        // 1. Virtual Engineering Table Grid (bottom plane)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, 0f, -1.15f, 0f)
        Matrix.rotateM(modelMatrix, 0, tSec * 4f, 0f, 1f, 0f)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        drawLines(gridBuffer, gridVertexCount, 0.14f, 0.65f, 1.0f, 0.42f, 1.8f)

        // 2. Render each HologramObject on active layer
        for (obj in objects) {
            if (obj.layer != activeLayer) continue
            val spinOffset = if (autoSpinEnabled) tSec * 18f else 0f
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, obj.x, obj.y, obj.z)
            Matrix.rotateM(modelMatrix, 0, obj.rotX, 1f, 0f, 0f)
            Matrix.rotateM(modelMatrix, 0, obj.rotY + spinOffset, 0f, 1f, 0f)
            Matrix.scaleM(modelMatrix, 0, obj.scale, obj.scale, obj.scale)
            Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

            val baseColor = parseHex(obj.colorHex)
            val r = Color.red(baseColor) / 255f
            val g = Color.green(baseColor) / 255f
            val b = Color.blue(baseColor) / 255f
            val isSelected = obj.id == selectedObjectId
            val alpha = when (obj.material) {
                HologramMaterial.WIREFRAME -> if (isSelected) 0.95f else 0.72f
                HologramMaterial.HOLOGRAM_SOLID -> if (isSelected) 1.0f else 0.85f
                HologramMaterial.METALLIC -> 0.96f
            }
            val lineW = when {
                isSelected && obj.material == HologramMaterial.METALLIC -> 4.2f
                isSelected -> 3.0f
                else -> 2.0f
            }

            when (obj.meshType) {
                HologramMeshType.HUMAN_DUMMY -> drawLines(humanBuffer, humanVertexCount, r, g, b, alpha, lineW)
                HologramMeshType.ARC_REACTOR -> drawLines(reactorBuffer, reactorVertexCount, r, g, b, alpha, lineW)
                HologramMeshType.ENGINEERING_TABLE -> drawLines(gridBuffer, gridVertexCount, r, g, b, alpha, lineW)
                HologramMeshType.CUBE_CORE -> drawLines(cubeBuffer, cubeVertexCount, r, g, b, alpha, lineW)
                HologramMeshType.CUSTOM_OBJ -> {
                    val custom = obj.customVertices
                    if (custom != null && custom.isNotEmpty()) {
                        val pair = customBuffers.getOrPut(obj.id) {
                            createBuffer(custom) to (custom.size / 3)
                        }
                        drawLines(pair.first, pair.second, r, g, b, alpha, lineW)
                    } else {
                        drawLines(cubeBuffer, cubeVertexCount, r, g, b, alpha, lineW)
                    }
                }
            }

            // Highlight selection reticle around active object
            if (isSelected) {
                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, obj.x, obj.y, obj.z)
                Matrix.rotateM(modelMatrix, 0, -tSec * 45f, 0f, 1f, 0f)
                Matrix.scaleM(modelMatrix, 0, obj.scale * 1.15f, obj.scale * 1.15f, obj.scale * 1.15f)
                Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
                drawLines(scanPlaneBuffer, scanPlaneVertexCount, 0.22f, 0.95f, 1.0f, 0.8f, 2.5f)
            }
        }

        // 3. Animated vertical Hologram Scanner Sweep when scanner or tool installed
        if (scannerActive || installedTools.any { it.layer == activeLayer && it.kind.contains("scan", true) }) {
            val scanY = sin(tSec * 1.9f) * 1.05f
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, 0f, scanY, 0f)
            Matrix.rotateM(modelMatrix, 0, tSec * 30f, 0f, 1f, 0f)
            Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
            drawLines(scanPlaneBuffer, scanPlaneVertexCount, 0.0f, 0.92f, 1.0f, 0.55f, 2.2f)
        }
    }

    private fun drawLines(buffer: FloatBuffer, vertexCount: Int, r: Float, g: Float, b: Float, a: Float, width: Float) {
        if (vertexCount <= 0) return
        buffer.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 12, buffer)
        GLES20.glUniform4f(colorHandle, r, g, b, a)
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES20.glLineWidth(width)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, vertexCount)
        GLES20.glDisableVertexAttribArray(posHandle)
    }

    private fun buildStaticMeshes() {
        val grid = ArrayList<Float>()
        val half = 2.0f
        val step = 0.4f
        var p = -half
        while (p <= half + 0.01f) {
            grid.addLine(-half, 0f, p, half, 0f, p)
            grid.addLine(p, 0f, -half, p, 0f, half)
            p += step
        }
        grid.addCircleXZ(1.45f, 0f, 36)
        grid.addCircleXZ(1.95f, 0f, 48)
        gridVertexCount = grid.size / 3
        gridBuffer = createBuffer(grid.toFloatArray())

        val human = ArrayList<Float>()
        // Articulated 3D Human Dummy wireframe (Head, Torso, Pelvis, Arms, Legs)
        human.addBox(0f, 0.85f, 0f, 0.14f, 0.16f, 0.14f) // Head
        human.addBox(0f, 0.35f, 0f, 0.28f, 0.30f, 0.15f) // Torso
        human.addBox(0f, -0.05f, 0f, 0.22f, 0.12f, 0.13f) // Pelvis
        human.addBox(-0.40f, 0.35f, 0f, 0.08f, 0.32f, 0.08f) // Left arm
        human.addBox(0.40f, 0.35f, 0f, 0.08f, 0.32f, 0.08f) // Right arm
        human.addBox(-0.14f, -0.52f, 0f, 0.09f, 0.36f, 0.10f) // Left leg
        human.addBox(0.14f, -0.52f, 0f, 0.09f, 0.36f, 0.10f) // Right leg
        human.addCircleXZ(0.45f, 0.65f, 24) // Shoulder energy collar
        humanVertexCount = human.size / 3
        humanBuffer = createBuffer(human.toFloatArray())

        val reactor = ArrayList<Float>()
        reactor.addCircleXZ(0.95f, 0f, 40)
        reactor.addCircleXZ(0.68f, 0.06f, 36)
        reactor.addCircleXZ(0.38f, -0.06f, 24)
        reactor.addCircleXY(0.85f, 0f, 36)
        reactor.addCircleXY(0.50f, 0.14f, 28)
        for (i in 0 until 12) {
            val ang = (i * 30.0) * Math.PI / 180.0
            val c = cos(ang).toFloat(); val s = sin(ang).toFloat()
            reactor.addLine(c * 0.38f, 0f, s * 0.38f, c * 0.95f, 0f, s * 0.95f)
        }
        reactorVertexCount = reactor.size / 3
        reactorBuffer = createBuffer(reactor.toFloatArray())

        val cube = ArrayList<Float>()
        cube.addBox(0f, 0f, 0f, 0.72f, 0.72f, 0.72f)
        cube.addBox(0f, 0f, 0f, 0.42f, 0.42f, 0.42f)
        cube.addLine(-0.72f, -0.72f, -0.72f, 0.72f, 0.72f, 0.72f)
        cube.addLine(0.72f, -0.72f, -0.72f, -0.72f, 0.72f, 0.72f)
        cubeVertexCount = cube.size / 3
        cubeBuffer = createBuffer(cube.toFloatArray())

        val scan = ArrayList<Float>()
        scan.addCircleXZ(1.1f, 0f, 40)
        scan.addLine(-1.1f, 0f, 0f, 1.1f, 0f, 0f)
        scan.addLine(0f, 0f, -1.1f, 0f, 0f, 1.1f)
        scanPlaneVertexCount = scan.size / 3
        scanPlaneBuffer = createBuffer(scan.toFloatArray())
    }

    private fun ArrayList<Float>.addLine(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float) {
        add(x1); add(y1); add(z1); add(x2); add(y2); add(z2)
    }

    private fun ArrayList<Float>.addBox(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float) {
        val x0 = cx - rx; val x1 = cx + rx
        val y0 = cy - ry; val y1 = cy + ry
        val z0 = cz - rz; val z1 = cz + rz
        // Front face
        addLine(x0, y0, z1, x1, y0, z1); addLine(x1, y0, z1, x1, y1, z1)
        addLine(x1, y1, z1, x0, y1, z1); addLine(x0, y1, z1, x0, y0, z1)
        // Back face
        addLine(x0, y0, z0, x1, y0, z0); addLine(x1, y0, z0, x1, y1, z0)
        addLine(x1, y1, z0, x0, y1, z0); addLine(x0, y1, z0, x0, y0, z0)
        // Connectors
        addLine(x0, y0, z0, x0, y0, z1); addLine(x1, y0, z0, x1, y0, z1)
        addLine(x1, y1, z0, x1, y1, z1); addLine(x0, y1, z0, x0, y1, z1)
    }

    private fun ArrayList<Float>.addCircleXZ(r: Float, y: Float, segs: Int) {
        for (i in 0 until segs) {
            val a0 = 2.0 * Math.PI * i / segs
            val a1 = 2.0 * Math.PI * (i + 1) / segs
            addLine((cos(a0) * r).toFloat(), y, (sin(a0) * r).toFloat(), (cos(a1) * r).toFloat(), y, (sin(a1) * r).toFloat())
        }
    }

    private fun ArrayList<Float>.addCircleXY(r: Float, z: Float, segs: Int) {
        for (i in 0 until segs) {
            val a0 = 2.0 * Math.PI * i / segs
            val a1 = 2.0 * Math.PI * (i + 1) / segs
            addLine((cos(a0) * r).toFloat(), (sin(a0) * r).toFloat(), z, (cos(a1) * r).toFloat(), (sin(a1) * r).toFloat(), z)
        }
    }

    private fun createBuffer(arr: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(arr.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(arr); position(0) }
    }

    private fun compileShader(type: Int, code: String): Int {
        return GLES20.glCreateShader(type).also { s ->
            GLES20.glShaderSource(s, code)
            GLES20.glCompileShader(s)
        }
    }

    private fun parseHex(hex: String): Int {
        return try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor("#00E5FF") }
    }
}
