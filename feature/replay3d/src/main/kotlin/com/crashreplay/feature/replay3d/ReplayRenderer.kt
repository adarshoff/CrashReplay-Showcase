package com.crashreplay.feature.replay3d

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Draws the scene. Decides nothing.
 *
 * Everything on screen was settled by reconstruction and turned into triangles by
 * [SceneGeometry], which is unit-tested; this class uploads those buffers and issues
 * draw calls. The split is the same one the PDF writer uses, and for the same reason:
 * a decision taken inside a draw call is a decision no test will ever see.
 *
 * Rendering is on demand rather than continuous. An always-spinning GL loop on a
 * recording app would be a rude thing to ship -- this is a phone that may be strapped
 * to a bike for hours.
 */
class ReplayRenderer(private val onFrame: () -> Unit = {}) : GLSurfaceView.Renderer {

    @Volatile var scene: SceneGeometry? = null
    @Volatile var camera: OrbitCamera = OrbitCamera()
    @Volatile var positionMs: Long = 0

    private var program = 0
    private var mvpUniform = 0
    private var modelViewUniform = 0
    private var colourUniform = 0
    private var modeUniform = 0
    private var impactDirUniform = 0
    private var impactStrengthUniform = 0
    private var impactCosUniform = 0
    private var halfExtentUniform = 0
    private var positionAttribute = 0

    private var aspect = 1f
    private val buffers = mutableMapOf<Mesh, Int>()
    private var uploadedFor: SceneGeometry? = null

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(BACKGROUND, BACKGROUND, BACKGROUND + 0.01f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        // LEQUAL, not the default LESS. The travelled part of the track is drawn over
        // the faint whole track at exactly the same height, and under LESS every one
        // of those fragments is discarded -- the progress highlight silently never
        // appears, which is how it shipped to the device the first time.
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        program = buildProgram()
        mvpUniform = GLES30.glGetUniformLocation(program, "uMvp")
        modelViewUniform = GLES30.glGetUniformLocation(program, "uModelView")
        colourUniform = GLES30.glGetUniformLocation(program, "uColour")
        modeUniform = GLES30.glGetUniformLocation(program, "uMode")
        impactDirUniform = GLES30.glGetUniformLocation(program, "uImpactDir")
        impactStrengthUniform = GLES30.glGetUniformLocation(program, "uImpactStrength")
        impactCosUniform = GLES30.glGetUniformLocation(program, "uImpactCos")
        halfExtentUniform = GLES30.glGetUniformLocation(program, "uHalfExtent")
        positionAttribute = GLES30.glGetAttribLocation(program, "aPos")

        // The GL context is gone after a surface loss, and every buffer name with it.
        buffers.clear()
        uploadedFor = null
    }

    override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        aspect = if (height == 0) 1f else width.toFloat() / height
    }

    override fun onDrawFrame(unused: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val current = scene ?: return

        // Switching vehicle builds a new scene. Free the old one's buffers rather than
        // leaking a few hundred KB of GPU memory every time the rider taps the toggle.
        if (current !== uploadedFor) {
            if (buffers.isNotEmpty()) {
                GLES30.glDeleteBuffers(buffers.size, buffers.values.toIntArray(), 0)
                buffers.clear()
            }
            uploadedFor = current
        }
        val view = camera.viewMatrix()
        val projection = camera.projectionMatrix(aspect)
        val viewProjection = Mat4.multiply(projection, view)

        GLES30.glUseProgram(program)
        setImpact(null, 0f)

        // Bottom layer up, the way paint goes on a road.
        draw(current.ground, viewProjection, view, Mode.UNLIT)
        draw(current.road, viewProjection, view, Mode.UNLIT)
        draw(current.roadEdges, viewProjection, view, Mode.UNLIT)
        draw(current.roadDashes, viewProjection, view, Mode.UNLIT)

        // Only the part already driven: the road itself shows the whole route, so the
        // trail is the moving "you are here" line, like the bright line in the 2D view.
        draw(
            current.trail,
            viewProjection,
            view,
            Mode.UNLIT,
            vertexCount = current.trailVerticesAt(positionMs),
        )

        draw(current.eventMarkers, viewProjection, view, Mode.UNLIT)
        draw(current.impactMarker, viewProjection, view, Mode.UNLIT)

        current.vehicleMatrixAt(positionMs)?.let { model ->
            val mvp = Mat4.multiply(viewProjection, model)
            val modelView = Mat4.multiply(view, model)

            setImpact(current, current.impactHighlight.strengthAt(positionMs, current.impactTimeMs))

            // Opaque parts first, writing depth, so the glass shell behind them is
            // hidden where it should be.
            current.vehicle.parts.filter { it.material == Material.SOLID }.forEach {
                draw(it.mesh, mvp, modelView, Mode.SOLID)
            }

            // Glass last and without depth writes, so the far side of the shell still
            // shows through the near side. That is what makes the whole vehicle -- and
            // the lit side, whichever way it faces -- readable from any angle.
            GLES30.glDepthMask(false)
            current.vehicle.parts.filter { it.material == Material.GLASS }.forEach {
                draw(it.mesh, mvp, modelView, Mode.GLASS)
            }
            GLES30.glDepthMask(true)

            setImpact(null, 0f)
        }

        onFrame()
    }

    private enum class Mode(val id: Int) { UNLIT(0), SOLID(1), GLASS(2) }

    /** Uploads the highlight for the vehicle, or switches it off for everything else. */
    private fun setImpact(scene: SceneGeometry?, strength: Float) {
        val h = scene?.impactHighlight
        if (scene == null || h == null || strength <= 0f) {
            GLES30.glUniform1f(impactStrengthUniform, 0f)
            return
        }
        GLES30.glUniform3f(impactDirUniform, h.directionX, 0f, h.directionZ)
        GLES30.glUniform1f(impactStrengthUniform, strength)
        GLES30.glUniform1f(
            impactCosUniform,
            kotlin.math.cos(Math.toRadians(h.spreadDeg.toDouble())).toFloat(),
        )
        GLES30.glUniform2f(halfExtentUniform, scene.vehicle.glowExtentX, scene.vehicle.glowExtentZ)
    }

    private fun draw(
        mesh: Mesh,
        mvp: FloatArray,
        modelView: FloatArray,
        mode: Mode,
        alpha: Float = 1f,
        vertexCount: Int = mesh.vertexCount,
    ) {
        if (vertexCount == 0) return

        val buffer = buffers.getOrPut(mesh) { upload(mesh) }

        GLES30.glUniformMatrix4fv(mvpUniform, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelViewUniform, 1, false, modelView, 0)
        GLES30.glUniform4f(
            colourUniform,
            mesh.colour.r,
            mesh.colour.g,
            mesh.colour.b,
            mesh.colour.a * alpha,
        )
        GLES30.glUniform1i(modeUniform, mode.id)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glEnableVertexAttribArray(positionAttribute)
        GLES30.glVertexAttribPointer(positionAttribute, 3, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glDrawArrays(glMode(mesh.mode), 0, vertexCount)

        GLES30.glDisableVertexAttribArray(positionAttribute)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun upload(mesh: Mesh): Int {
        val names = IntArray(1)
        GLES30.glGenBuffers(1, names, 0)

        val data = ByteBuffer
            .allocateDirect(mesh.positions.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(mesh.positions)
        data.position(0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, names[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            mesh.positions.size * Float.SIZE_BYTES,
            data,
            GLES30.GL_STATIC_DRAW,
        )
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        return names[0]
    }

    private fun glMode(mode: DrawMode) = when (mode) {
        DrawMode.LINES -> GLES30.GL_LINES
        DrawMode.TRIANGLES -> GLES30.GL_TRIANGLES
        DrawMode.TRIANGLE_STRIP -> GLES30.GL_TRIANGLE_STRIP
    }

    private fun buildProgram(): Int {
        val vertex = compile(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)

        val id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, vertex)
        GLES30.glAttachShader(id, fragment)
        GLES30.glLinkProgram(id)

        val linked = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            Log.e(TAG, "Link failed: ${GLES30.glGetProgramInfoLog(id)}")
        }

        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        return id
    }

    private fun compile(type: Int, source: String): Int {
        val id = GLES30.glCreateShader(type)
        GLES30.glShaderSource(id, source)
        GLES30.glCompileShader(id)

        val compiled = IntArray(1)
        GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            // Silent shader failure is a black screen with no clue attached, which on
            // a demo day is the worst possible way to find out.
            Log.e(TAG, "Shader compile failed: ${GLES30.glGetShaderInfoLog(id)}")
        }
        return id
    }

    private companion object {
        const val TAG = "CR/Replay3d"
        const val BACKGROUND = 0.07f

        val VERTEX_SHADER = """
            #version 300 es
            uniform mat4 uMvp;
            uniform mat4 uModelView;
            in vec3 aPos;
            out vec3 vModel;
            out vec3 vView;
            void main() {
                vModel = aPos;
                vView = (uModelView * vec4(aPos, 1.0)).xyz;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """.trimIndent()

        /**
         * Three looks from one program.
         *
         * Normals come from screen-space derivatives of the view-space position, so
         * no normal data is stored. GLASS is a fresnel rim: faces seen edge-on glow,
         * faces seen square-on are nearly clear, which is what lets a solid-looking
         * shell stay see-through.
         *
         * The impact glow is angular. A fragment's direction from the vehicle centre
         * is normalised by the body shell's half-extents first, so "the side" means the
         * side of a long car the same way it means the side of a narrow bike, and the
         * glow falls off smoothly from the reported direction out to the spread.
         * It also fades towards the centre: without that, every fragment in the struck
         * direction lit up and the car showed a red wedge from its middle to its nose,
         * which reads as damage through the whole vehicle. Found on the device.
         */
        val FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            in vec3 vModel;
            in vec3 vView;
            uniform vec4 uColour;
            uniform int uMode;
            uniform vec3 uImpactDir;
            uniform float uImpactStrength;
            uniform float uImpactCos;
            uniform vec2 uHalfExtent;
            out vec4 fragColour;
            void main() {
                if (uMode == 0) {
                    fragColour = uColour;
                    return;
                }
                vec3 normal = normalize(cross(dFdx(vView), dFdy(vView)));
                float facing = abs(dot(normal, normalize(-vView)));
                vec3 base = uColour.rgb;
                float alpha = uColour.a;

                if (uMode == 1) {
                    base *= 0.45 + 0.55 * facing;
                } else {
                    float rim = pow(1.0 - facing, 2.0);
                    base = mix(base * 0.55, vec3(0.80, 0.90, 1.0), rim);
                    alpha = 0.10 + 0.78 * rim;
                }

                if (uImpactStrength > 0.0) {
                    vec2 d = vModel.xz / max(uHalfExtent, vec2(0.01));
                    float len = length(d);
                    if (len > 0.0001) {
                        float c = dot(d / len, normalize(uImpactDir.xz));
                        // Angular alone lights a wedge from the centre out to the nose.
                        // The radial term keeps it to the outer part of the struck end.
                        float edge = smoothstep(0.45, 0.95, len);
                        float g = smoothstep(uImpactCos, 1.0, c) * edge * uImpactStrength;
                        vec3 hot = mix(vec3(1.0, 0.58, 0.12), vec3(1.0, 0.14, 0.14), g);
                        base = mix(base, hot, g);
                        alpha = max(alpha, 0.25 + 0.65 * g);
                    }
                }
                fragColour = vec4(base, alpha);
            }
        """.trimIndent()
    }
}
