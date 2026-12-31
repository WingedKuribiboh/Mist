package com.mist.launcher.ui

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES30
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.min
import kotlin.random.Random

/**
 * The "motes" scene from tools/Mist backgrounds.html: drifting vapor, dark until a wave of light
 * (always running top-right to bottom-left) sweeps through it. Fully procedural — every particle's
 * position and color comes from its own gl_VertexID through a hash, so there is nothing to upload.
 */
private const val MIST_GLSL = "#version 300 es\n"

private const val MIST_COMMON = """
precision highp float; precision highp int;
uniform vec2 res,seed; uniform float T,light,width; uniform vec3 accent,pulse[4];
const vec2 A=vec2(-.7733,-.6341),B=vec2(.6341,-.7733);
uint hu(ivec2 p){uint n=uint(p.x+65536)*1597334677u^uint(p.y+65536)*3812015801u;n=(n^(n>>15))*2246822519u;n=(n^(n>>13))*3266489917u;return n^(n>>16);}
float h1(ivec2 p){return float(hu(p)&0xffffffu)/16777215.;}
vec3 h3(ivec2 p){uint n=hu(p);return vec3(uvec3(n,n*1664525u+1013904223u,(n^(n>>9))*2654435761u)>>8)/16777215.;}
vec2 grad(ivec2 p){float a=h1(p)*6.2831853;return vec2(cos(a),sin(a));}
float noise(vec2 x){ivec2 i=ivec2(floor(x));vec2 f=fract(x),u=f*f*f*(f*(f*6.-15.)+10.);
 return mix(mix(dot(grad(i),f),dot(grad(i+ivec2(1,0)),f-vec2(1,0)),u.x),mix(dot(grad(i+ivec2(0,1)),f-vec2(0,1)),dot(grad(i+ivec2(1,1)),f-vec2(1,1)),u.x),u.y);}
float ring(vec2 p){float s=0.;for(int i=0;i<4;i++){float a=pulse[i].z;if(a<0.)continue;float d=(length(p-pulse[i].xy)-a*.95)/(.09+.1*a);s+=exp(-d*d)*exp(-a*1.5)*smoothstep(0.,.08,a);}return s;}
// the light: 0 between waves, so nothing shows there. Taps add rings to it.
float wave(vec2 p){vec2 P=p*4.2,q=vec2(dot(P,A),dot(P,B));q.x+=1.1*sin(q.y*.21+T*.13+seed.x);
 float n=.62*sin(q.x*.52-T*.83+seed.y)+.85*noise(vec2(q.x*.17-T*.27,q.y*.09)+seed)+.3*noise(vec2(q.x*.36-T*.55,q.y*.2)+seed+31.7);
 float w=smoothstep(-.14,.88,n+(width-1.)*.45);return (1.7*pow(w,2.1)+2.6*ring(p))*light;}
"""

private const val MIST_MOTES_VS = """
out float a,soft;
vec2 flow(vec2 p,float s){return (cos(dot(p,vec2(1.,.35))+s)*vec2(.35,-1.)+cos(dot(p,vec2(-.55,1.15))-s*1.3+2.1)*vec2(1.15,.55)+cos(dot(p,vec2(.9,-1.05))+s*.8+4.4)*vec2(-1.05,-.9))*.45;}
void main(){
 vec3 r=h3(ivec2(gl_VertexID,17)),q=h3(ivec2(gl_VertexID,911));float mn=min(res.x,res.y);vec2 ext=res/mn+.3;
 vec2 p=mod((r.xy*2.-1.)*ext+A*T*(.05+.13*r.z)+ext,2.*ext)-ext;
 float s=T*.22;p+=.24*flow(p*2.1+seed,s)*(.6+.5*r.z);p+=.1*flow(p*4.6+seed+5.,s*1.4);p+=.045*flow(p*10.+seed,s*1.9);
 for(int i=0;i<4;i++){float g=pulse[i].z;if(g<0.)continue;vec2 d=p-pulse[i].xy;float l=length(d)+1e-3,k=(l-g*.95)/.22;p+=d/l*.17*exp(-k*k)*exp(-g*1.1);}
 float L=wave(p),z=r.z,size,st=1.-abs(noise(p*2.3-A*T*.16+seed+.22*flow(p*3.1,s*1.3))*2.6);
 L*=.12+2.1*pow(max(st,0.),3.5);
 if(q.x>.997){size=mn*(.018+.03*z);a=.1;soft=0.;}
 else if(q.x>.93){size=mn*(.07+.12*q.y);a=.03;soft=1.;}
 else{size=max(1.3,mn*(.0016+.0034*z*z));a=.4+.6*z;soft=.5;}
 a*=min(L,2.2);gl_PointSize=size;gl_Position=a<.002?vec4(9,9,9,1):vec4(p*mn/res,0,1);}
"""

private const val MIST_MOTES_FS = """
in float a,soft; uniform vec3 bg; uniform float overlay; out vec4 o;
void main(){float d=length(gl_PointCoord*2.-1.);if(d>1.)discard;
 float k=soft>.75?pow(1.-d*d,2.):soft>.25?1.-smoothstep(.35,1.,d):(1.-smoothstep(.86,1.,d))*(.55+.45*d);
 float g=fract(52.9829189*fract(dot(gl_FragCoord.xy+a*999.,vec2(.06711056,.00583715))));
 // Always translucent: the base layer's own opacity comes from the gradient quad drawn under it, not
 // from this pass, so a dim mote lets that glow show through instead of blotting it out as near-black.
 // The same absolute nudge away from bg reads as a much smaller relative step near white than near
 // black, so a light bg gets a stronger pull to land at a similarly visible result — but the rare big,
 // soft==0 ones are already plenty visible by sheer size, so the same pull would turn them into obvious
 // bubbles; only the haze and the small bright points get it. Over hero art the backdrop is not the flat
 // bg colour this is sized for, so the pull would just paint pale blobs over the art; left alone there.
 float bgLum=overlay>.5?0.:dot(bg,vec3(.299,.587,.114));
 float softBoost=soft>.75?2.4:soft>.25?1.6:1.;
 float al=clamp(a*k*1.8*mix(1.,softBoost,bgLum),0.,1.);
 // A dim mote's own colour leans toward bg, not toward black: over a dark bg that is no different, but
 // over a light one a whole drifting field of dim, nearly-opaque motes no longer compounds into a dark
 // smudge no amount of translucency on its own fixes — each one now fades into the page instead.
 vec3 col=mix(bg,accent,al)+(g-.5)/255.*step(.004,a*k);
 o=vec4(col,al);}
"""

/** Drawn as a plain fullscreen triangle before the motes, so the corner glow is baked into the surface
 * itself instead of a separate Compose layer drawn behind this view — fine for a TextureView, which
 * composites like any ordinary View, but a plain SurfaceView's own surface sits behind the window's
 * normal content and silently erases anything drawn behind it in Compose, no matter the declared
 * z-order (the reason this whole background moved off GLSurfaceView — see [MistBackground]).
 * gl_FragCoord has its origin at the bottom-left, unlike Compose's top-left, so the glow's corner is
 * pinned to res.y (the top edge) rather than 0. */
private const val MIST_BG_VS = """
void main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(p*2.-1.,0,1);}
"""

private const val MIST_BG_FS = """
precision highp float; uniform vec2 res; uniform vec3 glow,bg; out vec4 o;
void main(){vec2 c=vec2(res.x*.85,res.y);float t=clamp(length(gl_FragCoord.xy-c)/(res.x*.7),0.,1.);
 // Mixing a given weight of glow into bg desaturates far more over a near-white bg than a near-black
 // one — the same weight that reads as a rich, dim accent over black fades to a pale wash over white.
 // More weight there keeps the glow looking like the same colour in both themes.
 float bgLum=dot(bg,vec3(.299,.587,.114));
 float w=(1.-t)*.28*mix(1.,2.6,bgLum);
 o=vec4(mix(bg,glow,w),1.);}
"""

/** Lower than the prototype's own 70k default — this runs continuously behind a UI, not as a one-off demo. */
private const val MOTE_COUNT = 32_000

/** Slower than the prototype's own default (1) — this sits behind a UI people read, not a demo to watch. */
private const val MIST_SPEED = 0.35f

private fun compileMistShader(type: Int, src: String): Int {
    val id = GLES30.glCreateShader(type)
    GLES30.glShaderSource(id, src)
    GLES30.glCompileShader(id)
    val status = IntArray(1)
    GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, status, 0)
    check(status[0] != 0) { GLES30.glGetShaderInfoLog(id) }
    return id
}

/** The GL state and per-frame draw, independent of which [MistTextureRenderer] drives it — the
 * full-screen base layer and the hero-art overlay both render through a TextureView, just with
 * different flags (see [MistBackground]). Public (not just the file-private helpers it calls) so a
 * native view outside Compose — the app switcher, say — can host the exact same background. */
class MistGL(private val overlay: Boolean) {
    private var prog = 0
    private val uniforms = HashMap<String, Int>()
    private fun u(name: String) = uniforms.getOrPut(name) { GLES30.glGetUniformLocation(prog, name) }
    private var bgProg = 0
    private val bgUniforms = HashMap<String, Int>()
    private fun bgU(name: String) = bgUniforms.getOrPut(name) { GLES30.glGetUniformLocation(bgProg, name) }
    private var vao = 0
    private var width = 1
    private var height = 1
    private var lastNanos = 0L
    private var t = Random.nextFloat() * 60f
    private val seed = floatArrayOf(Random.nextFloat() * 90f, Random.nextFloat() * 90f)
    @Volatile var accent = floatArrayOf(0.18f, 0.49f, 1f)
    @Volatile var glow = floatArrayOf(0.1f, 0.62f, 1f)
    @Volatile var bg = floatArrayOf(0f, 0f, 0f)
    private val pulse = FloatArray(12) { if (it % 3 == 2) -1f else 0f }

    fun onSurfaceCreated() {
        val vs = compileMistShader(GLES30.GL_VERTEX_SHADER, MIST_GLSL + MIST_COMMON + MIST_MOTES_VS)
        val fs = compileMistShader(GLES30.GL_FRAGMENT_SHADER, MIST_GLSL + MIST_COMMON + MIST_MOTES_FS)
        prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { GLES30.glGetProgramInfoLog(prog) }
        val bgVs = compileMistShader(GLES30.GL_VERTEX_SHADER, MIST_GLSL + MIST_BG_VS)
        val bgFs = compileMistShader(GLES30.GL_FRAGMENT_SHADER, MIST_GLSL + MIST_BG_FS)
        bgProg = GLES30.glCreateProgram()
        GLES30.glAttachShader(bgProg, bgVs)
        GLES30.glAttachShader(bgProg, bgFs)
        GLES30.glLinkProgram(bgProg)
        val bgStatus = IntArray(1)
        GLES30.glGetProgramiv(bgProg, GLES30.GL_LINK_STATUS, bgStatus, 0)
        check(bgStatus[0] != 0) { GLES30.glGetProgramInfoLog(bgProg) }
        val vaoArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]
        GLES30.glClearColor(0f, 0f, 0f, if (overlay) 0f else 1f)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE)
        lastNanos = 0L
    }

    fun onSurfaceChanged(w: Int, h: Int) {
        GLES30.glViewport(0, 0, w, h)
        width = w
        height = h
    }

    fun drawFrame() {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else min(0.05f, (now - lastNanos) / 1_000_000_000f)
        lastNanos = now
        t += dt * MIST_SPEED
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindVertexArray(vao)
        // Only the full-screen base layer pools a glow in the corner; the hero-art overlay has its own,
        // drawn in Compose directly onto the art, which is not behind anything that would erase it.
        if (!overlay) {
            GLES30.glUseProgram(bgProg)
            GLES30.glUniform2f(bgU("res"), width.toFloat(), height.toFloat())
            GLES30.glUniform3f(bgU("glow"), glow[0], glow[1], glow[2])
            GLES30.glUniform3f(bgU("bg"), bg[0], bg[1], bg[2])
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }
        GLES30.glUseProgram(prog)
        GLES30.glUniform2f(u("res"), width.toFloat(), height.toFloat())
        GLES30.glUniform2f(u("seed"), seed[0], seed[1])
        GLES30.glUniform1f(u("T"), t)
        GLES30.glUniform1f(u("light"), 1f)
        GLES30.glUniform1f(u("width"), 1f)
        GLES30.glUniform3f(u("accent"), accent[0], accent[1], accent[2])
        // Every instance of this shader — the base layer, the hero-art overlay, the app switcher's own
        // copy — leans a dim mote toward the theme's own background the same way, light or dark.
        GLES30.glUniform3f(u("bg"), bg[0], bg[1], bg[2])
        GLES30.glUniform1f(u("overlay"), if (overlay) 1f else 0f)
        GLES30.glUniform3fv(u("pulse"), 4, pulse, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, MOTE_COUNT)
    }
}

/** Drives [MistGL] from a TextureView: unlike a SurfaceView (whose own surface is positioned by the
 * window manager, independently of normal view layout and composited behind or above *everything* in
 * the window regardless of z-order, and which was the cause both of the hero overlay once bleeding
 * over the whole screen, and of the corner glow and list content tearing against each other on the
 * base layer), a TextureView composites as an ordinary View's content, so it only ever sits above
 * what comes before it in the same part of the layout, and scrolls/animates in lockstep with it.
 * Public for the same reason as [MistGL]. */
class MistTextureRenderer(private val gl: MistGL) : TextureView.SurfaceTextureListener {
    private var thread: RenderThread? = null

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        thread = RenderThread(st, width, height).apply { start() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        thread?.resize(width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        thread?.shutdown()
        thread = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private inner class RenderThread(private val st: SurfaceTexture, w: Int, h: Int) : Thread("MistOverlayGL") {
        @Volatile private var running = true
        @Volatile private var pendingSize: Pair<Int, Int>? = w to h

        fun resize(w: Int, h: Int) {
            pendingSize = w to h
        }

        fun shutdown() {
            running = false
            join(500)
        }

        override fun run() {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val attrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, numConfigs, 0)
            val config = configs[0]!!
            val contextAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttrs, 0)
            val surface = EGL14.eglCreateWindowSurface(display, config, Surface(st), intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(display, surface, surface, context)
            // 0, not 1: this surface has no real display to vsync against (it only feeds a texture the
            // TextureView samples later, on its own schedule), and blocking here for a vsync that never
            // comes is what let the producer and the BufferQueue's consumer fall out of step — showing
            // a stale buffer (a torn, blocky mix of two frames) instead of always the latest one.
            EGL14.eglSwapInterval(display, 0)
            gl.onSurfaceCreated()
            try {
                while (running) {
                    pendingSize?.let { (w, h) -> gl.onSurfaceChanged(w, h); pendingSize = null }
                    gl.drawFrame()
                    EGL14.eglSwapBuffers(display, surface)
                    sleep(16)
                }
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
            }
        }
    }
}

/** The app's general backdrop — drifting, wave-lit vapor in the current accent color. Screens with
 * their own art (a game's hero image, a store page's tint) paint over this; everywhere else it shows.
 * With [overlay], it instead draws translucently on top of whatever came right before it in the same
 * part of the layout (a hero image, say) — see [MistTextureRenderer] for why both render through a
 * TextureView rather than a GLSurfaceView. */
@Composable
fun MistBackground(modifier: Modifier = Modifier, overlay: Boolean = false, accent: Color = Palette.accent) {
    val gl = remember(overlay) { MistGL(overlay) }
    LaunchedEffect(accent) {
        gl.accent = floatArrayOf(accent.red, accent.green, accent.blue)
    }
    val glow = Palette.accentDeep
    LaunchedEffect(glow) {
        gl.glow = floatArrayOf(glow.red, glow.green, glow.blue)
    }
    // The corner glow fades into this at its edges, so it reads as the theme's own background
    // (black in dark mode, white in light mode) rather than a hardcoded black no matter the theme.
    val bg = Palette.bg
    LaunchedEffect(bg) {
        gl.bg = floatArrayOf(bg.red, bg.green, bg.blue)
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = !overlay
                surfaceTextureListener = MistTextureRenderer(gl)
            }
        },
    )
}
