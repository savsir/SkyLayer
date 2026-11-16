#version 300 es
precision mediump float;
precision mediump int;

in highp vec2 vUv;
out vec4 fragColor;

uniform sampler2D uWallpaperTex;
uniform sampler2D uMaskTex;
uniform sampler2D uAtmosphereTex;
uniform float uHasWallpaper;
uniform float uHasMask;
uniform float uHasAtmosphere;
uniform float uHighlightMask;

uniform highp vec2 uResolution;
uniform highp vec2 uImageSize;
uniform highp float uTime;

// 0: CLEAR_DAY, 1: CLEAR_NIGHT, 2: PARTLY_CLOUDY, 3: CLOUDY, 4: FOG,
// 5: DRIZZLE, 6: RAIN, 7: HEAVY_RAIN, 8: THUNDERSTORM, 9: SNOW
uniform int uWeatherType;
uniform float uIntensity;
uniform float uDropletsStrength;
uniform float uAtmosphereDim;
uniform float uIsDaylight;
uniform float uWindSpeed;
uniform float uEffectAlpha;

#if defined(WEATHER_RAIN) || defined(WEATHER_LIGHTNING)
float hash12(highp vec2 p) {
    highp vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
#endif

#if defined(WEATHER_CLEAR) || defined(WEATHER_PARTLY_CLOUDY) || defined(WEATHER_RAIN) || defined(WEATHER_SNOW)
highp vec2 hash22(highp vec2 p) {
    highp vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}
#endif

highp vec2 computeCoverUv(highp vec2 screenUv) {
    highp vec2 safeRes = max(uResolution, vec2(1.0));
    highp vec2 safeImg = max(uImageSize, vec2(1.0));
    highp float screenAspect = safeRes.x / safeRes.y;
    highp float imgAspect = safeImg.x / safeImg.y;

    highp vec2 scale = vec2(1.0);
    if (screenAspect > imgAspect) {
        scale.y = imgAspect / screenAspect;
    } else {
        scale.x = screenAspect / imgAspect;
    }
    highp vec2 uprightUv = vec2(screenUv.x, 1.0 - screenUv.y);
    highp vec2 centered = (uprightUv - 0.5) * scale + 0.5;
    return clamp(centered, vec2(0.001), vec2(0.999));
}

vec3 defaultBackdrop(highp vec2 uv) {
    vec3 topColor = mix(vec3(0.04, 0.08, 0.16), vec3(0.14, 0.29, 0.52), uIsDaylight);
    vec3 bottomColor = mix(vec3(0.09, 0.13, 0.24), vec3(0.34, 0.50, 0.72), uIsDaylight);
    float wave = 0.04 * sin(uv.x * 3.14159 + uTime * 0.14);
    return mix(bottomColor, topColor, clamp(float(uv.y) + wave, 0.0, 1.0));
}

vec3 sampleWallpaperColor(highp vec2 uv) {
    if (uHasWallpaper > 0.5) {
        return texture(uWallpaperTex, uv).rgb;
    }
    return defaultBackdrop(uv);
}

#if defined(WEATHER_CLEAR) || defined(WEATHER_PARTLY_CLOUDY)
// Crisp, natural off-screen top-right solar glow, diagonal god rays, and optional subtle lens halos
vec3 offscreenSunEffect(highp vec2 aspectUv, float aspect, highp float t, float strength, float includeHalos) {
    highp vec2 sunPos = vec2(aspect * 1.09, 1.09);
    highp vec2 toFrag = aspectUv - sunPos;
    float dist = length(toFrag);
    float angle = atan(float(toFrag.y), float(toFrag.x));

    // Focused warm-white solar glow near top-right corner
    float coreSpill = exp(-dist * 2.25) * 0.40;
    float softSpill = exp(-dist * 1.05) * 0.13;

    // Soft diagonal god-ray shafts fanning into upper sky
    float rayA = 0.5 + 0.5 * sin(angle * 10.0 + float(t * 0.18));
    float rayB = 0.5 + 0.5 * cos(angle * 16.0 - float(t * 0.12));
    float shafts = pow(clamp(rayA * 0.60 + rayB * 0.40, 0.0, 1.0), 2.2);
    float rayMask = shafts * exp(-dist * 1.12) * 0.27;

    vec3 sunWhiteGold = vec3(1.00, 0.96, 0.86);
    vec3 result = sunWhiteGold * (coreSpill + softSpill + rayMask);

    if (includeHalos > 0.5) {
        // Delicate translucent optical lens halos along diagonal axis
        vec2 center = vec2(aspect * 0.46, 0.52);
        vec2 axis = center - vec2(sunPos);

        vec2 h1Pos = vec2(sunPos) + axis * 0.54;
        float d1 = length(vec2(aspectUv) - h1Pos);
        float halo1 = smoothstep(0.105, 0.020, d1) * 0.072 +
                      smoothstep(0.020, 0.0, abs(d1 - 0.090)) * 0.045;

        vec2 h2Pos = vec2(sunPos) + axis * 0.82;
        float d2 = length(vec2(aspectUv) - h2Pos);
        float halo2 = smoothstep(0.070, 0.014, d2) * 0.050;

        vec2 h3Pos = vec2(sunPos) + axis * 1.10;
        float d3 = length(vec2(aspectUv) - h3Pos);
        float halo3 = smoothstep(0.020, 0.0, abs(d3 - 0.062)) * 0.046;

        vec3 softAmber = vec3(1.00, 0.87, 0.70);
        vec3 coolPrism = vec3(0.80, 0.92, 1.00);
        result += softAmber * (halo1 + halo2);
        result += mix(softAmber, coolPrism, 0.5) * halo3;
    }

    return result * strength;
}

float starField(highp vec2 uv, highp float t) {
    highp vec2 st = uv * 95.0;
    highp vec2 id = floor(st);
    vec2 rnd = vec2(hash22(id));
    if (rnd.x < 0.965) return 0.0;

    vec2 gv = vec2(fract(st)) - 0.5;
    float twinkle = 0.55 + 0.45 * sin(float(t) * (1.8 + rnd.y * 3.5) + rnd.x * 40.0);
    float d = length(gv - (rnd - 0.5) * 0.4);
    float star = smoothstep(0.16, 0.02, d) * twinkle;
    star *= smoothstep(0.15, 0.72, float(uv.y));
    return star;
}
#endif

#ifdef WEATHER_RAIN
// Tapered needle-like rain streaks (bright leading tip, silky fading tail)
float aestheticRainStreaks(highp vec2 aspectUv, highp float t, float cols, float speed, float angle, float density) {
    float cs = cos(angle);
    float sn = sin(angle);
    highp vec2 ruv = mat2(cs, -sn, sn, cs) * aspectUv;

    highp float colId = floor(ruv.x * cols);
    float colRnd = hash12(vec2(colId, 19.7));
    highp float rowScale = cols * mix(0.065, 0.095, colRnd);

    highp vec2 st = vec2(ruv.x * cols, ruv.y * rowScale + t * speed * (0.82 + 0.36 * colRnd) + colRnd * 23.0);
    highp vec2 id = floor(st);
    vec2 gv = vec2(fract(st));

    vec2 rnd = vec2(hash22(id));
    if (rnd.x > density) return 0.0;

    float xCenter = 0.22 + 0.56 * rnd.y;
    float dx = abs(gv.x - xCenter);
    float width = mix(0.042, 0.078, rnd.x);
    float xShape = exp(-pow(dx / width, 2.0));

    float headPos = 0.12 + 0.25 * fract(rnd.y * 7.3);
    float distAlong = gv.y - headPos;
    float tailLen = mix(0.32, 0.56, rnd.y);
    float yShape = smoothstep(-0.04, 0.03, distAlong) * smoothstep(tailLen, 0.0, distAlong);

    return xShape * yShape * (0.55 + 0.45 * rnd.y);
}

struct GlassDrops {
    vec2 grad;
    float alpha;
    float spec;
    float shade;
};

// Fine, jewel-like glass water beads with teardrop contour, contact shadow, rim & inverted refraction
GlassDrops aestheticGlassDrops(highp vec2 aspectUv, highp float t, float scale, float density, bool includeMicro) {
    highp vec2 st = aspectUv * vec2(scale, scale * 0.84);
    highp float col = floor(st.x);
    float colSeed = hash12(vec2(col, 41.3));

    // Only occasional columns gently glide downward; most beads cling calmly
    float isSliding = step(0.72, colSeed);
    float slideSpeed = isSliding * (0.16 + 0.22 * colSeed);
    st.y += t * slideSpeed + colSeed * 17.0;

    highp vec2 id = floor(st);
    vec2 gv = vec2(fract(st)) - 0.5;
    vec2 rnd = vec2(hash22(id));

    vec2 gradOut = vec2(0.0);
    float alphaOut = 0.0;
    float specOut = 0.0;
    float shadeOut = 0.0;

    if (rnd.x >= 1.0 - density) {
        vec2 rnd2 = vec2(hash22(id + vec2(37.2, 91.7)));
        float radius = mix(0.055, 0.112, rnd2.x);

        // Uncorrelated offsets bounded strictly within cell to prevent any clipping
        float maxOff = 0.42 - radius * 1.25;
        float meander = isSliding * sin(float(st.y) * 2.2 + colSeed * 19.0) * 0.035;
        float xOff = clamp((rnd.y - 0.5) * 2.0 * maxOff + meander, -maxOff, maxOff);
        float yOff = (rnd2.y - 0.5) * 2.0 * maxOff;
        vec2 p = gv - vec2(xOff, yOff);

        float maxBeadR = radius * 1.65;
        if (dot(p, p) < maxBeadR * maxBeadR) {
            // Natural gravity-sagging teardrop contour (fuller base, gently tapered top)
            float yNorm = clamp(p.y / max(radius, 0.001), -1.0, 1.0);
            float widthFactor = mix(0.90, 1.14, smoothstep(-1.0, 1.0, yNorm));
            vec2 beadP = vec2(p.x * widthFactor, p.y * 0.88);
            float d = length(beadP);

            float body = smoothstep(radius, radius * 0.78, d);
            if (body > 0.001) {
                vec2 normal = beadP / max(radius, 0.0001);
                float dome = 1.0 - smoothstep(0.0, radius, d);
                gradOut += (-normal * dome * body) * 1.40;
                alphaOut += body;

                vec2 specPos = vec2(0.26, 0.30) * radius;
                float spec = smoothstep(radius * 0.28, radius * 0.03, length(beadP - specPos)) * body;
                float bottomCaustic = smoothstep(radius * 0.34, radius * 0.88, d) *
                                      clamp(-normal.y * 0.75 - normal.x * 0.25 + 0.15, 0.0, 1.0) *
                                      body * 0.45;
                specOut += spec * 0.92 + bottomCaustic;
                shadeOut += smoothstep(radius * 0.62, radius * 0.96, d) * body * 0.24;
            }

            if (body < 0.999) {
                float shadowD = length(beadP - vec2(-0.04, -0.22) * radius);
                shadeOut += smoothstep(radius * 1.22, radius * 0.68, shadowD) * (1.0 - body) * 0.22;
            }
        }

        // Tiny receding wake beads behind sliding drops (kept safely within cell bounds)
        if (isSliding > 0.5) {
            if (yOff + radius * 1.55 < 0.42) {
                vec2 wake1P = gv - vec2(xOff, yOff + radius * 1.55);
                float wake1R = radius * 0.42;
                float w1d2 = dot(wake1P, wake1P);
                if (w1d2 < wake1R * wake1R) {
                    float wake1 = smoothstep(wake1R, wake1R * 0.60, sqrt(w1d2)) * 0.75;
                    if (wake1 > 0.001) {
                        gradOut += (-(wake1P / max(wake1R, 0.0001)) * wake1 * 0.55);
                        alphaOut += wake1 * 0.85;
                        specOut += smoothstep(wake1R * 0.45, wake1R * 0.05, length(wake1P - vec2(0.24, 0.28) * wake1R)) * wake1 * 0.65;
                    }
                }
            }
            if (yOff + radius * 2.45 < 0.44) {
                vec2 wake2P = gv - vec2(xOff, yOff + radius * 2.45);
                float wake2R = radius * 0.28;
                float w2d2 = dot(wake2P, wake2P);
                if (w2d2 < wake2R * wake2R) {
                    float wake2 = smoothstep(wake2R, wake2R * 0.55, sqrt(w2d2)) * 0.55;
                    alphaOut += wake2 * 0.75;
                }
            }
        }
    }

    // Fine micro-condensation mist beads
    if (includeMicro) {
        highp vec2 microGrid = aspectUv * (scale * 2.45);
        highp vec2 microId = floor(microGrid);
        vec2 microRnd = vec2(hash22(microId + 73.1));
        if (microRnd.x >= 1.0 - density * 0.65) {
            vec2 microGv = vec2(fract(microGrid)) - 0.5;
            vec2 microRnd2 = vec2(hash22(microId + 19.4));
            vec2 microP = microGv - (microRnd2 - 0.5) * 0.68;
            float microR = mix(0.040, 0.072, microRnd.y);
            float microD2 = dot(microP, microP);
            if (microD2 < microR * microR) {
                float microD = sqrt(microD2);
                float microBody = smoothstep(microR, microR * 0.60, microD) * 0.68;
                vec2 microNormal = microP / max(microR, 0.0001);
                float microSpec = smoothstep(microR * 0.42, microR * 0.05, length(microP - vec2(0.24, 0.28) * microR)) * microBody;
                float microRim = smoothstep(microR * 0.55, microR * 0.95, microD) * microBody * 0.16;
                gradOut -= microNormal * microBody * 0.55;
                alphaOut += microBody * 0.72;
                specOut += microSpec * 0.60;
                shadeOut += microRim;
            }
        }
    }

    GlassDrops res;
    res.grad = gradOut;
    res.alpha = clamp(alphaOut, 0.0, 1.0);
    res.spec = clamp(specOut, 0.0, 1.0);
    res.shade = clamp(shadeOut, 0.0, 0.45);
    return res;
}
#endif

#ifdef WEATHER_SNOW
// 2x2 closest-quadrant neighbor check -> zero cell-edge clipping with <45% of 3x3 work
float snowLayer(highp vec2 aspectUv, highp float t, float scale, float speed, float blur) {
    highp vec2 st = aspectUv * scale;
    st.y += t * speed;
    highp vec2 baseId = floor(st);
    vec2 baseGv = vec2(fract(st));
    vec2 quad = step(0.5, baseGv) * 2.0 - 1.0;

    float accum = 0.0;
    for (int iy = 0; iy < 2; iy++) {
        float dy = (iy == 0) ? 0.0 : quad.y;
        for (int ix = 0; ix < 2; ix++) {
            float dx = (ix == 0) ? 0.0 : quad.x;
            vec2 neighbor = vec2(dx, dy);
            highp vec2 cellId = baseId + neighbor;
            vec2 rnd = vec2(hash22(cellId));
            if (rnd.x < 0.56) continue;

            float xRand = fract(rnd.x * 7.13) - 0.5;
            float sway = sin(float(t) * (0.9 + rnd.y * 0.8) + rnd.x * 6.2831) * 0.14;
            vec2 centerInCell = vec2(0.5 + xRand * 0.36 + sway, 0.5 + (rnd.y - 0.5) * 0.44);
            vec2 diff = neighbor + centerInCell - baseGv;
            float radius = mix(0.055, 0.135, rnd.y);
            float outerR = radius + blur;
            float d2 = dot(diff, diff);
            if (d2 < outerR * outerR) {
                accum += smoothstep(outerR, radius * 0.2, sqrt(d2));
            }
        }
    }
    return clamp(accum, 0.0, 1.0);
}
#endif

#ifdef WEATHER_LIGHTNING
float lightningFlash(highp float t) {
    float cycle = 8.5;
    float phase = float(mod(t, cycle));
    float bucket = float(floor(t / cycle));
    float jitter = hash12(vec2(bucket, 3.1));
    float trigger = 2.0 + jitter * 4.2;
    float p1 = exp(-abs(phase - trigger) * 28.0);
    float p2 = exp(-abs(phase - (trigger + 0.16)) * 22.0) * 0.75;
    return clamp(p1 + p2, 0.0, 1.0);
}
#endif

void main() {
    highp vec2 coverUv = computeCoverUv(vUv);

    if (uEffectAlpha <= 0.001) {
        fragColor = vec4(sampleWallpaperColor(coverUv), 1.0);
        return;
    }

    highp float aspect = uResolution.x / max(uResolution.y, 1.0);
    highp vec2 aspectUv = vec2(vUv.x * aspect, vUv.y);

    float hasDepth = step(0.5, uHasMask) * step(0.5, uHasWallpaper);
    vec3 rawWallpaper = sampleWallpaperColor(coverUv);
    vec3 bgColor = rawWallpaper;
    vec3 fgColor = rawWallpaper;
    float subjectMask = (hasDepth > 0.5) ? texture(uMaskTex, coverUv).a : 0.0;

    // Atmospheric mood grading specialized per compiled weather group
    float dimFactor = uAtmosphereDim * (0.25 + 0.40 * uIntensity);
    vec3 moodTint = vec3(1.0);

#ifdef WEATHER_CLEAR
    if (uWeatherType == 0) {
        moodTint = mix(vec3(0.72, 0.80, 1.02), vec3(1.00, 1.00, 1.00), uIsDaylight);
        dimFactor = mix(max(dimFactor, 0.24), 0.0, uIsDaylight);
    } else {
        moodTint = vec3(0.72, 0.80, 1.02);
        dimFactor = max(dimFactor, 0.24);
    }
#elif defined(WEATHER_PARTLY_CLOUDY)
    moodTint = mix(vec3(0.74, 0.82, 1.00), vec3(0.98, 0.99, 1.01), uIsDaylight);
    dimFactor = mix(max(dimFactor * 0.65, 0.20), dimFactor * 0.18, uIsDaylight);
#elif defined(WEATHER_CLOUDY)
    moodTint = mix(vec3(0.58, 0.65, 0.82), vec3(0.78, 0.83, 0.90), uIsDaylight);
    dimFactor = mix(max(dimFactor, 0.28), max(dimFactor * 0.72, 0.14 * uIntensity), uIsDaylight);
#elif defined(WEATHER_FOG)
    moodTint = mix(vec3(0.66, 0.73, 0.88), vec3(0.86, 0.90, 0.96), uIsDaylight);
    dimFactor = mix(max(dimFactor, 0.22), dimFactor * 0.85, uIsDaylight);
#elif defined(WEATHER_RAIN)
    float rainLevel = 0.58;
    float streakDensity = 0.48;
    float streakSpeed = 4.5;
    float streakAlpha = 0.25;
    float dropRate = 0.42;
    float dropRefract = 0.72;

    if (uWeatherType == 5) {
        rainLevel = 0.28;
        streakDensity = 0.22;
        streakSpeed = 2.9;
        streakAlpha = 0.14;
        dropRate = 0.14;
        dropRefract = 0.35;
        moodTint = mix(vec3(0.68, 0.75, 0.92), vec3(0.88, 0.92, 0.98), uIsDaylight);
        dimFactor = mix(max(dimFactor * 0.75, 0.20), dimFactor * 0.45, uIsDaylight);
    } else if (uWeatherType == 6) {
        moodTint = mix(vec3(0.60, 0.68, 0.88), vec3(0.80, 0.87, 0.97), uIsDaylight);
        dimFactor = mix(max(dimFactor * 0.90, 0.26), dimFactor * 0.72, uIsDaylight);
    } else if (uWeatherType == 7) {
        rainLevel = 0.88;
        streakDensity = 0.78;
        streakSpeed = 6.4;
        streakAlpha = 0.38;
        dropRate = 0.74;
        dropRefract = 1.00;
        moodTint = mix(vec3(0.54, 0.62, 0.84), vec3(0.72, 0.80, 0.94), uIsDaylight);
        dimFactor = mix(max(dimFactor, 0.34), max(dimFactor, 0.22), uIsDaylight);
    } else {
        rainLevel = 0.96;
        streakDensity = 0.86;
        streakSpeed = 7.0;
        streakAlpha = 0.42;
        dropRate = 0.78;
        dropRefract = 1.00;
        moodTint = mix(vec3(0.48, 0.56, 0.78), vec3(0.65, 0.72, 0.89), uIsDaylight);
        dimFactor = mix(max(dimFactor, 0.42), max(dimFactor, 0.32), uIsDaylight);
    }
#elif defined(WEATHER_SNOW)
    moodTint = mix(vec3(0.68, 0.76, 0.96), vec3(0.92, 0.96, 1.04), uIsDaylight);
    dimFactor = mix(max(dimFactor, 0.22), dimFactor * 0.45, uIsDaylight);
#endif

    bgColor = bgColor * moodTint * (1.0 - dimFactor * 0.55);

    // Katman 1: Back Weather Layer (behind subject)
    vec3 backLayer = bgColor;

#if defined(WEATHER_PARTLY_CLOUDY) || defined(WEATHER_CLOUDY) || defined(WEATHER_FOG) || defined(WEATHER_RAIN)
    vec4 atmo = (uHasAtmosphere > 0.5) ? texture(uAtmosphereTex, vUv) : vec4(0.0);
#endif

#ifdef WEATHER_CLEAR
    if (uWeatherType == 0) {
        if (uIsDaylight > 0.01) {
            vec3 sunAdd = offscreenSunEffect(aspectUv, float(aspect), uTime, uIntensity * 0.92 * uIsDaylight, 1.0);
            backLayer += sunAdd * (1.0 - backLayer * 0.22);
        }
        if (uIsDaylight < 0.99) {
            float stars = starField(aspectUv, uTime) * uIntensity * (1.0 - uIsDaylight);
            highp vec2 moonPos = vec2(aspect * 1.04, 1.04);
            float moonGlow = exp(-length(vec2(aspectUv - moonPos)) * 1.9) * 0.28 * uIntensity * (1.0 - uIsDaylight);
            backLayer += vec3(0.86, 0.92, 1.0) * (stars * 0.85 + moonGlow);
        }
    } else {
        float stars = starField(aspectUv, uTime) * uIntensity;
        highp vec2 moonPos = vec2(aspect * 1.04, 1.04);
        float moonGlow = exp(-length(vec2(aspectUv - moonPos)) * 1.9) * 0.28 * uIntensity;
        backLayer += vec3(0.86, 0.92, 1.0) * (stars * 0.85 + moonGlow);
    }
#elif defined(WEATHER_PARTLY_CLOUDY)
    float skyGapVisibility = clamp(1.0 - atmo.a * 0.85, 0.16, 1.0);
    if (uIsDaylight > 0.01) {
        vec3 sunAdd = offscreenSunEffect(aspectUv, float(aspect), uTime, uIntensity * 0.50 * skyGapVisibility * uIsDaylight, 0.0);
        backLayer += sunAdd * (1.0 - backLayer * 0.25);
    }
    if (uIsDaylight < 0.99) {
        float nightFactor = (1.0 - uIsDaylight) * skyGapVisibility;
        float stars = starField(aspectUv, uTime) * uIntensity * nightFactor;
        highp vec2 moonPos = vec2(aspect * 1.04, 1.04);
        float moonGlow = exp(-length(vec2(aspectUv - moonPos)) * 1.9) * 0.24 * uIntensity * nightFactor;
        backLayer += vec3(0.84, 0.91, 1.0) * (stars * 0.80 + moonGlow);
    }
    backLayer = backLayer * (1.0 - atmo.a) + atmo.rgb;
#elif defined(WEATHER_CLOUDY) || defined(WEATHER_FOG) || defined(WEATHER_RAIN)
    backLayer = backLayer * (1.0 - atmo.a) + atmo.rgb;
#endif

#ifdef WEATHER_RAIN
    // Distant Rain (behind subject)
    float windNorm = clamp(uWindSpeed / 40.0, 0.22, 1.15);
    float distSlant = mix(0.05, 0.15, rainLevel) * windNorm;
    float distRain = aestheticRainStreaks(aspectUv, uTime, 48.0, streakSpeed * 0.82, distSlant, streakDensity * 0.72);
    vec3 distRainCol = mix(vec3(0.48, 0.58, 0.78), vec3(0.72, 0.82, 0.95), uIsDaylight);
    float distRainGain = mix(0.50, 0.65, uIsDaylight);
    backLayer += distRainCol * distRain * streakAlpha * distRainGain * uIntensity;
#endif

#ifdef WEATHER_SNOW
    // Distant Snow (behind subject)
    float farSnow = snowLayer(aspectUv, uTime, 18.0, 0.40, 0.04) +
                    snowLayer(aspectUv + vec2(3.1, 1.7), uTime, 12.0, 0.56, 0.05);
    vec3 farSnowCol = mix(vec3(0.68, 0.78, 0.95), vec3(0.92, 0.96, 1.00), uIsDaylight);
    float farSnowAlpha = mix(0.36, 0.46, uIsDaylight);
    backLayer += farSnowCol * clamp(farSnow, 0.0, 1.0) * farSnowAlpha * uIntensity;
#endif

#ifdef WEATHER_LIGHTNING
    // Lightning flash behind subject
    float flash = lightningFlash(uTime) * uIntensity * mix(1.15, 0.88, uIsDaylight);
    backLayer += vec3(0.78, 0.86, 1.0) * flash * 0.60;
#endif

    // Katman 2: Foreground Subject Cutout
    vec3 composed = backLayer;
    if (hasDepth > 0.5 && subjectMask > 0.001) {
        vec3 gradedSubject = fgColor * mix(vec3(1.0), moodTint, 0.60) * (1.0 - dimFactor * 0.20);
#if defined(WEATHER_CLEAR) || defined(WEATHER_PARTLY_CLOUDY)
        float rimStrength = (uWeatherType == 2) ? 0.045 : 0.09;
        vec3 rimColor = mix(vec3(0.74, 0.84, 1.00), vec3(1.00, 0.96, 0.88), uIsDaylight);
        if (uWeatherType == 1) {
            rimColor = vec3(0.74, 0.84, 1.00);
            rimStrength = 0.07;
        }
        float topRightRim = smoothstep(0.55, 1.0, float(vUv.x)) * smoothstep(0.55, 1.0, float(vUv.y));
        gradedSubject += rimColor * topRightRim * rimStrength * uIntensity;
#endif
#ifdef WEATHER_LIGHTNING
        if (flash > 0.01) {
            gradedSubject += vec3(0.65, 0.76, 0.98) * flash * 0.22;
        }
#endif
#ifdef WEATHER_FOG
        vec3 fogColor = mix(vec3(0.26, 0.32, 0.44), vec3(0.86, 0.90, 0.95), uIsDaylight);
        float subtleWrap = clamp(atmo.a * 0.28, 0.0, 0.12);
        gradedSubject = mix(gradedSubject, fogColor, subtleWrap);
#endif
        composed = mix(backLayer, gradedSubject, subjectMask);
    }

    // Katman 3: Front Weather Layer (in front of subject / on screen glass)
#ifdef WEATHER_RAIN
    // Fine aesthetic glass water beads with crisp specular highlights, rim & lens refraction
    float effectiveDropRate = clamp(dropRate * uIntensity * uDropletsStrength, 0.0, 0.84);
    if (effectiveDropRate > 0.02) {
        GlassDrops dropsA = aestheticGlassDrops(aspectUv, uTime * 0.85, 11.5, effectiveDropRate, true);
        GlassDrops dropsB;
        dropsB.grad = vec2(0.0);
        dropsB.alpha = 0.0;
        dropsB.spec = 0.0;
        dropsB.shade = 0.0;
        if (effectiveDropRate > 0.25) {
            dropsB = aestheticGlassDrops(aspectUv + vec2(0.41, 0.23), uTime * 1.08, 17.5, effectiveDropRate * 0.78, false);
        }

        float dropAlpha = clamp(dropsA.alpha + dropsB.alpha * 0.72, 0.0, 1.0);
        float dropShade = clamp(dropsA.shade + dropsB.shade * 0.65, 0.0, 0.42);

        if (dropShade > 0.002) {
            composed *= (1.0 - dropShade * (1.0 - dropAlpha * 0.45));
        }

        if (dropAlpha > 0.002) {
            vec2 refractOffset = (dropsA.grad + dropsB.grad * 0.65) * 0.016 * dropRefract * uDropletsStrength;
            vec3 refractedSample;

            if (uHasWallpaper > 0.5) {
                highp vec2 refractedUv = computeCoverUv(vUv + refractOffset);
                vec3 texSample = textureLod(uWallpaperTex, refractedUv, 0.0).rgb;
                vec3 refractedBg = texSample * moodTint * (1.0 - dimFactor * 0.45);
                vec3 refractedFg = texSample * mix(vec3(1.0), moodTint, 0.60);
                refractedSample = (hasDepth > 0.5)
                    ? mix(refractedBg, refractedFg, subjectMask)
                    : refractedBg;
            } else {
                highp vec2 refractedUv = computeCoverUv(vUv + refractOffset);
                refractedSample = defaultBackdrop(refractedUv) * moodTint * (1.0 - dimFactor * 0.45);
            }

            // Keep droplets harmonious with overhead clouds / atmospheric mist
            refractedSample = mix(refractedSample, composed, 0.18);

            float specLight = clamp(dropsA.spec + dropsB.spec * 0.68, 0.0, 1.0);
            vec3 dropSpecCol = mix(vec3(0.76, 0.84, 1.00), vec3(0.95, 0.98, 1.00), uIsDaylight);
            float dropSpecGain = mix(0.42, 0.58, uIsDaylight);

            vec3 beadColor = refractedSample * (1.0 - dropShade * 0.55) + dropSpecCol * specLight * dropSpecGain;
            composed = mix(composed, beadColor, dropAlpha * 0.92);
        }
    }

    // Foreground close tapered rain streaks
    float nearSlant = mix(0.06, 0.17, rainLevel) * windNorm;
    float nearRainA = aestheticRainStreaks(aspectUv + vec2(0.31, 0.17), uTime * 1.15, 28.0, streakSpeed, nearSlant, streakDensity);
    float nearRainB = aestheticRainStreaks(aspectUv + vec2(0.73, 0.49), uTime * 1.32, 19.0, streakSpeed * 1.18, nearSlant * 1.08, streakDensity * 0.65);
    float nearCombined = clamp(nearRainA * 0.75 + nearRainB * 0.55, 0.0, 1.0);
    vec3 nearRainCol = mix(vec3(0.56, 0.66, 0.86), vec3(0.82, 0.90, 1.00), uIsDaylight);
    float nearRainGain = mix(0.76, 1.00, uIsDaylight);
    composed += nearRainCol * nearCombined * streakAlpha * nearRainGain * uIntensity;

    // Subtle atmospheric rain mist near bottom horizon on rain & heavy rain
    if (rainLevel > 0.45 && vUv.y < 0.28) {
        float spray = smoothstep(0.28, 0.0, float(vUv.y)) * (rainLevel - 0.35) * 0.18 * uIntensity;
        vec3 sprayCol = mix(vec3(0.24, 0.30, 0.42), vec3(0.68, 0.75, 0.85), uIsDaylight);
        composed = mix(composed, sprayCol, clamp(spray, 0.0, 0.20));
    }
#endif

#ifdef WEATHER_SNOW
    // Foreground bokeh snowflakes
    float nearSnow = snowLayer(aspectUv + vec2(1.4, 0.8), uTime, 7.5, 0.88, 0.12);
    vec3 nearSnowCol = mix(vec3(0.76, 0.84, 0.98), vec3(0.96, 0.98, 1.00), uIsDaylight);
    float nearSnowAlpha = mix(0.42, 0.52, uIsDaylight);
    composed += nearSnowCol * nearSnow * nearSnowAlpha * uIntensity;
#endif

#ifdef WEATHER_LIGHTNING
    // Gentle screen-edge flash on thunderstorm
    if (flash > 0.01) {
        composed += vec3(0.85, 0.90, 1.0) * flash * 0.16;
    }
#endif

    // Smooth fade out to the untouched selected wallpaper once the active duration expires
    if (uEffectAlpha < 0.999) {
        composed = mix(rawWallpaper, composed, uEffectAlpha);
    }

    // Subject mask inspection highlight (when toggled in Studio)
    if (uHighlightMask > 0.5 && hasDepth > 0.5) {
        float edge = clamp(subjectMask * (1.0 - subjectMask) * 4.0, 0.0, 1.0);
        vec3 maskTint = vec3(0.45, 0.78, 1.0);
        composed = mix(composed, maskTint, subjectMask * 0.24);
        composed += vec3(0.65, 0.92, 1.0) * edge * 0.75;
    }

    fragColor = vec4(clamp(composed, 0.0, 1.0), 1.0);
}
