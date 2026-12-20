package studio.offline.wallpaper.live

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.*
import android.opengl.GLES20.*
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import studio.offline.wallpaper.data.matrix
import studio.offline.wallpaper.domain.Placement
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One EGL producer for the entire holder lifetime. Still uploads and video callbacks share its
 * thread. The codec owns only the separate input Surface, never the wallpaper's window surface.
 */
internal class Compositor(
    private val output: Surface,
    private val onReady: (Surface) -> Unit,
    private val onFailure: () -> Unit
) {
    private val thread = HandlerThread("WallpaperGL").apply { start() }
    private val gl = Handler(thread.looper)
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    @Volatile private var visible = false
    private var display=EGL14.EGL_NO_DISPLAY
    private var context=EGL14.EGL_NO_CONTEXT
    private var window=EGL14.EGL_NO_SURFACE
    private var input:Surface?=null
    private var texture:SurfaceTexture?=null
    private var width=1
    private var height=1
    private var imageW=0
    private var imageH=0
    private var videoW=1
    private var videoH=1
    private var moving=false
    private var videoFrame=false
    // Count new video buffers sent to this surface. A poster or resize redraw doesn't count.
    @Volatile var presentedFrames = 0L
        private set
    private var style=Placement()
    private var imageProgram=0
    private var videoProgram=0
    private val textures=IntArray(2)
    private val transform=FloatArray(16)
    private val identity=FloatArray(16).also { Matrix.setIdentityM(it,0) }
    private val positions=buffer(FloatArray(8))
    private val stillUv=buffer(floatArrayOf(0f,1f, 1f,1f, 0f,0f, 1f,0f))
    private val videoUv=buffer(floatArrayOf(0f,0f, 1f,0f, 0f,1f, 1f,1f))
    private var failed=false
    private val quad=FloatArray(8)

    fun start()=submit {
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version=IntArray(2)
        check(EGL14.eglInitialize(display,version,0,version,1))
        val config=arrayOfNulls<EGLConfig>(1)
        val count=IntArray(1)
        val attrs=intArrayOf(EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,
            EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display,attrs,0,config,0,1,count,0) && count[0]>0)
        context=EGL14.eglCreateContext(display,config[0],EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE),0)
        window=EGL14.eglCreateWindowSurface(display,config[0],output,intArrayOf(EGL14.EGL_NONE),0)
        check(EGL14.eglMakeCurrent(display,window,window,context))
        imageProgram=program(false)
        videoProgram=program(true)
        glGenTextures(2,textures,0)
        for ((index,target) in listOf(GL_TEXTURE_2D,GLES11Ext.GL_TEXTURE_EXTERNAL_OES).withIndex()) {
            glBindTexture(target,textures[index])
            glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
            glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        }
        texture=SurfaceTexture(textures[1]).apply {
            setOnFrameAvailableListener({ tex ->
                if (!closed) guarded {
                    // A decoder can queue its last frame just as the screen goes dark.
                    // Drain it on the GL thread even when hidden. Leaving it queued can
                    // prevent a new producer from delivering callbacks on the next wake.
                    tex.updateTexImage()
                    if (visible && moving) {
                        tex.getTransformMatrix(transform)
                        videoFrame=true
                        draw(newFrame = true)
                    }
                }
            },gl)
        }
        val surface=Surface(texture!!)
        input=surface
        ui.post { if(!closed) onReady(surface) }
    }

    fun size(w:Int,h:Int) = submit { width=w.coerceAtLeast(1);height=h.coerceAtLeast(1);draw() }
    fun visible(show:Boolean) {
        visible=show
        if(show) submit { draw() }
    }
    fun motion(value:Boolean,w:Int=1,h:Int=1) = submit {
        moving=value
        videoFrame=false
        videoW=w.coerceAtLeast(1)
        videoH=h.coerceAtLeast(1)
        if (value) texture?.setDefaultBufferSize(videoW,videoH)
        else texture?.updateTexImage() // Drop any pending image from the old producer.
        draw()
    }
    fun style(placement:Placement) = submit { style=placement;draw() }
    fun post(bitmap:Bitmap?, placement:Placement) {
        if (closed) { bitmap?.recycle();return }
        if (!gl.post {
            try {
                if (!closed) guarded {
                    style=placement
                    imageW=bitmap?.width ?: 0
                    imageH=bitmap?.height ?: 0
                    if(bitmap!=null) {
                        glBindTexture(GL_TEXTURE_2D,textures[0])
                        GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0)
                        check(glGetError()==GL_NO_ERROR)
                    }
                    draw()
                }
            } finally { bitmap?.recycle() }
        }) bitmap?.recycle()
    }
    private fun draw(newFrame: Boolean = false) {
        if (!visible || closed || window==EGL14.EGL_NO_SURFACE || !output.isValid) return
        val video=moving && videoFrame
        val w=if(video) videoW else imageW
        val h=if(video) videoH else imageH
        val bg=style.background
        glViewport(0,0,width,height)
        glClearColor((bg shr 16 and 255)/255f,(bg shr 8 and 255)/255f,(bg and 255)/255f,1f)
        glClear(GL_COLOR_BUFFER_BIT)
        if (w>0 && h>0) {
            val prog=if(video) videoProgram else imageProgram
            val target=if(video) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D
            glUseProgram(prog)
            quad[0]=0f;quad[1]=h.toFloat();quad[2]=w.toFloat();quad[3]=h.toFloat()
            quad[4]=0f;quad[5]=0f;quad[6]=w.toFloat();quad[7]=0f
            style.matrix(w,h,width,height).mapPoints(quad)
            for(i in 0..6 step 2) {
                quad[i]=quad[i]*2f/width-1f
                quad[i+1]=1f-quad[i+1]*2f/height
            }
            positions.position(0);positions.put(quad);positions.position(0)
            glEnableVertexAttribArray(0);glEnableVertexAttribArray(1)
            glVertexAttribPointer(0,2,GL_FLOAT,false,0,positions)
            glVertexAttribPointer(1,2,GL_FLOAT,false,0,if(video) videoUv else stillUv)
            glUniformMatrix4fv(glGetUniformLocation(prog,"matrix"),1,false,if(video) transform else identity,0)
            glUniform3f(glGetUniformLocation(prog,"adjust"),1f-style.dim,if(style.gray) 1f else 0f,style.warmth)
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(target,textures[if(video)1 else 0])
            glUniform1i(glGetUniformLocation(prog,"frame"),0)
            if(video) glDisable(GL_BLEND) else { glEnable(GL_BLEND);glBlendFunc(GL_ONE,GL_ONE_MINUS_SRC_ALPHA) }
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        }
        check(EGL14.eglSwapBuffers(display,window))
        if (newFrame && video) presentedFrames++
    }

    private fun submit(block:()->Unit) {
        if(!closed) gl.post { if(!closed) guarded(block) }
    }
    private fun guarded(block:()->Unit) {
        if (failed) return
        try { block() } catch(e:RuntimeException) {
            failed=true
            ui.post { if(!closed) onFailure() }
        }
    }
    fun close() {
        if(closed) return
        closed=true
        visible=false
        val latch=CountDownLatch(1)
        gl.post {
            try {
                input?.release()
                texture?.release()
                if(display!=EGL14.EGL_NO_DISPLAY) {
                    if(context!=EGL14.EGL_NO_CONTEXT) {
                        glDeleteTextures(2,textures,0)
                        glDeleteProgram(imageProgram);glDeleteProgram(videoProgram)
                    }
                    EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
                    if(window!=EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,window)
                    if(context!=EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context)
                    EGL14.eglReleaseThread()
                    EGL14.eglTerminate(display)
                }
            } finally { latch.countDown();thread.quitSafely() }
        }
        latch.await(650,TimeUnit.MILLISECONDS)
    }
    private fun buffer(values:FloatArray)=ByteBuffer.allocateDirect(values.size*4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values);position(0) }
    private fun program(video:Boolean):Int {
        val vertex = """
            attribute vec2 position;
            attribute vec2 uv;
            uniform mat4 matrix;
            varying vec2 tex;
            void main() {
                gl_Position=vec4(position,0.,1.);
                tex=(matrix*vec4(uv,0.,1.)).xy;
            }
        """
        val fragment=(if(video) "#extension GL_OES_EGL_image_external : require\n" else "") + """
            precision mediump float;
            uniform ${if(video) "samplerExternalOES" else "sampler2D"} frame;
            uniform vec3 adjust;
            varying vec2 tex;
            void main() {
                vec4 c=texture2D(frame,tex);
                float lum=dot(c.rgb,vec3(.213,.715,.072));
                c.rgb=mix(c.rgb,vec3(lum),adjust.y)*adjust.x*vec3(1.+.16*adjust.z,1.,1.-.16*adjust.z);
                gl_FragColor=c;
            }
        """
        fun shader(type:Int,src:String):Int {
            val id=glCreateShader(type)
            glShaderSource(id,src);glCompileShader(id)
            val ok=IntArray(1)
            glGetShaderiv(id,GL_COMPILE_STATUS,ok,0)
            check(ok[0]!=0) { glGetShaderInfoLog(id) }
            return id
        }
        val id=glCreateProgram()
        val v=shader(GL_VERTEX_SHADER,vertex);val f=shader(GL_FRAGMENT_SHADER,fragment)
        glAttachShader(id,v);glAttachShader(id,f)
        glBindAttribLocation(id,0,"position");glBindAttribLocation(id,1,"uv")
        glLinkProgram(id);glDeleteShader(v);glDeleteShader(f)
        val ok=IntArray(1)
        glGetProgramiv(id,GL_LINK_STATUS,ok,0)
        check(ok[0]!=0) { glGetProgramInfoLog(id) }
        return id
    }
}
