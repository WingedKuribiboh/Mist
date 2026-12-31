package com.mist.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.mist.launcher.MainViewModel
import com.mist.launcher.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import kotlin.math.max
import kotlin.random.Random

/** The AGSL source for the "Vapor" hero-art transition: see [VaporShader]. */
private const val VAPOR_AGSL = """
uniform shader a;       // art leaving
uniform shader b;       // art arriving
uniform float2 size;    // the art box, in px
uniform float2 seed;    // random per transition, 0..50
uniform float3 glow;    // arriving game's highlight colour, 0..1
uniform float3 bg;      // Palette.bg, shows through transparent art
uniform float t;        // 0..1, linear

const float power = 0.8;
const float warp = 0.021;
const float soft = 0.2509;
const float motes = 0.495;
const float scale = 1.925;

float3 over(float4 c) { return c.rgb + bg * (1.0 - c.a); }
float hash(float2 p) {
    float3 q = fract(float3(p.x, p.y, p.x) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x),
               mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), f.x), f.y);
}
float fbm(float2 p) { return noise(p) * 0.55 + noise(p * 2.1 + 17.3) * 0.3 + noise(p * 4.3 + 41.9) * 0.15; }

float4 main(float2 p) {
    float env = sin(3.14159 * t);
    float2 u = p / size;
    float2 q = p / size.y;
    float n = fbm(q * scale + seed + float2(0.5, -0.35) * t);
    float w = fbm(q * scale * 2.3 - seed + float2(0.9, -0.6) * t);
    // The front runs from the top right to the bottom left.
    float d = mix(-0.02, 1.04 + soft, t) - (((1.0 - u.x) * 0.7 + u.y * 0.3) * 0.55 + n * 0.33 + w * 0.12);
    float x = (d - soft * 0.45) / (soft * 0.6);
    float edge = exp(-x * x) * env;
    float2 push = float2(n - 0.5, w - 0.5) * size.y * warp * env;
    float3 from = over(a.eval(p + push * smoothstep(-0.25, 0.1, d)));
    float3 to = over(b.eval(p - push * 0.5 * (1.0 - smoothstep(0.05, 0.4, d))));
    float3 c = mix(from, to, smoothstep(0.0, soft, d));
    c += mix(glow, float3(1.0), 0.25) * edge * (0.1 + 0.75 * w * w) * power;
    // Motes carried along by the light.
    for (int i = 0; i < 2; i++) {
        float k = float(i);
        float2 g = q * (26.0 + k * 22.0) + float2(1.0, -0.8) * t * (5.0 + k * 4.0) + (n - 0.5) * 4.0;
        float2 id = floor(g);
        float h = hash(id + k * 71.0);
        float2 o = float2(hash(id + 3.1), hash(id + 9.7)) * 0.6 + 0.2;
        float s = 0.05 + 0.16 * h * h;
        float mote = 1.0 - smoothstep(s * 0.3, s, length(fract(g) - o));
        c += mix(glow, float3(1.0), 0.4) * mote * step(0.45, h) * exp(-x * x * 0.35) * env * motes * 0.7 * power;
    }
    return float4(clamp(c, 0.0, 1.0), 1.0);
}
"""

/** Compiled once and reused for every transition — see [HeroBackground]. Kept in its own API-33 class
 * so referencing it never loads on an older device; [HeroBackground] only reaches in after checking. */
@RequiresApi(33)
private object VaporShader {
    val runtime: RuntimeShader? = try {
        RuntimeShader(VAPOR_AGSL)
    } catch (e: IllegalArgumentException) {
        Log.e("Mist", "Vapor shader failed to compile", e)
        null
    }
    private val paint = Paint()

    /** A bitmap, scaled and positioned into [w]x[h] the same way [ContentScale.Crop] would. */
    private fun cropShader(bitmap: Bitmap, w: Float, h: Float): BitmapShader {
        val scale = max(w / bitmap.width, h / bitmap.height)
        val dx = (w - bitmap.width * scale) / 2f
        val dy = (h - bitmap.height * scale) / 2f
        val shader = BitmapShader(bitmap, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
        shader.setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate(dx, dy) })
        shader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        return shader
    }

    fun draw(
        canvas: android.graphics.Canvas, w: Float, h: Float, from: Bitmap, to: Bitmap, t: Float,
        seed: Pair<Float, Float>, glow: Color, bg: Color,
    ) {
        val shader = runtime ?: return
        shader.setInputShader("a", cropShader(from, w, h))
        shader.setInputShader("b", cropShader(to, w, h))
        shader.setFloatUniform("size", w, h)
        shader.setFloatUniform("seed", seed.first, seed.second)
        shader.setFloatUniform("glow", glow.red, glow.green, glow.blue)
        shader.setFloatUniform("bg", bg.red, bg.green, bg.blue)
        shader.setFloatUniform("t", t)
        paint.shader = shader
        canvas.drawRect(0f, 0f, w, h, paint)
    }
}

private val vaporSupported = Build.VERSION.SDK_INT >= 33 && runCatching { VaporShader.runtime != null }.getOrDefault(false)

/** Decodes off the main thread, through the same cache [rememberImage] itself uses. */
private suspend fun decodeHero(context: Context, uri: String, target: Int = 600): Bitmap? =
    withContext(Dispatchers.IO) { Images.load("$uri@$target") { Images.decode(context, Uri.parse(uri), target) } }

/**
 * SteamGridDB hero art for the highlighted game, fading into the normal backdrop. A new game burns
 * the old art off into vapor and motes with a wave of light running top-right to bottom-left (the
 * "Vapor" transition) — or, where that shader is unavailable, a plain 300ms fade.
 */
@Composable
internal fun HeroBackground(vm: MainViewModel) {
    if (!vm.data.settings.heroBackgrounds || (vm.section != Section.HOME && vm.section != Section.LIBRARY)) return
    val context = LocalContext.current
    val highlighted = vm.highlightId?.let { vm.item(it) }

    // The glow: the arriving game's own colour once its own art has loaded, held at the last one in
    // the meantime so a new game never briefly flashes the old game's colour or a reset default.
    var heldAccent by remember { mutableStateOf(Palette.accentDeep) }
    val liveAccent = highlighted?.let { g -> key(g.id) { rememberArtAccent(g, vm.data.settings.accentMode) } }
    LaunchedEffect(highlighted?.id, liveAccent) { if (liveAccent != null) heldAccent = liveAccent }
    val glow by animateColorAsState(heldAccent, tween(300), label = "hero-glow")

    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var incoming by remember { mutableStateOf<Bitmap?>(null) }
    val t = remember { Animatable(0f) }
    val layerAlpha = remember { Animatable(0f) }
    var seed by remember { mutableStateOf(0f to 0f) }

    // One driver, looping forever: it always chases whatever is newest, so a run of fast highlight
    // changes never queues up transitions and never just cuts to the latest either — the one already
    // under way is wrapped up quickly first (see below), and only then does the next one begin.
    LaunchedEffect(Unit) {
        fun currentHero() = vm.highlightId?.let { vm.item(it) }?.meta?.hero
        var chasing: String? = currentHero()
        if (chasing != null) {
            val bitmap = decodeHero(context, chasing)
            if (bitmap != null) {
                shown = bitmap
                layerAlpha.snapTo(1f)
            } else {
                chasing = null
            }
        }
        while (true) {
            val target = snapshotFlow { currentHero() }.first { it != chasing }
            chasing = target
            if (target == null) {
                if (shown != null) layerAlpha.animateTo(0f, tween(300))
                shown = null
                incoming = null
                continue
            }
            val bitmap = decodeHero(context, target) ?: continue
            // The target may have moved on again while this one was decoding; let the loop's own
            // next pass (snapshotFlow immediately re-fires since chasing no longer matches) pick that
            // up instead of showing a frame that is already stale.
            if (currentHero() != target) {
                chasing = null
                continue
            }
            if (shown == null) {
                incoming = null
                shown = bitmap
                layerAlpha.snapTo(0f)
                layerAlpha.animateTo(1f, tween(300))
                continue
            }
            layerAlpha.snapTo(1f)
            incoming = bitmap
            seed = Random.nextFloat() * 50f to Random.nextFloat() * 50f
            t.snapTo(0f)
            val duration = if (vaporSupported) 990 else 300
            val run = launch { t.animateTo(1f, tween(duration, easing = LinearEasing)) }
            snapshotFlow { currentHero() }.first { it != target || !run.isActive }
            if (run.isActive) {
                run.cancel()
                withContext(NonCancellable) {
                    val remaining = 1f - t.value
                    t.animateTo(1f, tween((120 * remaining).toInt().coerceAtLeast(1), easing = LinearEasing))
                }
            } else {
                run.join()
            }
            shown = incoming
            incoming = null
        }
    }

    if (layerAlpha.value <= 0f && shown == null) return
    val from = shown
    val to = incoming
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = layerAlpha.value }.background(Palette.bg)) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.72f)) {
            if (to != null && from != null && vaporSupported) {
                val bg = Palette.bg
                Canvas(Modifier.fillMaxSize()) {
                    drawIntoCanvas { canvas ->
                        VaporShader.draw(canvas.nativeCanvas, size.width, size.height, from, to, t.value, seed, glow, bg)
                    }
                }
            } else if (to != null && from != null) {
                // No shader available: the same 300ms fade either way, old art solid underneath.
                Image(from.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Image(
                    to.asImageBitmap(), null,
                    Modifier.fillMaxSize().graphicsLayer { alpha = t.value }, contentScale = ContentScale.Crop,
                )
            } else if (from != null) {
                Image(from.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            // The theme's own fade over the art, darkening it in Dark mode and lightening it in
            // Light mode, same as everywhere else, rather than always toward a plain backdrop. Off,
            // the art keeps its own colour, but the bottom edge still eases into the backdrop below
            // it — just over a shorter stretch, with no wash over the rest of the art.
            Box(
                Modifier.fillMaxSize().background(
                    if (vm.data.settings.heroThemeTint) {
                        Brush.verticalGradient(
                            0f to Palette.bg.copy(alpha = 0.25f),
                            0.45f to Palette.bg.copy(alpha = 0.3f),
                            1f to Palette.bg,
                        )
                    } else {
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.82f to Color.Transparent,
                            1f to Palette.bg,
                        )
                    },
                ),
            )
        }
        // Over a game's own hero art, the mist glows in that game's highlight colour, not the
        // theme's — the full screen now, not just the art's own box, so it does not hard-clip at
        // that box's own bottom edge the same way the corner glow above once did. One instance for
        // as long as hero art is shown at all, rather than a new one each time the game changes.
        if (vm.data.settings.mistOverHero) MistBackground(Modifier.fillMaxSize(), overlay = true, accent = glow)
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(glow.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(size.width * 0.85f, 0f), radius = size.width * 0.7f,
                    ),
                )
            },
        )
    }
}
