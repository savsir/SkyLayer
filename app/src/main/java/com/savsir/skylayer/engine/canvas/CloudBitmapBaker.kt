package com.savsir.skylayer.engine.canvas

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class CloudTone {
    LIGHT,
    MEDIUM,
    HEAVY,
    STORM
}

/**
 * Offscreen CPU baker that pre-renders high-detail, turbulence-sculpted cumulus cloud
 * formations and fog wisps with internal billow self-shadowing, directional top-left crest
 * highlights, and feathery outer edges.
 */
object CloudBitmapBaker {

    private data class LobeSpec(
        val cx: Float,
        val cy: Float,
        val rx: Float,
        val ry: Float,
        val weight: Float
    )

    private data class CloudPalette(
        val shadowR: Int,
        val shadowG: Int,
        val shadowB: Int,
        val midR: Int,
        val midG: Int,
        val midB: Int,
        val litR: Int,
        val litG: Int,
        val litB: Int,
        val rimBoost: Float,
        val maxAlpha: Float,
        val threshold: Float,
        val softness: Float
    )

    fun bakeCloudBitmap(
        tone: CloudTone,
        isDaylight: Boolean,
        // Stretched across ~1.4x the screen width, so this keeps billows crisp on 1080p+ panels
        width: Int = 1120,
        height: Int = 448
    ): Bitmap {
        val safeW = width.coerceAtLeast(32)
        val safeH = height.coerceAtLeast(32)
        val lobes = lobesForTone(tone)
        val palette = paletteFor(tone, isDaylight)
        val seed = when (tone) {
            CloudTone.LIGHT -> 17
            CloudTone.MEDIUM -> 43
            CloudTone.HEAVY -> 79
            CloudTone.STORM -> 113
        }

        val total = safeW * safeH
        val densityField = FloatArray(total)
        val pixels = IntArray(total)
        val invW = 1f / safeW
        val invH = 1f / safeH

        // Pass 1: Compute detailed FBM cloud density field once per pixel
        for (y in 0 until safeH) {
            val v = y * invH
            val verticalFade = smoothstep(0.0f, 0.11f, v) * smoothstep(1.0f, 0.24f, v)
            if (verticalFade <= 0.001f) continue

            val rowOffset = y * safeW
            for (x in 0 until safeW) {
                val u = x * invW
                if (u < 0.01f || u > 0.99f) continue
                densityField[rowOffset + x] = sampleDetailedCloudDensity(u, v, lobes, seed)
            }
        }

        // Pass 2: Shade using O(1) density-field neighbor lookup along top-left light vector
        val lightDx = (0.018f * safeW).roundToInt().coerceAtLeast(1)
        val lightDy = (0.032f * safeH).roundToInt().coerceAtLeast(1)

        for (y in 0 until safeH) {
            val v = y * invH
            val verticalFade = smoothstep(0.0f, 0.11f, v) * smoothstep(1.0f, 0.24f, v)
            if (verticalFade <= 0.001f) continue

            val topLit = smoothstep(0.68f, 0.08f, v)
            val rowOffset = y * safeW
            val lightRowOffset = (y - lightDy).coerceAtLeast(0) * safeW

            for (x in 0 until safeW) {
                val rawDensity = densityField[rowOffset + x]
                if (rawDensity <= 0.02f) continue

                val u = x * invW
                val horizontalFade = smoothstep(0.0f, 0.08f, u) * smoothstep(1.0f, 0.92f, u)
                if (horizontalFade <= 0.001f) continue

                val density = smoothstep(
                    palette.threshold,
                    palette.threshold + palette.softness,
                    rawDensity
                )
                val alpha = (density * verticalFade * horizontalFade * palette.maxAlpha).coerceIn(0f, 1f)
                if (alpha <= 0.002f) continue

                val lightDensity = densityField[lightRowOffset + (x - lightDx).coerceAtLeast(0)]
                val localRelief = (0.54f + (rawDensity - lightDensity) * 4.8f).coerceIn(0f, 1f)
                val internalBillow = smoothstep(0.28f, 0.82f, rawDensity)
                val shade = (localRelief * 0.56f + topLit * 0.28f + internalBillow * 0.16f).coerceIn(0f, 1f)

                val fringeFactor = smoothstep(0.08f, 0.42f, density) * (1f - smoothstep(0.45f, 0.88f, density))
                val silverRim = (fringeFactor * topLit * localRelief * palette.rimBoost).coerceIn(0f, 0.52f)

                val baseRgb = sampleThreeStopColor(palette, shade)
                val baseR = (baseRgb ushr 16) and 0xFF
                val baseG = (baseRgb ushr 8) and 0xFF
                val baseB = baseRgb and 0xFF
                val r = lerpInt(baseR, 255, silverRim)
                val g = lerpInt(baseG, 255, silverRim)
                val b = lerpInt(baseB, 255, silverRim * 0.96f)
                val a = (alpha * 255f).roundToInt().coerceIn(0, 255)

                pixels[rowOffset + x] = Color.argb(a, r, g, b)
            }
        }

        // Soft anti-alias smoothing (slightly silkier for airy fair-weather cumulus); radii are
        // in texture pixels, so at the doubled size the same values give crisper edges
        val blurRadius = if (tone == CloudTone.LIGHT) 2 else 1
        boxBlurArgb(pixels, safeW, safeH, radius = blurRadius)
        return Bitmap.createBitmap(pixels, safeW, safeH, Bitmap.Config.ARGB_8888)
    }

    private fun sampleDetailedCloudDensity(
        u: Float,
        v: Float,
        lobes: List<LobeSpec>,
        seed: Int
    ): Float {
        val warpX = (fbm2d(u * 4.5f, v * 3.2f, seed, octaves = 4) - 0.5f) * 0.15f
        val warpY = (fbm2d(u * 4.5f + 11.3f, v * 3.2f + 5.7f, seed + 19, octaves = 4) - 0.5f) * 0.20f
        val wu = (u + warpX).coerceIn(0f, 1f)
        val wv = (v + warpY).coerceIn(0f, 1f)

        val baseField = evaluateLobes(wu, wv, lobes)
        if (baseField <= 0.02f) return 0f

        // Ridged billow noise creates natural cauliflower cumulus turrets and crisp internal folds
        val macroFbm = fbm2d(wu * 7.5f + 2.1f, wv * 5.2f + 4.3f, seed + 37, octaves = 4)
        val billowRidge = 1f - abs(macroFbm * 2f - 1f)
        // One octave more than the texture size alone would need: real detail, not upscaled blur
        val fineDetail = fbm2d(wu * 18.0f + 7.4f, wv * 13.0f + 1.9f, seed + 61, octaves = 4)
        val wispyStreaks = fbm2d(wu * 30.0f + 3.1f, wv * 18.0f + 8.7f, seed + 97, octaves = 3)

        return baseField * (0.54f + 0.26f * billowRidge + 0.16f * fineDetail + 0.08f * wispyStreaks)
    }

    fun bakeFogBitmap(
        isDaylight: Boolean,
        seed: Int = 211,
        width: Int = 720,
        height: Int = 240
    ): Bitmap {
        val safeW = width.coerceAtLeast(32)
        val safeH = height.coerceAtLeast(32)
        val pixels = IntArray(safeW * safeH)
        val invW = 1f / safeW
        val invH = 1f / safeH

        val baseR = if (isDaylight) 232 else 132
        val baseG = if (isDaylight) 239 else 150
        val baseB = if (isDaylight) 248 else 182

        for (y in 0 until safeH) {
            val v = y * invH
            // Soft bell-shaped vertical envelope fading to 0 at top & bottom edges
            val bellV = smoothstep(0.0f, 0.45f, v) * smoothstep(1.0f, 0.55f, v)
            if (bellV <= 0.002f) continue

            for (x in 0 until safeW) {
                val u = x * invW
                val edgeH = smoothstep(0.0f, 0.14f, u) * smoothstep(1.0f, 0.86f, u)
                if (edgeH <= 0.002f) continue

                // Horizontally wind-streaked stratified mist layers (not round blobs)
                val warpY = (fbm2d(u * 2.4f, v * 4.5f, seed + 13, octaves = 3) - 0.5f) * 0.16f
                val wv = (v + warpY).coerceIn(0f, 1f)
                val stratus = fbm2d(u * 2.2f + 1.7f, wv * 6.8f, seed, octaves = 4)
                val fineVeil = fbm2d(u * 5.2f + 4.3f, wv * 11.0f, seed + 41, octaves = 3)
                val mistDensity = smoothstep(0.24f, 0.78f, stratus * 0.68f + fineVeil * 0.32f)

                val alpha = (bellV * edgeH * (0.28f + 0.72f * mistDensity) * 0.34f).coerceIn(0f, 1f)
                if (alpha <= 0.002f) continue

                // Subtle cool-pearl vertical shading inside the mist ribbon
                val topLift = smoothstep(0.85f, 0.15f, v) * 0.12f
                val r = lerpInt(baseR, 255, topLift)
                val g = lerpInt(baseG, 255, topLift)
                val b = lerpInt(baseB, 255, topLift)
                val a = (alpha * 255f).roundToInt().coerceIn(0, 255)
                pixels[y * safeW + x] = Color.argb(a, r, g, b)
            }
        }

        boxBlurArgb(pixels, safeW, safeH, radius = 7)
        return Bitmap.createBitmap(pixels, safeW, safeH, Bitmap.Config.ARGB_8888)
    }

    internal fun fbm2d(x: Float, y: Float, seed: Int, octaves: Int = 3): Float {
        var sum = 0f
        var amp = 0.55f
        var freq = 1f
        var norm = 0f
        for (octave in 0 until octaves) {
            sum += valueNoise(x * freq, y * freq, seed + octave * 31) * amp
            norm += amp
            amp *= 0.5f
            freq *= 2.05f
        }
        return (sum / norm).coerceIn(0f, 1f)
    }

    internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge0 == edge1) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun lobesForTone(tone: CloudTone): List<LobeSpec> = when (tone) {
        // Asymmetric, flat-based fair-weather cumulus silhouettes with natural sky openings
        CloudTone.LIGHT -> listOf(
            // Left drifting cumulus with soft flat condensation base and stepped top
            LobeSpec(0.16f, 0.36f, 0.08f, 0.11f, 0.64f),
            LobeSpec(0.22f, 0.27f, 0.08f, 0.17f, 0.88f),
            LobeSpec(0.28f, 0.31f, 0.08f, 0.14f, 0.78f),
            LobeSpec(0.25f, 0.36f, 0.11f, 0.10f, 0.76f),
            LobeSpec(0.35f, 0.37f, 0.07f, 0.09f, 0.48f),
            // Right sculpted cumulus tower with leading shoulder and wispy tail
            LobeSpec(0.62f, 0.35f, 0.08f, 0.11f, 0.60f),
            LobeSpec(0.69f, 0.25f, 0.09f, 0.18f, 0.90f),
            LobeSpec(0.76f, 0.29f, 0.08f, 0.15f, 0.82f),
            LobeSpec(0.72f, 0.35f, 0.12f, 0.11f, 0.78f),
            LobeSpec(0.83f, 0.36f, 0.08f, 0.10f, 0.52f)
        )
        // Rich multi-tower cumulus bands
        CloudTone.MEDIUM -> listOf(
            LobeSpec(0.12f, 0.36f, 0.10f, 0.20f, 0.70f),
            LobeSpec(0.21f, 0.27f, 0.11f, 0.26f, 0.84f),
            LobeSpec(0.29f, 0.20f, 0.10f, 0.25f, 0.90f),
            LobeSpec(0.38f, 0.31f, 0.12f, 0.24f, 0.82f),
            LobeSpec(0.47f, 0.24f, 0.11f, 0.27f, 0.92f),
            LobeSpec(0.56f, 0.20f, 0.11f, 0.26f, 0.94f),
            LobeSpec(0.65f, 0.30f, 0.12f, 0.25f, 0.86f),
            LobeSpec(0.74f, 0.24f, 0.11f, 0.25f, 0.88f),
            LobeSpec(0.83f, 0.32f, 0.11f, 0.22f, 0.78f),
            LobeSpec(0.90f, 0.38f, 0.09f, 0.16f, 0.60f)
        )
        // Deep sculpted overcast deck
        CloudTone.HEAVY -> listOf(
            LobeSpec(0.10f, 0.34f, 0.12f, 0.26f, 0.78f),
            LobeSpec(0.19f, 0.24f, 0.13f, 0.31f, 0.88f),
            LobeSpec(0.29f, 0.19f, 0.13f, 0.30f, 0.92f),
            LobeSpec(0.39f, 0.28f, 0.14f, 0.31f, 0.88f),
            LobeSpec(0.48f, 0.21f, 0.14f, 0.33f, 0.95f),
            LobeSpec(0.58f, 0.26f, 0.14f, 0.32f, 0.92f),
            LobeSpec(0.68f, 0.20f, 0.13f, 0.31f, 0.92f),
            LobeSpec(0.78f, 0.29f, 0.14f, 0.29f, 0.86f),
            LobeSpec(0.87f, 0.34f, 0.12f, 0.25f, 0.78f)
        )
        // Dramatic storm cloud deck with heavy rolling base
        CloudTone.STORM -> listOf(
            LobeSpec(0.12f, 0.32f, 0.14f, 0.28f, 0.84f),
            LobeSpec(0.23f, 0.22f, 0.15f, 0.34f, 0.92f),
            LobeSpec(0.35f, 0.26f, 0.16f, 0.34f, 0.92f),
            LobeSpec(0.47f, 0.19f, 0.16f, 0.36f, 0.97f),
            LobeSpec(0.59f, 0.25f, 0.16f, 0.35f, 0.95f),
            LobeSpec(0.71f, 0.21f, 0.15f, 0.34f, 0.94f),
            LobeSpec(0.82f, 0.29f, 0.15f, 0.31f, 0.88f),
            LobeSpec(0.90f, 0.35f, 0.12f, 0.24f, 0.74f)
        )
    }

    private fun paletteFor(tone: CloudTone, isDaylight: Boolean): CloudPalette = when (tone) {
        CloudTone.LIGHT -> if (isDaylight) {
            CloudPalette(
                shadowR = 186, shadowG = 202, shadowB = 228,
                midR = 236, midG = 244, midB = 255,
                litR = 255, litG = 255, litB = 255,
                rimBoost = 0.46f,
                maxAlpha = 0.80f,
                threshold = 0.21f,
                softness = 0.40f
            )
        } else {
            CloudPalette(
                shadowR = 58, shadowG = 76, shadowB = 110,
                midR = 104, midG = 126, midB = 166,
                litR = 160, litG = 184, litB = 222,
                rimBoost = 0.34f,
                maxAlpha = 0.64f,
                threshold = 0.22f,
                softness = 0.40f
            )
        }
        CloudTone.MEDIUM -> if (isDaylight) {
            CloudPalette(
                shadowR = 142, shadowG = 160, shadowB = 188,
                midR = 208, midG = 220, midB = 238,
                litR = 250, litG = 253, litB = 255,
                rimBoost = 0.42f,
                maxAlpha = 0.86f,
                threshold = 0.20f,
                softness = 0.34f
            )
        } else {
            CloudPalette(
                shadowR = 42, shadowG = 56, shadowB = 84,
                midR = 82, midG = 100, midB = 134,
                litR = 130, litG = 152, litB = 188,
                rimBoost = 0.28f,
                maxAlpha = 0.74f,
                threshold = 0.22f,
                softness = 0.34f
            )
        }
        CloudTone.HEAVY -> if (isDaylight) {
            CloudPalette(
                shadowR = 106, shadowG = 120, shadowB = 146,
                midR = 168, midG = 180, midB = 202,
                litR = 224, litG = 232, litB = 246,
                rimBoost = 0.34f,
                maxAlpha = 0.88f,
                threshold = 0.17f,
                softness = 0.32f
            )
        } else {
            CloudPalette(
                shadowR = 30, shadowG = 40, shadowB = 62,
                midR = 62, midG = 76, midB = 104,
                litR = 104, litG = 122, litB = 156,
                rimBoost = 0.24f,
                maxAlpha = 0.80f,
                threshold = 0.18f,
                softness = 0.32f
            )
        }
        CloudTone.STORM -> if (isDaylight) {
            CloudPalette(
                shadowR = 40, shadowG = 50, shadowB = 68,
                midR = 78, midG = 92, midB = 114,
                litR = 132, litG = 148, litB = 172,
                rimBoost = 0.26f,
                maxAlpha = 0.90f,
                threshold = 0.15f,
                softness = 0.30f
            )
        } else {
            CloudPalette(
                shadowR = 20, shadowG = 28, shadowB = 44,
                midR = 44, midG = 56, midB = 80,
                litR = 78, litG = 94, litB = 124,
                rimBoost = 0.20f,
                maxAlpha = 0.86f,
                threshold = 0.16f,
                softness = 0.30f
            )
        }
    }

    private fun sampleThreeStopColor(p: CloudPalette, t: Float): Int {
        val r: Int
        val g: Int
        val b: Int
        if (t < 0.5f) {
            val k = t * 2f
            r = lerpInt(p.shadowR, p.midR, k)
            g = lerpInt(p.shadowG, p.midG, k)
            b = lerpInt(p.shadowB, p.midB, k)
        } else {
            val k = (t - 0.5f) * 2f
            r = lerpInt(p.midR, p.litR, k)
            g = lerpInt(p.midG, p.litG, k)
            b = lerpInt(p.midB, p.litB, k)
        }
        return (r shl 16) or (g shl 8) or b
    }

    private fun evaluateLobes(u: Float, v: Float, lobes: List<LobeSpec>): Float {
        var accum = 0f
        for (lobe in lobes) {
            val dx = (u - lobe.cx) / lobe.rx
            val dy = (v - lobe.cy) / lobe.ry
            val d2 = dx * dx + dy * dy
            if (d2 >= 1f) continue
            val contribution = (1f - smoothstep(0.08f, 1.0f, sqrt(d2))) * lobe.weight
            accum = 1f - (1f - accum) * (1f - contribution)
        }
        return accum.coerceIn(0f, 1f)
    }

    private fun valueNoise(x: Float, y: Float, seed: Int): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val xf = x - xi
        val yf = y - yi

        val u = xf * xf * (3f - 2f * xf)
        val v = yf * yf * (3f - 2f * yf)

        val n00 = hash2(xi, yi, seed)
        val n10 = hash2(xi + 1, yi, seed)
        val n01 = hash2(xi, yi + 1, seed)
        val n11 = hash2(xi + 1, yi + 1, seed)

        val nx0 = n00 + (n10 - n00) * u
        val nx1 = n01 + (n11 - n01) * u
        return nx0 + (nx1 - nx0) * v
    }

    private fun hash2(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0xFFFF) / 65535f)
    }

    private fun lerpInt(a: Int, b: Int, t: Float): Int =
        (a + (b - a) * t).roundToInt().coerceIn(0, 255)

    private fun boxBlurArgb(pixels: IntArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0) return
        val temp = IntArray(pixels.size)
        val window = radius * 2 + 1

        for (y in 0 until height) {
            val rowOffset = y * width
            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (k in -radius..radius) {
                val sx = k.coerceIn(0, width - 1)
                val c = pixels[rowOffset + sx]
                val a = (c ushr 24) and 0xFF
                sumA += a
                sumR += ((c ushr 16) and 0xFF) * a
                sumG += ((c ushr 8) and 0xFF) * a
                sumB += (c and 0xFF) * a
            }
            for (x in 0 until width) {
                val avgA = (sumA / window).coerceIn(0, 255)
                temp[rowOffset + x] = if (sumA > 0 && avgA > 0) {
                    val r = (sumR / sumA).coerceIn(0, 255)
                    val g = (sumG / sumA).coerceIn(0, 255)
                    val b = (sumB / sumA).coerceIn(0, 255)
                    (avgA shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    0
                }
                val removeX = (x - radius).coerceIn(0, width - 1)
                val addX = (x + radius + 1).coerceIn(0, width - 1)
                val rc = pixels[rowOffset + removeX]
                val ac = pixels[rowOffset + addX]
                val ra = (rc ushr 24) and 0xFF
                val aa = (ac ushr 24) and 0xFF
                sumA += aa - ra
                sumR += ((ac ushr 16) and 0xFF) * aa - ((rc ushr 16) and 0xFF) * ra
                sumG += ((ac ushr 8) and 0xFF) * aa - ((rc ushr 8) and 0xFF) * ra
                sumB += (ac and 0xFF) * aa - (rc and 0xFF) * ra
            }
        }

        for (x in 0 until width) {
            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (k in -radius..radius) {
                val sy = k.coerceIn(0, height - 1)
                val c = temp[sy * width + x]
                val a = (c ushr 24) and 0xFF
                sumA += a
                sumR += ((c ushr 16) and 0xFF) * a
                sumG += ((c ushr 8) and 0xFF) * a
                sumB += (c and 0xFF) * a
            }
            for (y in 0 until height) {
                val avgA = (sumA / window).coerceIn(0, 255)
                pixels[y * width + x] = if (sumA > 0 && avgA > 0) {
                    val r = (sumR / sumA).coerceIn(0, 255)
                    val g = (sumG / sumA).coerceIn(0, 255)
                    val b = (sumB / sumA).coerceIn(0, 255)
                    (avgA shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    0
                }
                val removeY = (y - radius).coerceIn(0, height - 1)
                val addY = (y + radius + 1).coerceIn(0, height - 1)
                val rc = temp[removeY * width + x]
                val ac = temp[addY * width + x]
                val ra = (rc ushr 24) and 0xFF
                val aa = (ac ushr 24) and 0xFF
                sumA += aa - ra
                sumR += ((ac ushr 16) and 0xFF) * aa - ((rc ushr 16) and 0xFF) * ra
                sumG += ((ac ushr 8) and 0xFF) * aa - ((rc ushr 8) and 0xFF) * ra
                sumB += (ac and 0xFF) * aa - (rc and 0xFF) * ra
            }
        }
    }
}
