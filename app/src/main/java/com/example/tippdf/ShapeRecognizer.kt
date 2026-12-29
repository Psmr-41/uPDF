package com.example.tippdf

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class RecognizedShapeType {
    LINE,
    CIRCLE,
    ELLIPSE,
    RECTANGLE,
    TRIANGLE
}

data class RecognizedShape(
    val type: RecognizedShapeType,
    val points: List<NormPoint>
)

private data class Vec2(val x: Float, val y: Float)

object ShapeRecognizer {

    fun recognize(
        rawPoints: List<NormPoint>,
        pageAspectRatio: Float,
        allowClosedShapes: Boolean,
        xBounds: ClosedFloatingPointRange<Float> = 0f..1f,
        yBounds: ClosedFloatingPointRange<Float> = 0f..1f
    ): RecognizedShape? {
        if (rawPoints.size < 4) return null
        val aspect = pageAspectRatio.coerceIn(0.35f, 3.0f)
        val pts = rawPoints.map { Vec2(it.x * aspect, it.y) }

        val totalLen = polylineLength(pts)
        if (totalLen < 0.03f) return null

        // 1. Düz çizgi kontrolü (hem kalem hem fosforlu kalem için)
        tryRecognizeLine(pts, totalLen, aspect, xBounds, yBounds)?.let { return it }

        if (!allowClosedShapes) return null

        // 2. Kapalı şekil ön kontrolü (çember, elips, dikdörtgen, üçgen)
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in pts) {
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        val bbW = maxX - minX
        val bbH = maxY - minY
        val diag = hypot(bbW, bbH)
        if (diag < 0.055f || min(bbW, bbH) < 0.022f || totalLen < diag * 1.85f) return null

        val endGap = dist(pts.first(), pts.last())
        if (endGap > max(0.065f, diag * 0.36f)) return null

        val resampled = resamplePolyline(pts, 64)
        val candidates = ArrayList<Pair<Float, RecognizedShape>>()

        tryRecognizeCircleOrEllipse(resampled, diag, aspect, xBounds, yBounds)?.let { candidates.add(it) }
        tryRecognizePolygon(resampled, diag, aspect, xBounds, yBounds)?.let { candidates.add(it) }

        return candidates.minByOrNull { it.first }?.second
    }

    private fun tryRecognizeLine(
        pts: List<Vec2>,
        totalLen: Float,
        aspect: Float,
        xBounds: ClosedFloatingPointRange<Float>,
        yBounds: ClosedFloatingPointRange<Float>
    ): RecognizedShape? {
        val start = pts.first()
        val end = pts.last()
        val chord = dist(start, end)
        if (chord < 0.032f) return null
        if (chord / totalLen < 0.87f) return null

        var maxDev = 0f
        for (p in pts) {
            val d = pointToSegmentDistance(p, start, end)
            if (d > maxDev) maxDev = d
        }
        if (maxDev > max(0.016f, chord * 0.085f)) return null

        var finalEnd = end
        val dx = end.x - start.x
        val dy = end.y - start.y
        val angleDeg = abs(atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI)

        // 6 derece içindeyse tam yatay veya tam dikey hizala
        if (angleDeg <= 6.0 || angleDeg >= 174.0) {
            finalEnd = Vec2(end.x, start.y)
        } else if (abs(angleDeg - 90.0) <= 6.0) {
            finalEnd = Vec2(start.x, end.y)
        }

        val linePts = sampleSegment(start, finalEnd, step = 0.018f).map { toNorm(it, aspect, xBounds, yBounds) }
        return RecognizedShape(RecognizedShapeType.LINE, linePts)
    }

    private fun tryRecognizeCircleOrEllipse(
        pts: List<Vec2>,
        diag: Float,
        aspect: Float,
        xBounds: ClosedFloatingPointRange<Float>,
        yBounds: ClosedFloatingPointRange<Float>
    ): Pair<Float, RecognizedShape>? {
        var cx = 0f
        var cy = 0f
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= pts.size
        cy /= pts.size

        // Açısal kapsam kontrolü (en az ~270 derece dönmüş olmalı)
        var totalSweep = 0f
        var prevAngle = atan2(pts[0].y - cy, pts[0].x - cx)
        for (i in 1 until pts.size) {
            val a = atan2(pts[i].y - cy, pts[i].x - cx)
            var diff = a - prevAngle
            while (diff > PI) diff -= (2.0 * PI).toFloat()
            while (diff < -PI) diff += (2.0 * PI).toFloat()
            totalSweep += diff
            prevAngle = a
        }
        if (abs(totalSweep) < 4.5f) return null

        // PCA ile ana eksen açısını bul
        var sxx = 0f
        var syy = 0f
        var sxy = 0f
        for (p in pts) {
            val dx = p.x - cx
            val dy = p.y - cy
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        var theta = 0.5 * atan2((2f * sxy).toDouble(), (sxx - syy).toDouble())
        val deg = ((theta * 180.0 / PI) % 180.0 + 180.0) % 180.0
        if (deg < 10.0 || deg > 170.0) theta = 0.0
        else if (abs(deg - 90.0) < 10.0) theta = PI / 2.0

        val cosT = cos(theta).toFloat()
        val sinT = sin(theta).toFloat()

        var minU = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for (p in pts) {
            val dx = p.x - cx
            val dy = p.y - cy
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT
            if (u < minU) minU = u
            if (u > maxU) maxU = u
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }

        val a = ((maxU - minU) * 0.5f).coerceAtLeast(0.005f)
        val b = ((maxV - minV) * 0.5f).coerceAtLeast(0.005f)
        val uMid = (minU + maxU) * 0.5f
        val vMid = (minV + maxV) * 0.5f
        val ecX = cx + uMid * cosT - vMid * sinT
        val ecY = cy + uMid * sinT + vMid * cosT

        // 1) Çember uygunluk hatası
        val radii = pts.map { hypot(it.x - ecX, it.y - ecY) }
        val meanR = radii.average().toFloat().coerceAtLeast(0.005f)
        val circleMeanErr = radii.map { abs(it - meanR) }.average().toFloat() / diag
        val axisRatio = min(a, b) / max(a, b)

        if (axisRatio >= 0.80f && circleMeanErr <= 0.045f) {
            val circlePts = buildEllipsePoints(ecX, ecY, meanR, meanR, 0f, aspect, xBounds, yBounds)
            return (circleMeanErr * 0.92f) to RecognizedShape(RecognizedShapeType.CIRCLE, circlePts)
        }

        // 2) Elips uygunluk hatası
        var ellDistSum = 0f
        for (p in pts) {
            val dx = p.x - ecX
            val dy = p.y - ecY
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT
            val normR = hypot(u / a, v / b)
            val approxDist = abs(normR - 1f) * sqrt(a * b)
            ellDistSum += approxDist
        }
        val ellMeanErr = (ellDistSum / pts.size) / diag
        if (ellMeanErr <= 0.044f) {
            val ellipsePts = buildEllipsePoints(ecX, ecY, a, b, theta.toFloat(), aspect, xBounds, yBounds)
            return ellMeanErr to RecognizedShape(RecognizedShapeType.ELLIPSE, ellipsePts)
        }

        return null
    }

    private fun tryRecognizePolygon(
        pts: List<Vec2>,
        diag: Float,
        aspect: Float,
        xBounds: ClosedFloatingPointRange<Float>,
        yBounds: ClosedFloatingPointRange<Float>
    ): Pair<Float, RecognizedShape>? {
        var cx = 0f
        var cy = 0f
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= pts.size
        cy /= pts.size

        // Merkeze en uzak nokta çokgenlerde daima bir köşedir; RDP'yi oradan başlat
        val center = Vec2(cx, cy)
        var farIdx = 0
        var farDist = -1f
        pts.forEachIndexed { idx, p ->
            val d = dist(p, center)
            if (d > farDist) {
                farDist = d
                farIdx = idx
            }
        }

        val rotated = ArrayList<Vec2>(pts.size + 1)
        for (i in pts.indices) {
            rotated.add(pts[(farIdx + i) % pts.size])
        }
        rotated.add(rotated.first())

        val epsilons = floatArrayOf(diag * 0.065f, diag * 0.085f, diag * 0.11f)
        var bestResult: Pair<Float, RecognizedShape>? = null

        for (eps in epsilons) {
            val simplified = rdp(rotated, eps).dropLast(1)
            val cleaned = cleanPolygonVertices(simplified, diag)

            when (cleaned.size) {
                3 -> {
                    val err = meanDistanceToPolygon(pts, cleaned) / diag
                    if (err <= 0.052f && (bestResult == null || err < bestResult.first)) {
                        val triPts = buildPolygonPoints(cleaned, aspect, xBounds, yBounds)
                        bestResult = (err * 0.96f) to RecognizedShape(RecognizedShapeType.TRIANGLE, triPts)
                    }
                }

                4 -> {
                    val rectCorners = snapToRectangle(cleaned)
                    if (rectCorners != null) {
                        val err = meanDistanceToPolygon(pts, rectCorners) / diag
                        if (err <= 0.054f && (bestResult == null || err < bestResult.first)) {
                            val rectPts = buildPolygonPoints(rectCorners, aspect, xBounds, yBounds)
                            bestResult = (err * 0.95f) to RecognizedShape(RecognizedShapeType.RECTANGLE, rectPts)
                        }
                    }
                }
            }
        }

        return bestResult
    }

    private fun cleanPolygonVertices(vertices: List<Vec2>, diag: Float): List<Vec2> {
        if (vertices.size < 3) return vertices
        val list = vertices.toMutableList()
        var changed = true
        while (changed && list.size > 3) {
            changed = false
            // Çok yakın köşeleri birleştir
            var i = 0
            while (i < list.size && list.size > 3) {
                val next = (i + 1) % list.size
                if (dist(list[i], list[next]) < diag * 0.12f) {
                    val mid = Vec2((list[i].x + list[next].x) * 0.5f, (list[i].y + list[next].y) * 0.5f)
                    list[i] = mid
                    list.removeAt(next)
                    changed = true
                    break
                }
                i++
            }
            if (changed) continue

            // Neredeyse doğrusal (156° üstü) gereksiz ara noktaları çıkar
            i = 0
            while (i < list.size && list.size > 3) {
                val prev = list[(i - 1 + list.size) % list.size]
                val cur = list[i]
                val next = list[(i + 1) % list.size]
                if (interiorAngleDeg(prev, cur, next) > 156f) {
                    list.removeAt(i)
                    changed = true
                    break
                }
                i++
            }
        }
        return list
    }

    private fun snapToRectangle(quad: List<Vec2>): List<Vec2>? {
        if (quad.size != 4) return null
        // Dört köşenin de dik açıya makul yakınlıkta (55°-125°) olmasını kontrol et
        for (i in 0 until 4) {
            val prev = quad[(i + 3) % 4]
            val cur = quad[i]
            val next = quad[(i + 1) % 4]
            val angle = interiorAngleDeg(prev, cur, next)
            if (angle !in 55f..125f) return null
        }

        // En uzun kenarın eğimine göre dikdörtgen hizala
        var longestLen = -1f
        var bestAngle = 0.0
        for (i in 0 until 4) {
            val a = quad[i]
            val b = quad[(i + 1) % 4]
            val len = dist(a, b)
            if (len > longestLen) {
                longestLen = len
                bestAngle = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            }
        }

        val deg = ((bestAngle * 180.0 / PI) % 90.0 + 90.0) % 90.0
        if (deg < 10.0 || deg > 80.0) {
            bestAngle = 0.0
        }

        val cosA = cos(bestAngle).toFloat()
        val sinA = sin(bestAngle).toFloat()
        var minU = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for (p in quad) {
            val u = p.x * cosA + p.y * sinA
            val v = -p.x * sinA + p.y * cosA
            if (u < minU) minU = u
            if (u > maxU) maxU = u
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }

        fun toWorld(u: Float, v: Float) = Vec2(u * cosA - v * sinA, u * sinA + v * cosA)
        return listOf(
            toWorld(minU, minV),
            toWorld(maxU, minV),
            toWorld(maxU, maxV),
            toWorld(minU, maxV)
        )
    }

    private fun buildEllipsePoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        theta: Float,
        aspect: Float,
        xBounds: ClosedFloatingPointRange<Float>,
        yBounds: ClosedFloatingPointRange<Float>
    ): List<NormPoint> {
        val steps = 72
        val cosT = cos(theta)
        val sinT = sin(theta)
        val out = ArrayList<NormPoint>(steps + 1)
        for (i in 0..steps) {
            val t = (2.0 * PI * i / steps).toFloat()
            val u = rx * cos(t)
            val v = ry * sin(t)
            val wx = cx + u * cosT - v * sinT
            val wy = cy + u * sinT + v * cosT
            out.add(toNorm(Vec2(wx, wy), aspect, xBounds, yBounds))
        }
        return out
    }

    private fun buildPolygonPoints(
        corners: List<Vec2>,
        aspect: Float,
        xBounds: ClosedFloatingPointRange<Float>,
        yBounds: ClosedFloatingPointRange<Float>
    ): List<NormPoint> {
        val out = ArrayList<NormPoint>()
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val seg = sampleSegment(a, b, step = 0.02f)
            if (i > 0 && seg.isNotEmpty()) {
                // Keskin köşe için köşeyi doğrudan koru
                for (k in 1 until seg.size) out.add(toNorm(seg[k], aspect, xBounds, yBounds))
            } else {
                seg.forEach { out.add(toNorm(it, aspect, xBounds, yBounds)) }
            }
        }
        return out
    }

    private fun sampleSegment(a: Vec2, b: Vec2, step: Float): List<Vec2> {
        val len = dist(a, b)
        val count = max(2, (len / step).roundToInt()).coerceAtMost(48)
        val out = ArrayList<Vec2>(count + 3)
        out.add(a)
        if (count >= 2) {
            // Köşelerin yuvarlanmaması için başlangıç ve bitişe çok yakın destek noktaları ekle
            out.add(Vec2(a.x + (b.x - a.x) * 0.02f, a.y + (b.y - a.y) * 0.02f))
            for (i in 1 until count) {
                val t = i.toFloat() / count.toFloat()
                out.add(Vec2(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
            out.add(Vec2(a.x + (b.x - a.x) * 0.98f, a.y + (b.y - a.y) * 0.98f))
        }
        out.add(b)
        return out
    }

    private fun resamplePolyline(pts: List<Vec2>, targetCount: Int): List<Vec2> {
        val total = polylineLength(pts)
        if (total <= 1e-6f || pts.size < 2) return pts
        val step = total / (targetCount - 1)
        val out = ArrayList<Vec2>(targetCount)
        out.add(pts[0])

        var accum = 0f
        var prev = pts[0]
        var i = 1
        while (i < pts.size) {
            val cur = pts[i]
            val d = dist(prev, cur)
            if (accum + d >= step && d > 1e-6f) {
                val t = (step - accum) / d
                val nx = prev.x + (cur.x - prev.x) * t
                val ny = prev.y + (cur.y - prev.y) * t
                val newPt = Vec2(nx, ny)
                out.add(newPt)
                prev = newPt
                accum = 0f
            } else {
                accum += d
                prev = cur
                i++
            }
        }
        while (out.size < targetCount) out.add(pts.last())
        return out
    }

    private fun rdp(pts: List<Vec2>, epsilon: Float): List<Vec2> {
        if (pts.size < 3) return pts
        var maxDist = 0f
        var index = 0
        val start = pts.first()
        val end = pts.last()
        for (i in 1 until pts.lastIndex) {
            val d = pointToSegmentDistance(pts[i], start, end)
            if (d > maxDist) {
                maxDist = d
                index = i
            }
        }
        return if (maxDist > epsilon) {
            val left = rdp(pts.subList(0, index + 1), epsilon)
            val right = rdp(pts.subList(index, pts.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(start, end)
        }
    }

    private fun meanDistanceToPolygon(pts: List<Vec2>, corners: List<Vec2>): Float {
        if (pts.isEmpty() || corners.size < 3) return Float.MAX_VALUE
        var sum = 0f
        for (p in pts) {
            var best = Float.MAX_VALUE
            for (i in corners.indices) {
                val d = pointToSegmentDistance(p, corners[i], corners[(i + 1) % corners.size])
                if (d < best) best = d
            }
            sum += best
        }
        return sum / pts.size
    }

    private fun interiorAngleDeg(prev: Vec2, cur: Vec2, next: Vec2): Float {
        val v1x = prev.x - cur.x
        val v1y = prev.y - cur.y
        val v2x = next.x - cur.x
        val v2y = next.y - cur.y
        val m1 = hypot(v1x, v1y)
        val m2 = hypot(v2x, v2y)
        if (m1 < 1e-6f || m2 < 1e-6f) return 180f
        val cosVal = ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1f, 1f)
        return (acos(cosVal.toDouble()) * 180.0 / PI).toFloat()
    }

    private fun polylineLength(pts: List<Vec2>): Float {
        var len = 0f
        for (i in 0 until pts.lastIndex) {
            len += dist(pts[i], pts[i + 1])
        }
        return len
    }

    private fun dist(a: Vec2, b: Vec2): Float = hypot(a.x - b.x, a.y - b.y)

    private fun pointToSegmentDistance(p: Vec2, a: Vec2, b: Vec2): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-9f) return dist(p, a)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private fun toNorm(
        v: Vec2,
        aspect: Float,
        xBounds: ClosedFloatingPointRange<Float>,
        yBounds: ClosedFloatingPointRange<Float>
    ): NormPoint = NormPoint(
        x = (v.x / aspect).coerceIn(xBounds.start, xBounds.endInclusive),
        y = v.y.coerceIn(yBounds.start, yBounds.endInclusive)
    )
}