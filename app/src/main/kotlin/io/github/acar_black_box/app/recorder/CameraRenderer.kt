package io.github.acar_black_box.app.recorder

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import kotlin.math.abs

/**
 * Copies the single camera stream to the encoder and, when the activity is visible, to the
 * viewfinder, on its own OpenGL thread. Plugging in or out either output never touches the camera.
 */
internal class CameraRenderer {
    private val thread = HandlerThread("CameraRenderer").apply { start() }
    private val handler = Handler(thread.looper)

    private lateinit var egl: Egl
    private lateinit var program: OesProgram
    private var texture = 0
    private var cameraTexture: SurfaceTexture? = null
    private var cameraSurface: Surface? = null
    private val textureMatrix = FloatArray(16)

    private var viewfinder: Output? = null
    private var encoder: Output? = null
    private var encoderSurface: Surface? = null
    private var encoderFrames: ((timestampNs: Long) -> Unit)? = null
    private var cameraBufferSize: Size? = null

    /** Rotation that shows the camera images upright on the portrait screen. */
    @Volatile
    var viewfinderRotationDegrees = 0

    init {
        runAndWait {
            egl = Egl()
            program = OesProgram()
            texture = program.newTexture()
        }
    }

    /** A surface for the camera to draw into, of [size]; the previous one, if any, is released. */
    fun cameraSurface(size: Size): Surface = runAndWait {
        cameraSurface?.release()
        cameraTexture?.release()
        val surfaceTexture = SurfaceTexture(texture).apply {
            setDefaultBufferSize(size.width, size.height)
            setOnFrameAvailableListener({ drawFrame() }, handler)
        }
        cameraTexture = surfaceTexture
        cameraBufferSize = size
        Surface(surfaceTexture).also { cameraSurface = it }
    }

    fun attachViewfinder(surface: Surface, width: Int, height: Int) = runAndWait {
        viewfinder?.let { egl.release(it.eglSurface) }
        viewfinder = Output(egl.windowSurface(surface), width, height)
    }

    /** Returns once the viewfinder surface is no longer used, so that its owner may destroy it. */
    fun detachViewfinder() = runAndWait {
        viewfinder?.let { egl.release(it.eglSurface) }
        viewfinder = null
    }

    /**
     * Starts drawing every camera frame into the encoder's input [surface]; [onFrame] runs on the
     * renderer thread before each frame, with its timestamp on the [System.nanoTime] clock.
     */
    fun attachEncoder(surface: Surface, width: Int, height: Int, onFrame: (timestampNs: Long) -> Unit) = runAndWait {
        encoder?.let { egl.release(it.eglSurface) }
        encoder = Output(egl.windowSurface(surface), width, height)
        encoderSurface = surface
        encoderFrames = onFrame
    }

    /**
     * Stops drawing into [surface]. Does nothing if another encoder was attached since: a new
     * Recording may start before the last one has finished.
     */
    fun detachEncoder(surface: Surface) = runAndWait {
        if (encoderSurface !== surface) return@runAndWait
        encoder?.let { egl.release(it.eglSurface) }
        encoder = null
        encoderSurface = null
        encoderFrames = null
    }

    fun release() {
        runAndWait {
            listOfNotNull(viewfinder, encoder).forEach { egl.release(it.eglSurface) }
            cameraSurface?.release()
            cameraTexture?.release()
            egl.close()
        }
        thread.quitSafely()
    }

    private fun drawFrame() {
        val surfaceTexture = cameraTexture ?: return
        egl.makeCurrent(egl.pbuffer)
        surfaceTexture.updateTexImage()
        surfaceTexture.getTransformMatrix(textureMatrix)
        viewfinder?.let { output ->
            egl.makeCurrent(output.eglSurface)
            program.draw(texture, textureMatrix, fillCenter(output), output.width, output.height)
            egl.swap(output.eglSurface)
        }
        encoder?.let { output ->
            val timestampNs = toNanoTime(surfaceTexture.timestamp)
            encoderFrames?.invoke(timestampNs)
            egl.makeCurrent(output.eglSurface)
            program.draw(texture, textureMatrix, IDENTITY, output.width, output.height)
            // Images keep the sensor's orientation: the MP4 carries a rotation hint instead.
            EGLExt.eglPresentationTimeANDROID(egl.display, output.eglSurface, timestampNs)
            egl.swap(output.eglSurface)
        }
    }

    /** Rotates the camera image upright and scales it to fill [output], cropping what overflows. */
    private fun fillCenter(output: Output): FloatArray {
        val rotation = viewfinderRotationDegrees
        val buffer = cameraBufferSize ?: return IDENTITY
        val bufferAspect = buffer.width.toFloat() / buffer.height
        val imageAspect = if (rotation % 180 == 0) bufferAspect else 1 / bufferAspect
        val viewAspect = output.width.toFloat() / output.height
        val scale = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        if (imageAspect > viewAspect) {
            Matrix.scaleM(scale, 0, imageAspect / viewAspect, 1f, 1f)
        } else {
            Matrix.scaleM(scale, 0, 1f, viewAspect / imageAspect, 1f)
        }
        val rotate = FloatArray(16).also { Matrix.setRotateM(it, 0, -rotation.toFloat(), 0f, 0f, 1f) }
        return FloatArray(16).also { Matrix.multiplyMM(it, 0, scale, 0, rotate, 0) }
    }

    /**
     * Camera timestamps run either on the monotonic clock or on the boot-time clock, depending on the
     * device; audio uses the monotonic one. Picks whichever is closer and converts.
     */
    private fun toNanoTime(cameraTimestampNs: Long): Long {
        val monotonic = System.nanoTime()
        val bootTime = SystemClock.elapsedRealtimeNanos()
        return if (abs(cameraTimestampNs - monotonic) <= abs(cameraTimestampNs - bootTime)) {
            cameraTimestampNs
        } else {
            cameraTimestampNs - (bootTime - monotonic)
        }
    }

    private fun <T> runAndWait(block: () -> T): T {
        if (Thread.currentThread() == thread) return block()
        val done = CountDownLatch(1)
        var result: Result<T>? = null
        handler.post {
            result = runCatching(block)
            done.countDown()
        }
        done.await()
        return result!!.getOrThrow()
    }

    private class Output(val eglSurface: EGLSurface, val width: Int, val height: Int)

    private companion object {
        val IDENTITY = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    }
}

/** An EGL context able to draw into encoder surfaces, with a 1x1 pbuffer when nothing else is current. */
private class Egl {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    val pbuffer: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "No recordable EGL config"
        }
        config = configs[0]!!
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        pbuffer = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        makeCurrent(pbuffer)
    }

    fun windowSurface(surface: Surface): EGLSurface =
        EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            .also { check(it != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" } }

    fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
    }

    fun swap(surface: EGLSurface) {
        EGL14.eglSwapBuffers(display, surface)
    }

    fun release(surface: EGLSurface) {
        makeCurrent(pbuffer)
        EGL14.eglDestroySurface(display, surface)
    }

    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, pbuffer)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}

/** Draws the camera's external texture on a full-screen quad. */
private class OesProgram {
    private val program = link(
        """
        attribute vec4 aPosition;
        attribute vec4 aTextureCoord;
        uniform mat4 uMvpMatrix;
        uniform mat4 uTextureMatrix;
        varying vec2 vTextureCoord;
        void main() {
            gl_Position = uMvpMatrix * aPosition;
            vTextureCoord = (uTextureMatrix * aTextureCoord).xy;
        }
        """,
        """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 vTextureCoord;
        uniform samplerExternalOES sTexture;
        void main() {
            gl_FragColor = texture2D(sTexture, vTextureCoord);
        }
        """,
    )
    private val position = GLES20.glGetAttribLocation(program, "aPosition")
    private val textureCoord = GLES20.glGetAttribLocation(program, "aTextureCoord")
    private val mvpMatrix = GLES20.glGetUniformLocation(program, "uMvpMatrix")
    private val textureMatrix = GLES20.glGetUniformLocation(program, "uTextureMatrix")
    private val quad = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val quadTexture = floats(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

    fun newTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return textures[0]
    }

    fun draw(texture: Int, textureTransform: FloatArray, mvp: FloatArray, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glUniformMatrix4fv(mvpMatrix, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(textureMatrix, 1, false, textureTransform, 0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(textureCoord)
        GLES20.glVertexAttribPointer(textureCoord, 2, GLES20.GL_FLOAT, false, 0, quadTexture)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glDisableVertexAttribArray(textureCoord)
    }

    private fun link(vertexSource: String, fragmentSource: String): Int {
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, vertexSource))
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource))
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "Cannot link: ${GLES20.glGetProgramInfoLog(program)}" }
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source.trimIndent())
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "Cannot compile: ${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private fun floats(vararg values: Float): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).apply { position(0) }
}
