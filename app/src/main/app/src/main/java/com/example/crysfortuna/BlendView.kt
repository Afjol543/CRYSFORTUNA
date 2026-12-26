package com.example.crysfortuna

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class BlendView(ctx: Context, private val fw: Int, private val fh: Int) :
    GLSurfaceView(ctx), GLSurfaceView.Renderer {

    @Volatile var multiplier = 2
    @Volatile var sharpen = 0.3f
    var onStats: ((Int, Int) -> Unit)? = null

    private val lock = Any()
    private var pending: Bitmap? = null
    private var fresh = false

    private var prog = 0
    private val tex = IntArray(2)
    private var haveTwo = false
    private var step = 0
    private var lastReal = 0L
    private var realCount = 0
    private var outCount = 0
    private var statTime = 0L

    private val quad = floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f)
    private val buf = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder())
        .asFloatBuffer().apply { put(quad); position(0) }

    init {
        setEGLContextClientVersion(2)
        setZOrderOnTop(true)
        holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        setRenderer(this)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun pushFrame(img: Image) {
        val p = img.planes[0]
        val rowPad = p.rowStride - p.pixelStride * fw
        val bmp = Bitmap.createBitmap(fw + rowPad / p.pixelStride, fh, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(p.buffer)
        synchronized(lock) { pending?.recycle(); pending = bmp; fresh = true }
    }

    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        val vs = "attribute vec2 p;attribute vec2 t;varying vec2 v;void main(){v=t;gl_Position=vec4(p,0.,1.);}"
        val fs = "precision mediump float;varying vec2 v;uniform sampler2D a;uniform sampler2D b;" +
            "uniform float mixv;uniform float sh;uniform vec2 px;" +
            "void main(){vec4 c=mix(texture2D(a,v),texture2D(b,v),mixv);" +
            "vec4 n=texture2D(b,v+vec2(px.x,0.))+texture2D(b,v-vec2(px.x,0.))+texture2D(b,v+vec2(0.,px.y))+texture2D(b,v-vec2(0.,px.y));" +
            "gl_FragColor=c+(c-n*0.25)*sh;}"
        prog = link(vs, fs)
        GLES20.glGenTextures(2, tex, 0)
        for (t in tex) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
    }

    override fun onSurfaceChanged(g: GL10?, w: Int, h: Int) { GLES20.glViewport(0, 0, w, h) }

    override fun onDrawFrame(g: GL10?) {
        var bmp: Bitmap? = null
        synchronized(lock) { if (fresh) { bmp = pending; pending = null; fresh = false } }

        if (bmp != null) {
            val tmp = tex[0]; tex[0] = tex[1]; tex[1] = tmp
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp!!.recycle()
            if (tex[0] != 0 && realCount > 0) haveTwo = true
            step = 0
            realCount++
            lastReal = System.nanoTime()
        }
        if (!haveTwo) return

        val m = multiplier.coerceAtLeast(1)
        val s = step.coerceAtMost(m - 1)
        val mixv = (s + 1).toFloat() / m.toFloat()
        step++

        GLES20.glUseProgram(prog)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "a"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "b"), 1)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "mixv"), mixv)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "sh"), sharpen)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "px"), 1f / fw, 1f / fh)

        val pl = GLES20.glGetAttribLocation(prog, "p")
        val tl = GLES20.glGetAttribLocation(prog, "t")
        buf.position(0)
        GLES20.glVertexAttribPointer(pl, 2, GLES20.GL_FLOAT, false, 16, buf)
        GLES20.glEnableVertexAttribArray(pl)
        buf.position(2)
        GLES20.glVertexAttribPointer(tl, 2, GLES20.GL_FLOAT, false, 16, buf)
        GLES20.glEnableVertexAttribArray(tl)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        outCount++

        val now = System.currentTimeMillis()
        if (now - statTime >= 1000) {
            onStats?.invoke(realCount, outCount)
            realCount = 0; outCount = 0; statTime = now
        }
    }

    private fun link(v: String, f: String): Int {
        val vs = GLES20.glCreateShader(GLES20.GL_VERTEX_SHADER)
        GLES20.glShaderSource(vs, v); GLES20.glCompileShader(vs)
        val fs = GLES20.glCreateShader(GLES20.GL_FRAGMENT_SHADER)
        GLES20.glShaderSource(fs, f); GLES20.glCompileShader(fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        return p
    }
}
