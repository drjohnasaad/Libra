package com.johnsaad.libra

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * Page curl for Compose, drawn from page bitmaps (works for WebView pages and PDF pages alike).
 * Geometry: the page corner on the turning edge follows the finger; the fold is the perpendicular bisector of corner and finger.
 * The approach follows the open-source pagecurl library by Oleksandr Balan (Apache-2.0), re-implemented here for bitmaps.
 */

object CurlMath {
    /** Clip a convex polygon by the half-plane (p - m)·n <= 0. */
    fun clip(poly: List<Offset>, m: Offset, n: Offset, keepPositive: Boolean): List<Offset> {
        fun side(p: Offset): Float { val v = (p.x - m.x) * n.x + (p.y - m.y) * n.y; return if (keepPositive) -v else v }
        val out = ArrayList<Offset>()
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[(i + 1) % poly.size]
            val sa = side(a); val sb = side(b)
            if (sa <= 0) out.add(a)
            if ((sa < 0 && sb > 0) || (sa > 0 && sb < 0)) { val t = sa / (sa - sb); out.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)) }
        }
        return out
    }
    fun path(poly: List<Offset>): Path = Path().apply { poly.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
    /** Reflection across the line through m with unit normal n. */
    fun reflect(m: Offset, n: Offset): Matrix {
        val d = m.x * n.x + m.y * n.y
        return Matrix().apply { setValues(floatArrayOf(1 - 2 * n.x * n.x, -2 * n.x * n.y, 2 * d * n.x, -2 * n.x * n.y, 1 - 2 * n.y * n.y, 2 * d * n.y, 0f, 0f, 1f)) }
    }
}

/** Draws one curl frame: `front` lifts from corner [corner] toward [finger], revealing `back`. */
fun drawCurlFrame(c: android.graphics.Canvas, w: Float, h: Float, front: Bitmap?, back: Bitmap?, corner: Offset, finger: Offset,
                  backColor: Int, paint: Paint, filter: android.graphics.ColorFilter?) {
    paint.colorFilter = filter
    val dst = android.graphics.RectF(0f, 0f, w, h)
    back?.let { c.drawBitmap(it, null, dst, paint) } ?: c.drawColor(backColor)
    val dx = corner.x - finger.x; val dy = corner.y - finger.y
    val len = hypot(dx, dy)
    if (len < 1f) { front?.let { c.drawBitmap(it, null, dst, paint) }; return }
    val n = Offset(dx / len, dy / len)
    val m = Offset((corner.x + finger.x) / 2, (corner.y + finger.y) / 2)
    val rect = listOf(Offset(0f, 0f), Offset(w, 0f), Offset(w, h), Offset(0f, h))
    val flat = CurlMath.clip(rect, m, n, keepPositive = false)
    val flap = CurlMath.clip(rect, m, n, keepPositive = true)
    // Shadow cast on the revealed page along the fold
    val sh = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(m.x, m.y, m.x - n.x * w * 0.12f, m.y - n.y * w * 0.12f, 0x66000000, 0x00000000, Shader.TileMode.CLAMP)
    }
    // Flat part of the turning page
    if (flat.size >= 3) {
        c.save(); c.clipPath(CurlMath.path(flat))
        front?.let { c.drawBitmap(it, null, dst, paint) } ?: c.drawColor(backColor)
        c.restore()
    }
    if (flap.size >= 3) {
        val r = CurlMath.reflect(m, n)
        val pts = FloatArray(flap.size * 2).also { a -> flap.forEachIndexed { i, p -> a[i * 2] = p.x; a[i * 2 + 1] = p.y } }
        r.mapPoints(pts)
        val folded = (0 until flap.size).map { Offset(pts[it * 2], pts[it * 2 + 1]) }
        // Soft shadow under the flap
        c.save(); c.clipPath(CurlMath.path(CurlMath.clip(rect, m, n, keepPositive = true).ifEmpty { rect }))
        c.restore()
        c.save(); c.clipPath(CurlMath.path(flat.ifEmpty { rect })); c.drawPaint(sh); c.restore()
        // Back of the page: mirrored content seen through paper
        c.save(); c.clipPath(CurlMath.path(folded))
        c.save(); c.concat(r); front?.let { c.drawBitmap(it, null, dst, paint) }; c.restore()
        c.drawColor((backColor and 0x00FFFFFF) or (0xD9 shl 24))
        val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(m.x, m.y, m.x - n.x * w * 0.25f, m.y - n.y * w * 0.25f, 0x22000000, 0x00000000, Shader.TileMode.CLAMP)
        }
        c.drawPaint(shade)
        c.restore()
        // Fold edge highlight
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000; strokeWidth = 1.5f; style = Paint.Style.STROKE }
        c.drawPath(CurlMath.path(folded), edge)
    }
}

/** A running turn: what is shown and where the finger is. */
class TurnAnim(val forward: Boolean, val front: Bitmap?, val back: Bitmap?, val style: String, val startY: Float) {
    val t = Animatable(0f)   // 0 = not turned, 1 = fully turned
}

/**
 * Turns pages with curl / slide / fade over any content. The content stays live; during a turn it is covered by bitmaps.
 * [prepare] returns (front, back) bitmaps for a turn, or null when there is no page that way.
 * [commit] is called when a turn completes; [cancel] when the finger lets go early.
 */
@Composable
fun PageTurner(
    style: String, rtl: Boolean, blocked: () -> Boolean, pageColor: Int, filter: android.graphics.ColorFilter? = null,
    prepare: suspend (forward: Boolean) -> Pair<Bitmap?, Bitmap?>?,
    commit: (forward: Boolean) -> Unit, cancel: (forward: Boolean) -> Unit, onCenterTap: () -> Unit,
    modifier: Modifier = Modifier, content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var anim by remember { mutableStateOf<TurnAnim?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
    val curBlocked by rememberUpdatedState(blocked)
    val curPrepare by rememberUpdatedState(prepare)
    val curCommit by rememberUpdatedState(commit)
    val curCancel by rememberUpdatedState(cancel)
    val curTap by rememberUpdatedState(onCenterTap)

    fun cornerX(forward: Boolean): Float = if (forward != rtl) size.width.toFloat() else 0f
    fun endX(forward: Boolean): Float = if (forward != rtl) -size.width.toFloat() else 2f * size.width
    suspend fun finish(a: TurnAnim, complete: Boolean) {
        a.t.animateTo(if (complete) 1f else 0f, tween(if (style == "fade") 160 else 320))
        if (complete) { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); curCommit(a.forward) } else curCancel(a.forward)
        anim = null
    }
    fun tapTurn(forward: Boolean) {
        if (anim != null || curBlocked()) return
        scope.launch {
            val p = curPrepare(forward) ?: return@launch
            val a = TurnAnim(forward, p.first, p.second, style, size.height * 0.8f)
            anim = a
            finish(a, true)
        }
    }

    Box(modifier.onSizeChanged { size = it }.pointerInput(style, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val start = down.position
            val t0 = System.currentTimeMillis()
            var moved = false
            var job: kotlinx.coroutines.Deferred<TurnAnim?>? = null
            var dir = true
            var lastX = start.x; var lastT = t0; var vx = 0f
            var pr = 0f
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) {
                    val j = job
                    if (j != null) {
                        val fast = abs(vx) > 0.8f && (vx < 0) == (dir != rtl)
                        val complete = pr > 0.25f || fast
                        scope.launch { val a = j.await() ?: return@launch; finish(a, complete) }
                        ch.consume()
                    } else if (!moved && System.currentTimeMillis() - t0 < 350 && !curBlocked()) {
                        val x = start.x; val w = size.width
                        when {
                            x < w * 0.22f -> tapTurn(rtl)
                            x > w * 0.78f -> tapTurn(!rtl)
                            else -> curTap()
                        }
                    }
                    break
                }
                val p = ch.position
                val now = System.currentTimeMillis()
                if (now > lastT) { vx = (p.x - lastX) / (now - lastT); lastX = p.x; lastT = now }
                val dx = p.x - start.x; val dy = p.y - start.y
                if (!moved && hypot(dx, dy) > viewConfiguration.touchSlop) {
                    moved = true
                    if (style != "scroll" && abs(dx) > abs(dy) * 1.2f && anim == null && !curBlocked()) {
                        val f = (dx < 0) != rtl
                        dir = f
                        job = scope.async {
                            val prep = curPrepare(f) ?: return@async null
                            val real = TurnAnim(f, prep.first, prep.second, style, start.y)
                            real.t.snapTo(pr)
                            anim = real
                            real
                        }
                    }
                }
                if (job != null) {
                    ch.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    // Progress counts from where the drag began (not from the page edge), so a turn started mid-page
                    // begins at 0 and follows the finger instead of jumping ahead once the bitmaps are ready.
                    val along = if (dir != rtl) start.x - p.x else p.x - start.x
                    pr = (along.coerceAtLeast(0f) / w * 0.9f).coerceIn(0f, 1f)
                    finger = p
                    val target = pr
                    scope.launch { anim?.t?.snapTo(target) }
                }
            }
        }
    }) {
        content()
        val a = anim
        if (a != null && size.width > 0) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width.toFloat(); val h = size.height.toFloat()
                val t = a.t.value
                drawIntoCanvas { cv ->
                    val c = cv.nativeCanvas
                    paint.colorFilter = filter
                    when (a.style) {
                        "slide" -> {
                            val dir = if (a.forward != rtl) -1f else 1f
                            c.save(); c.translate(dir * w * t, 0f); a.front?.let { c.drawBitmap(it, null, android.graphics.RectF(0f, 0f, w, h), paint) }; c.restore()
                            c.save(); c.translate(dir * w * t - dir * w, 0f); a.back?.let { c.drawBitmap(it, null, android.graphics.RectF(0f, 0f, w, h), paint) }; c.restore()
                        }
                        "fade" -> {
                            a.front?.let { c.drawBitmap(it, null, android.graphics.RectF(0f, 0f, w, h), paint) }
                            val p2 = Paint(paint).apply { alpha = (255 * t).toInt() }
                            a.back?.let { c.drawBitmap(it, null, android.graphics.RectF(0f, 0f, w, h), p2) }
                        }
                        else -> {
                            val cx = cornerX(a.forward)
                            val ex = endX(a.forward)
                            val y0 = a.startY.coerceIn(h * 0.05f, h * 0.95f)
                            val fx = cx + (ex - cx) * t
                            val fy = y0 + (h * 0.5f - y0) * 0.15f * t - (if (finger != Offset.Zero) (y0 - finger.y) * 0.25f * (1 - t) else 0f)
                            drawCurlFrame(c, w, h, a.front, a.back, Offset(cx, y0), Offset(fx, fy), pageColor, paint, filter)
                        }
                    }
                }
            }
        }
    }
}
