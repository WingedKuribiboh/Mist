package com.mist.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One game logo dissolving into a swirling cloud of dust that reforms into the next, ported from
 * a WebGL prototype (tools/logo-morph.html). [GameLogo] hosts this on one persistent GLES 3.0
 * surface, dissolving towards whatever `target` it's given each time that changes.
 */
private const val GLSL = "#version 300 es\n"

private const val COMMON = """
precision highp float; precision highp int;
uniform vec2 sd,dir;
float h21(ivec2 p){uint n=uint(p.x+4096)*1597334677u^uint(p.y+4096)*3812015801u;n=(n^(n>>15))*2246822519u;n^=n>>13;return float(n&0xffffffu)/16777215.;}
float vn(vec2 p){ivec2 i=ivec2(floor(p));vec2 f=fract(p);f=f*f*(3.-2.*f);
 return mix(mix(h21(i),h21(i+ivec2(1,0)),f.x),mix(h21(i+ivec2(0,1)),h21(i+ivec2(1,1)),f.x),f.y);}
float order(vec2 p,vec2 hs,float seed){vec2 w=p*hs+sd;
 float n=.6*vn(w*5.+seed)+.28*vn(w*13.+seed)+.12*vn(w*41.+seed);
 return clamp(.62*n+.38*(dot(p,dir)*.5+.5),0.,1.);}
float tOut(vec2 p,vec2 hs){return .01+.34*order(p,hs,3.);}
float tIn(vec2 p,vec2 hs){return .58+.36*order(p,hs,71.);}
"""

private const val PARTICLE_VS = """
layout(location=0) in vec2 aPos; layout(location=1) in vec2 bPos;
layout(location=2) in vec4 aCol; layout(location=3) in vec4 bCol; layout(location=4) in vec4 rnd;
uniform float t,secs,swirl,turb,spread,rise,soft,H,asp; uniform vec2 hsA,hsB; uniform vec2 gap;
uniform vec4 vx[5];
out vec4 vCol; out float vEnv;
vec2 flow(vec2 p,float s){vec2 v=vec2(0);
 v+=cos(dot(p,vec2(1.,.35))+s)*vec2(.35,-1.);
 v+=cos(dot(p,vec2(-.55,1.15))-s*1.3+2.1)*vec2(1.15,.55);
 v+=cos(dot(p,vec2(.9,-1.05))+s*.8+4.4)*vec2(-1.05,-.9);
 v+=cos(dot(p,vec2(1.6,.7))-s*.6+1.2)*vec2(.7,-1.6)*.5;
 return v*.4;}
void main(){
 float t0=tOut(aPos,hsA),t1=tIn(bPos,hsB);
 float u=clamp((t-t0)/(t1-t0),0.,1.);
 float k=pow(u,mix(.6,1.75,.75*vn(aPos*hsA*2.6+sd+7.)+.25*rnd.y));
 float e=k*k*k*(k*(k*6.-15.)+10.);
 float env=pow(4.*k*(1.-k),1.4);
 vec2 p=mix(aPos*hsA+vec2(hsA.x-asp,0),bPos*hsB+vec2(hsB.x-asp,0),e);
 float w=secs*t;
 vec2 R=max(hsA,hsB);
 vec2 wander=vec2(vn(p*1.7+sd+19.),vn(p*1.7+sd+47.))-.5;
 p+=env*spread*(p*mix(-.15,.75,vn(p*2.2+sd))+wander*vec2(.8,1.)+(rnd.zy-.5)*.12);
 for(int i=0;i<5;i++){vec4 v=vx[i];float fi=float(i);
  vec2 ce=v.xy*R+.16*vec2(sin(w*1.1+fi*2.4+sd.x),cos(w*.9+fi*1.7+sd.y)),d=p-ce;
  float a=6.2831853*swirl*v.w*k*exp(-dot(d,d)/(v.z*v.z)),cs=cos(a),sn=sin(a);
  p=mix(p,ce+mat2(cs,sn,-sn,cs)*d,min(1.,env*1.3));}
 float amp=.2*turb*env,f=1.9;
 for(int i=0;i<5;i++){float a=sd.x+float(i)*2.4,cs=cos(a),sn=sin(a);mat2 M=mat2(cs,sn,-sn,cs);
  p+=amp*(flow(M*p*f+sd+float(i)*7.3,w*.8+rnd.w*.35)*M);f*=1.85;amp*=.58;}
 p.y+=env*rise*(.08+.45*rnd.x*rnd.x);
 vec2 lim=vec2(asp,1.)*.93,q=abs(p)/lim; p=mix(p,sign(p)*lim*mix(q,.6+.4*tanh((q-.6)/.4),step(.6,q)),min(1.,env*2.));
 gl_Position=vec4(p.x/asp,p.y,0,1);
 float puff=smoothstep(.76,1.,rnd.x)*min(soft,1.);
 float g=1.+env*(puff*(10.+20.*soft)+soft*1.2);
 float px=mix(gap.x,gap.y,e)*H*.5;
 gl_PointSize=max(1.,px*1.7*g);
 float m=smoothstep(.28,.72,k+(rnd.y-.5)*.22);
 vec3 col=sqrt(mix(aCol.rgb*aCol.rgb,bCol.rgb*bCol.rgb,m));
 col*=1.+env*.35*(rnd.w-.4);
 float al=mix(aCol.a,bCol.a,e)*mix(1.,mix(mix(.85,.34,min(soft,1.)),.12,smoothstep(0.,.3,puff)),min(1.,env*1.6));
 al*=step(t0,t)*(1.-smoothstep(t1,t1+.04,t));
 vCol=vec4(col,al); vEnv=env;
}
"""

private const val PARTICLE_FS = """
in vec4 vCol; in float vEnv; uniform float glow; out vec4 o;
void main(){float d=length(gl_PointCoord*2.-1.);
 float a=mix(1.-smoothstep(.75,1.,d),exp(-d*d*3.2)*(1.-smoothstep(.7,1.,d)),min(1.,vEnv*2.))*vCol.a;
 if(a<.003)discard; o=vec4(vCol.rgb*a,a*(1.-glow*vEnv));}
"""

private const val LOGO_VS = """
uniform vec2 hs; uniform float asp; out vec2 q;
void main(){q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.;gl_Position=vec4((q.x*hs.x+(hs.x-asp))/asp,q.y*hs.y,0,1);}
"""

private const val LOGO_FS = """
in vec2 q; uniform sampler2D tex; uniform vec2 hs; uniform float t,leaving; out vec4 o;
void main(){float t0=tOut(q,hs),t1=tIn(q,hs);
 float a=leaving>.5?1.-smoothstep(t0,t0+.03,t):smoothstep(t1-.035,t1,t);
 if(t<=0.)a=leaving; if(t>=1.)a=1.-leaving;
 o=texture(tex,vec2(q.x,-q.y)*.5+.5)*a;}
"""

/** Matches the prototype's own reference config: a plain soft dissolve, no swirl/turbulence/drift. */
private const val PARTICLE_COUNT = 40_000
private const val SECS = 0.5f
private const val SWIRL = 0f
private const val TURB = 0f
private const val SPREAD = 0f
private const val RISE = 0f
private const val SOFT = 1f
private const val GLOW = 0.1f

private class PreparedLogo(val bitmap: Bitmap, val px: IntArray, val cover: Float)

/** Trims transparent padding, caps the longest side, and collects the indices of visible pixels. */
private fun prepareLogo(src: Bitmap): PreparedLogo? {
    val k = min(1f, 320f / max(src.width, src.height))
    val w = max(1, (src.width * k).roundToInt())
    val h = max(1, (src.height * k).roundToInt())
    val scaled = if (w != src.width || h != src.height) Bitmap.createScaledBitmap(src, w, h, true) else src
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
    for (j in 0 until h) for (i in 0 until w) {
        if ((pixels[j * w + i] ushr 24) and 0xFF > 8) {
            if (i < x0) x0 = i; if (i > x1) x1 = i; if (j < y0) y0 = j; if (j > y1) y1 = j
        }
    }
    if (x1 < 0) return null
    val tw = x1 - x0 + 1
    val th = y1 - y0 + 1
    val trimmed = Bitmap.createBitmap(scaled, x0, y0, tw, th)
    val tpix = IntArray(tw * th)
    trimmed.getPixels(tpix, 0, tw, 0, 0, tw, th)
    var visible = 0
    for (i in tpix.indices) if ((tpix[i] ushr 24) and 0xFF > 50) visible++
    if (visible == 0) return null
    val px = IntArray(visible)
    var o = 0
    for (i in tpix.indices) if ((tpix[i] ushr 24) and 0xFF > 50) px[o++] = i
    return PreparedLogo(trimmed, px, visible.toFloat() / (tw * th))
}

/** Plain parallel arrays instead of boxed per-particle objects — building this for 100k particles
 * twice per transition made boxing and a HashMap-backed sort the whole visible cause of a startup
 * pause, so this stays allocation-light on purpose. */
private class SampleBuf(val q: IntArray, val x: FloatArray, val y: FloatArray)

/** Packs a (small, bounded) float key and an index into one sortable long — ascending `Arrays.sort`
 * on primitives, no boxing — then recovers the index. Keys here are always within ±2, so the +10
 * offset keeps `floatToRawIntBits` ordering consistent (same-sign positive floats sort as plain ints). */
private fun packKey(key: Float, index: Int): Long =
    (java.lang.Float.floatToRawIntBits(key + 10f).toLong() shl 32) or (index.toLong() and 0xFFFFFFFFL)

private fun unpackIndex(packed: Long): Int = (packed and 0xFFFFFFFFL).toInt()

/** Evenly spread picks across the visible pixels, sorted into columns so neighbours travel together. */
private fun sampleLogo(p: PreparedLogo, n: Int, rnd: Random): SampleBuf {
    val w = p.bitmap.width
    val h = p.bitmap.height
    val m = p.px.size
    val q = IntArray(n)
    val x = FloatArray(n)
    val y = FloatArray(n)
    val byX = LongArray(n)
    for (i in 0 until n) {
        val qi = p.px[min(m - 1, ((i + rnd.nextFloat()) * m / n).toInt())]
        q[i] = qi
        val xi = (qi % w + rnd.nextFloat()) / w * 2f - 1f
        x[i] = xi
        y[i] = 1f - ((qi / w) + rnd.nextFloat()) / h * 2f
        byX[i] = packKey(xi + (rnd.nextFloat() - 0.5f) * 0.12f, i)
    }
    java.util.Arrays.sort(byX)
    val step = ceil(sqrt(n.toDouble())).toInt()
    val outQ = IntArray(n)
    val outX = FloatArray(n)
    val outY = FloatArray(n)
    val byY = LongArray(step)
    var o = 0
    var i = 0
    while (i < n) {
        val end = min(i + step, n)
        val len = end - i
        for (k in 0 until len) byY[k] = packKey(y[unpackIndex(byX[i + k])], unpackIndex(byX[i + k]))
        java.util.Arrays.sort(byY, 0, len)
        for (k in 0 until len) {
            val ci = unpackIndex(byY[k])
            outQ[o] = q[ci]; outX[o] = x[ci]; outY[o] = y[ci]; o++
        }
        i += step
    }
    return SampleBuf(outQ, outX, outY)
}

/** Everything one dissolve run needs on the GL thread; built off it since it reads logo pixels. */
class LogoTransitionData internal constructor(
    val bitmapFrom: Bitmap,
    val bitmapTo: Bitmap,
    val posFrom: FloatArray,
    val posTo: FloatArray,
    val colFrom: ByteArray,
    val colTo: ByteArray,
    val rnd: FloatArray,
    val count: Int,
    val hsFrom: FloatArray,
    val hsTo: FloatArray,
    val gapFrom: Float,
    val gapTo: Float,
    val sd: FloatArray,
    val dir: FloatArray,
    val vx: FloatArray,
)

object LogoMorphBuilder {
    /** Fits a logo's own aspect ratio into the viewport edge-to-edge, same as Compose's own
     * ContentScale.Fit — the viewport is already sized to match a logo's aspect (see HomeScreen). */
    private fun fit(w: Int, h: Int, asp: Float): FloatArray {
        val a = w.toFloat() / h.toFloat()
        val k = min(asp / a, 1f)
        return floatArrayOf(k * a, k)
    }

    private fun gap(cover: Float, hs: FloatArray, n: Int) = sqrt(4f * hs[0] * hs[1] * cover / n)

    /** For the very first logo a surface shows: no "from" to dissolve out of, so no particles either. */
    fun single(bitmap: Bitmap, asp: Float): LogoTransitionData? {
        val p = prepareLogo(bitmap) ?: return null
        val hs = fit(p.bitmap.width, p.bitmap.height, asp)
        return LogoTransitionData(
            p.bitmap, p.bitmap, FloatArray(2), FloatArray(2), ByteArray(4), ByteArray(4), FloatArray(4), 0,
            hs, hs, 0f, 0f, floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), FloatArray(20),
        )
    }

    /** Builds particle buffers and both logos' own quad sizing; off the GL/main thread, since it reads pixels. */
    fun build(from: Bitmap, to: Bitmap, asp: Float): LogoTransitionData? {
        val a = prepareLogo(from) ?: return null
        val b = prepareLogo(to) ?: return null
        val rnd = Random(System.nanoTime())
        val n = PARTICLE_COUNT
        val sa = sampleLogo(a, n, rnd)
        val sb = sampleLogo(b, n, rnd)
        val order = IntArray(n) { it }.also { arr ->
            for (i in n - 1 downTo 1) {
                val j = rnd.nextInt(i + 1)
                val tmp = arr[i]; arr[i] = arr[j]; arr[j] = tmp
            }
        }
        val posFrom = FloatArray(n * 2)
        val posTo = FloatArray(n * 2)
        val colFrom = ByteArray(n * 4)
        val colTo = ByteArray(n * 4)
        val rndBuf = FloatArray(n * 4)
        val pixA = IntArray(a.bitmap.width * a.bitmap.height).also { a.bitmap.getPixels(it, 0, a.bitmap.width, 0, 0, a.bitmap.width, a.bitmap.height) }
        val pixB = IntArray(b.bitmap.width * b.bitmap.height).also { b.bitmap.getPixels(it, 0, b.bitmap.width, 0, 0, b.bitmap.width, b.bitmap.height) }
        fun writeColor(dst: ByteArray, at: Int, argb: Int) {
            dst[at] = ((argb shr 16) and 0xFF).toByte()
            dst[at + 1] = ((argb shr 8) and 0xFF).toByte()
            dst[at + 2] = (argb and 0xFF).toByte()
            dst[at + 3] = ((argb ushr 24) and 0xFF).toByte()
        }
        for (i in 0 until n) {
            val oi = order[i]
            posFrom[i * 2] = sa.x[oi]; posFrom[i * 2 + 1] = sa.y[oi]
            posTo[i * 2] = sb.x[oi]; posTo[i * 2 + 1] = sb.y[oi]
            writeColor(colFrom, i * 4, pixA[sa.q[oi]])
            writeColor(colTo, i * 4, pixB[sb.q[oi]])
            rndBuf[i * 4] = 1f - i.toFloat() / n
            rndBuf[i * 4 + 1] = rnd.nextFloat()
            rndBuf[i * 4 + 2] = rnd.nextFloat()
            rndBuf[i * 4 + 3] = rnd.nextFloat()
        }
        val hsA = fit(a.bitmap.width, a.bitmap.height, asp)
        val hsB = fit(b.bitmap.width, b.bitmap.height, asp)
        val g = Math.PI.toFloat() * 2f
        val sd = floatArrayOf(rnd.nextFloat() * 40f, rnd.nextFloat() * 40f)
        val angle = rnd.nextFloat() * g
        val len = 0.35f + rnd.nextFloat() * 0.6f
        val dir = floatArrayOf(kotlin.math.cos(angle) * len, kotlin.math.sin(angle) * len)
        val vx = FloatArray(20)
        for (i in 0 until 5) {
            vx[i * 4] = rnd.nextFloat() * 1.9f - 0.95f
            vx[i * 4 + 1] = rnd.nextFloat() * 2f - 1f
            vx[i * 4 + 2] = 0.2f + rnd.nextFloat() * 0.42f
            vx[i * 4 + 3] = (if (rnd.nextFloat() < 0.5f) -1f else 1f) * (0.45f + rnd.nextFloat() * 0.9f)
        }
        return LogoTransitionData(
            a.bitmap, b.bitmap, posFrom, posTo, colFrom, colTo, rndBuf, n,
            hsA, hsB, gap(a.cover, hsA, n), gap(b.cover, hsB, n), sd, dir, vx,
        )
    }
}

private fun compileShader(type: Int, src: String): Int {
    val id = GLES30.glCreateShader(type)
    GLES30.glShaderSource(id, src)
    GLES30.glCompileShader(id)
    val status = IntArray(1)
    GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, status, 0)
    if (status[0] == 0) {
        val log = GLES30.glGetShaderInfoLog(id)
        GLES30.glDeleteShader(id)
        error("Logo morph shader failed to compile: $log")
    }
    return id
}

private class GlProgram(vs: String, fs: String) {
    val id: Int = GLES30.glCreateProgram()
    private val uniforms = HashMap<String, Int>()

    init {
        val v = compileShader(GLES30.GL_VERTEX_SHADER, GLSL + COMMON + vs)
        val f = compileShader(GLES30.GL_FRAGMENT_SHADER, GLSL + COMMON + fs)
        GLES30.glAttachShader(id, v)
        GLES30.glAttachShader(id, f)
        GLES30.glLinkProgram(id)
        val status = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) error("Logo morph program failed to link: ${GLES30.glGetProgramInfoLog(id)}")
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)
    }

    fun use() = GLES30.glUseProgram(id)
    fun u(name: String) = uniforms.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
}

private fun floatBuffer(a: FloatArray): FloatBuffer =
    ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(a).apply { position(0) }

private fun byteBuffer(a: ByteArray): ByteBuffer =
    ByteBuffer.allocateDirect(a.size).order(ByteOrder.nativeOrder()).put(a).apply { position(0) }

private class LogoMorphRenderer {
    /** The logo last settled on (read from any thread to decide the next transition's "from"). */
    @Volatile var currentBitmap: Bitmap? = null
        private set

    @Volatile private var pending: LogoTransitionData? = null
    @Volatile private var pendingInstant = false
    private var data: LogoTransitionData? = null
    private var running = false
    private var t = 0f
    private var lastNanos = 0L
    private var asp = 1.6f

    private lateinit var particleProg: GlProgram
    private lateinit var logoProg: GlProgram
    private var vao = 0
    private var emptyVao = 0
    private var buffers = IntArray(5)
    private var texFrom = 0
    private var texTo = 0

    fun onSurfaceCreated() {
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        particleProg = GlProgram(PARTICLE_VS, PARTICLE_FS)
        logoProg = GlProgram(LOGO_VS, LOGO_FS)
        val vaos = IntArray(2)
        GLES30.glGenVertexArrays(2, vaos, 0)
        vao = vaos[0]; emptyVao = vaos[1]
        GLES30.glGenBuffers(5, buffers, 0)
        val texIds = IntArray(2)
        GLES30.glGenTextures(2, texIds, 0)
        texFrom = texIds[0]; texTo = texIds[1]
        for (texId in texIds) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        asp = width.toFloat() / height.toFloat()
    }

    /** Starts a dissolve from whatever's currently settled towards [d]'s "to" logo. */
    fun begin(d: LogoTransitionData) {
        pending = d
        pendingInstant = false
    }

    /** Shows [d]'s "to" logo right away, no dissolve — for the very first logo this surface ever shows. */
    fun showInstantly(d: LogoTransitionData) {
        pending = d
        pendingInstant = true
    }

    private fun upload(d: LogoTransitionData) {
        fun attrib(buf: Int, index: Int, size: Int, type: Int, normalized: Boolean) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[buf])
            GLES30.glEnableVertexAttribArray(index)
            GLES30.glVertexAttribPointer(index, size, type, normalized, 0, 0)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, d.posFrom.size * 4, floatBuffer(d.posFrom), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[1])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, d.posTo.size * 4, floatBuffer(d.posTo), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[2])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, d.colFrom.size, byteBuffer(d.colFrom), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[3])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, d.colTo.size, byteBuffer(d.colTo), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[4])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, d.rnd.size * 4, floatBuffer(d.rnd), GLES30.GL_STATIC_DRAW)

        GLES30.glBindVertexArray(vao)
        attrib(0, 0, 2, GLES30.GL_FLOAT, false)
        attrib(1, 1, 2, GLES30.GL_FLOAT, false)
        attrib(2, 2, 4, GLES30.GL_UNSIGNED_BYTE, true)
        attrib(3, 3, 4, GLES30.GL_UNSIGNED_BYTE, true)
        attrib(4, 4, 4, GLES30.GL_FLOAT, false)
        GLES30.glBindVertexArray(0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texFrom)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, d.bitmapFrom, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texTo)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, d.bitmapTo, 0)
    }

    private fun drawQuad(tex: Int, hs: FloatArray, leaving: Float) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniform1i(logoProg.u("tex"), 0)
        GLES30.glUniform2f(logoProg.u("hs"), hs[0], hs[1])
        GLES30.glUniform1f(logoProg.u("leaving"), leaving)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun onDrawFrame() {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else min(0.05f, (now - lastNanos) / 1_000_000_000f)
        lastNanos = now
        pending?.let { d ->
            upload(d)
            data = d
            if (pendingInstant) {
                t = 1f
                running = false
                currentBitmap = d.bitmapTo
            } else {
                t = 0f
                running = true
            }
            pending = null
        }
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val d = data ?: return
        if (running) {
            t += dt / SECS
            if (t >= 1f) {
                t = 1f
                running = false
                currentBitmap = d.bitmapTo
            }
        }

        GLES30.glUseProgram(logoProg.id)
        GLES30.glBindVertexArray(emptyVao)
        GLES30.glUniform1f(logoProg.u("asp"), asp)
        GLES30.glUniform1f(logoProg.u("t"), t)
        GLES30.glUniform2f(logoProg.u("sd"), d.sd[0], d.sd[1])
        GLES30.glUniform2f(logoProg.u("dir"), d.dir[0], d.dir[1])
        if (t < 0.4f) drawQuad(texFrom, d.hsFrom, 1f)
        if (t > 0.5f) drawQuad(texTo, d.hsTo, 0f)

        if (t > 0f && t < 1f) {
            GLES30.glUseProgram(particleProg.id)
            GLES30.glBindVertexArray(vao)
            GLES30.glUniform1f(particleProg.u("t"), t)
            GLES30.glUniform1f(particleProg.u("secs"), SECS)
            GLES30.glUniform1f(particleProg.u("swirl"), SWIRL)
            GLES30.glUniform1f(particleProg.u("turb"), TURB)
            GLES30.glUniform1f(particleProg.u("spread"), SPREAD)
            GLES30.glUniform1f(particleProg.u("rise"), RISE)
            GLES30.glUniform1f(particleProg.u("soft"), SOFT)
            GLES30.glUniform1f(particleProg.u("glow"), GLOW)
            GLES30.glUniform1f(particleProg.u("H"), 200f)
            GLES30.glUniform1f(particleProg.u("asp"), asp)
            GLES30.glUniform2f(particleProg.u("sd"), d.sd[0], d.sd[1])
            GLES30.glUniform2f(particleProg.u("dir"), d.dir[0], d.dir[1])
            GLES30.glUniform2f(particleProg.u("hsA"), d.hsFrom[0], d.hsFrom[1])
            GLES30.glUniform2f(particleProg.u("hsB"), d.hsTo[0], d.hsTo[1])
            GLES30.glUniform2f(particleProg.u("gap"), d.gapFrom, d.gapTo)
            GLES30.glUniform4fv(particleProg.u("vx"), 5, d.vx, 0)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, d.count)
        }
        GLES30.glBindVertexArray(0)
    }
}

/** Drives [LogoMorphRenderer] from a TextureView: a GLSurfaceView needed `setZOrderOnTop` to paint
 * over the Home logo's own spot in the layout, which (as with [MistTextureRenderer]) puts it above
 * *everything* in the window regardless of declared z-order — including the Mist menu and a game's
 * own menus drawn later, which is exactly what then showed through underneath it. A TextureView
 * composites as an ordinary View's content instead, so it only ever sits where the layout puts it. */
private class LogoMorphTextureRenderer(private val gl: LogoMorphRenderer) : TextureView.SurfaceTextureListener {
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

    private inner class RenderThread(private val st: SurfaceTexture, w: Int, h: Int) : Thread("LogoMorphGL") {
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
            // No real display to vsync against here (see MistBackground's own render thread for why).
            EGL14.eglSwapInterval(display, 0)
            gl.onSurfaceCreated()
            try {
                while (running) {
                    pendingSize?.let { (w, h) -> gl.onSurfaceChanged(w, h); pendingSize = null }
                    gl.onDrawFrame()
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

/**
 * Shows [target]'s logo, dissolving into it from whatever this surface last showed. Stays mounted
 * for as long as there's a logo to show at all — recreating the GLES surface (and recompiling its
 * shaders) on every single change would make each transition start late.
 */
@Composable
fun GameLogo(target: Bitmap, modifier: Modifier = Modifier) {
    val renderer = remember { LogoMorphRenderer() }
    var surface by remember { mutableStateOf<TextureView?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx: Context ->
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = LogoMorphTextureRenderer(renderer)
                surface = this
            }
        },
    )
    LaunchedEffect(target) {
        val view = surface ?: return@LaunchedEffect
        val asp = view.width.toFloat().takeIf { it > 0 }?.div(view.height.coerceAtLeast(1)) ?: 1.6f
        val from = renderer.currentBitmap
        if (from === target) return@LaunchedEffect
        val built = withContext(Dispatchers.Default) {
            if (from == null) LogoMorphBuilder.single(target, asp) else LogoMorphBuilder.build(from, target, asp)
        } ?: return@LaunchedEffect
        if (from == null) renderer.showInstantly(built) else renderer.begin(built)
    }
}
