package com.tulip.app.util

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.compose.runtime.FloatState
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.BreakdownConfig
import com.tulip.app.data.model.BreakdownRenderMode
import com.tulip.app.data.model.FilterRegistry
import com.tulip.app.data.model.NeuralLineArtControls
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.TraceColorMath

/**
 * AGSL (Android Graphics Shading Language) runtime shaders for Tulip.
 * Maintained for the Breakdown engine.
 */
object Shaders {
    private const val TAG = "TulipShader"

    private var cachedBreakdownShader: Any? = null
    private val cachedEffectShaders: MutableMap<String, Any> = mutableMapOf()
    private val boundGuideByEffectFilter: MutableMap<String, Any?> = mutableMapOf()
    private var cachedGuideBitmap: Bitmap? = null
    private var cachedGuideShader: BitmapShader? = null
    private var dummyGuideShader: BitmapShader? = null
    private val noGuideSentinel = Any()

    private var cachedNeuralEffectShader: Any? = null
    private var boundNeuralContourKey: Any? = null
    private var cachedNeuralContourBitmap: Bitmap? = null
    private var cachedNeuralContourShader: BitmapShader? = null

    private fun getDummyGuideShader(): BitmapShader {
        return dummyGuideShader ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, android.graphics.Color.WHITE)
        }.let { bmp ->
            BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                dummyGuideShader = it
            }
        }
    }

    /**
     * Complete AGSL Breakdown Shader for Tulip.
     * Takes:
     * - uOriginalImage: source reference image
     * - uSmoothedLum: precomputed smoothed luminance bitmap (hardware linear filtering)
     * - uImageRect: (left, top, width, height) of image inside container
     * - uLumSize: (lumW, lumH)
     * - uSteps: float N (2..10)
     * - uExposureEV: float delta EV (-2.0..2.0)
     * - uCutout: float (0.0 for OFF / cumulative, 1.0 for ON / exclusive)
     * - uActiveStep: float k (1..N)
     * - uMode: float (0: STEP, 1: COMBINED, 2: FULL_GRAYSCALE, 3: ORIGINAL_COLOR)
     * - uColor: vec3 chosen mask color
     * - uAlpha: float overlay opacity
     */
    const val BREAKDOWN_SHADER_SRC = """
        uniform shader uOriginalImage;
        uniform shader uSmoothedLum;
        uniform float4 uImageRect;
        uniform float2 uLumSize;
        uniform float uSteps;
        uniform float uExposureEV;
        uniform float uCutout;
        uniform float uActiveStep;
        uniform float uMode;
        uniform vec3 uColor;
        uniform float uAlpha;

        half4 main(float2 fragCoord) {
            // 1. Check if fragCoord is within image bounds
            float2 uv = (fragCoord - uImageRect.xy) / uImageRect.zw;
            if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                return half4(0.0);
            }

            // 2. Sample original image at fragCoord
            half4 srcColor = uOriginalImage.eval(fragCoord);
            if (srcColor.a < 0.001) {
                return half4(0.0);
            }

            float srcAlpha = srcColor.a;
            vec3 origRgb = srcColor.rgb / max(srcAlpha, 0.001);

            // 3. Transparent PNG rule: pixels with source alpha < 0.5 are excluded from every mask
            if (srcAlpha < 0.5) {
                return half4(0.0);
            }

            // 4. Sample smoothed luminance with hardware linear filtering
            float2 lumCoord = uv * uLumSize;
            half4 lumSample = uSmoothedLum.eval(lumCoord);
            float Y = lumSample.r;

            // 5. Exposure applied in shader after smoothing as clip(Y * 2^EV, 0, 1)
            float Y_exp = clamp(Y * exp2(uExposureEV), 0.0, 1.0);

            // 6. Tonal Bins: q = min(N, floor(Y_exp * (N + 1)))
            // Bin q = N is blank paper and is NEVER part of any mask!
            float N = uSteps;
            float q = min(N, floor(Y_exp * (N + 1.0)));

            // 7. Render Modes
            // MODE 0: STEP
            if (uMode < 0.5) {
                // Bin q = N is blank paper, never drawn in any step mask
                if (q >= N - 0.01) {
                    return half4(0.0);
                }

                bool inMask = false;
                if (uCutout < 0.5) {
                    // Cutout OFF: cumulative / overlapping (Light to Dark)
                    // Step k is active where q <= N - k
                    inMask = (q <= (N - uActiveStep + 0.01));
                } else {
                    // Cutout ON: exclusive / non-overlapping (Dark to Light)
                    // Step k is active where q == k - 1
                    inMask = (abs(q - (uActiveStep - 1.0)) < 0.5);
                }

                if (inMask) {
                    // Active mask pixel: chosen color with overlay alpha
                    return half4(uColor * uAlpha, uAlpha);
                } else {
                    // Non-mask pixel: fully transparent (camera and paper visible)
                    return half4(0.0);
                }
            }

            // MODE 1: COMBINED (grayscale posterized)
            if (uMode < 1.5) {
                float v = q / N;
                float outAlpha = uAlpha * srcAlpha;
                return half4(vec3(v) * outAlpha, outAlpha);
            }

            // MODE 2: FULL_GRAYSCALE (smooth un-posterized grayscale of ORIGINAL luminance)
            if (uMode < 2.5) {
                float origLum = dot(origRgb, vec3(0.2126, 0.7152, 0.0722));
                float outAlpha = uAlpha * srcAlpha;
                return half4(vec3(origLum) * outAlpha, outAlpha);
            }

            // MODE 3: ORIGINAL_COLOR (original reference color)
            float outAlpha = uAlpha * srcAlpha;
            return half4(origRgb * outAlpha, outAlpha);
        }
    """

    /**
     * Creates a RenderEffect for Breakdown mode using the single GPU AGSL shader.
     */
    fun createBreakdownRenderEffect(
        smoothedBitmap: Bitmap?,
        config: BreakdownConfig,
        activeStep: Int,
        mode: BreakdownRenderMode,
        imageRect: RectF,
        alpha: Float = 1.0f
    ): RenderEffect? = createBreakdownRenderEffect(
        smoothedBitmap = smoothedBitmap,
        config = config,
        activeStep = activeStep.toFloat(),
        mode = mode,
        imageRect = imageRect,
        alpha = alpha
    )

    /**
     * Creates a RenderEffect for Breakdown mode using the single GPU AGSL shader with continuous step float.
     */
    fun createBreakdownRenderEffect(
        smoothedBitmap: Bitmap?,
        config: BreakdownConfig,
        activeStep: Float,
        mode: BreakdownRenderMode,
        imageRect: RectF,
        alpha: Float = 1.0f
    ): RenderEffect? {
        if (smoothedBitmap == null || imageRect.width() <= 0f || imageRect.height() <= 0f) return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val runtimeShader = (cachedBreakdownShader as? RuntimeShader) ?: RuntimeShader(BREAKDOWN_SHADER_SRC).also { cachedBreakdownShader = it }

                val lumShader = BitmapShader(smoothedBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                runtimeShader.setInputShader("uSmoothedLum", lumShader)

                runtimeShader.setFloatUniform("uImageRect", imageRect.left, imageRect.top, imageRect.width(), imageRect.height())
                runtimeShader.setFloatUniform("uLumSize", smoothedBitmap.width.toFloat(), smoothedBitmap.height.toFloat())
                runtimeShader.setFloatUniform("uSteps", config.steps.toFloat())
                runtimeShader.setFloatUniform("uExposureEV", config.exposure)
                runtimeShader.setFloatUniform("uCutout", if (config.cutOut) 1.0f else 0.0f)
                runtimeShader.setFloatUniform("uActiveStep", activeStep)

                val modeVal = when (mode) {
                    BreakdownRenderMode.STEP -> 0.0f
                    BreakdownRenderMode.COMBINED -> 1.0f
                    BreakdownRenderMode.FULL_GRAYSCALE -> 2.0f
                    BreakdownRenderMode.ORIGINAL_COLOR -> 3.0f
                }
                runtimeShader.setFloatUniform("uMode", modeVal)

                val c = config.currentColor
                runtimeShader.setFloatUniform("uColor", c.red, c.green, c.blue)
                runtimeShader.setFloatUniform("uAlpha", alpha.coerceIn(0.0f, 1.0f))

                RenderEffect.createRuntimeShaderEffect(runtimeShader, "uOriginalImage")
            } else {
                null
            }
        } catch (e: Throwable) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "Failed to compile breakdown shader", e)
            }
            null
        }
    }

    /**
     * Creates a RenderEffect for the Breakdown Setup Screen live quantization preview.
     */
    fun createBreakdownPreviewRenderEffect(
        smoothedBitmap: Bitmap?,
        config: BreakdownConfig,
        imageRect: RectF
    ): RenderEffect? {
        return createBreakdownRenderEffect(
            smoothedBitmap = smoothedBitmap,
            config = config,
            activeStep = 1,
            mode = BreakdownRenderMode.COMBINED,
            imageRect = imageRect,
            alpha = 1.0f
        )
    }

    /**
     * Complete AGSL Sketch Shader (v2.3) for Tulip.
     * Hybrid ETF Guide Map + zero-DC 5x5 oriented FDoG contours + non-periodic graphite tooth & strand relief.
     */
    const val SKETCH_SHADER_SRC = """
        uniform shader image;
        uniform shader uGuideMap;
        uniform float2 uResolution;
        uniform float2 uGuideResolution;
        uniform float uIntensity;
        uniform float uThickness;
        uniform float uDetail;
        uniform float uDarkness;
        uniform float uShading;
        uniform float uSmoothness;

        float hash21(float2 p) {
            float2 q = fract(p * float2(0.1031, 0.1030));
            q += dot(q, q.yx + 33.33);
            return fract((q.x + q.y) * q.x);
        }

        float valueNoise(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            float2 u = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + float2(1.0, 0.0));
            float c = hash21(i + float2(0.0, 1.0));
            float d = hash21(i + float2(1.0, 1.0));
            return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
        }

        float sampleSafeLum(float2 coord, float2 maxCoord, float fallbackLum) {
            float2 c = clamp(coord, float2(0.5), maxCoord);
            half4 s = image.eval(c);
            if (s.a < 0.5) {
                return fallbackLum;
            }
            vec3 rgb = vec3(s.rgb) / max(float(s.a), 0.001);
            return dot(rgb, vec3(0.2126, 0.7152, 0.0722));
        }

        half4 main(float2 fragCoord) {
            half4 orig = image.eval(fragCoord);
            if (orig.a < 0.001) {
                return half4(0.0);
            }
            float origAlpha = float(orig.a);
            vec3 origRgb = vec3(orig.rgb) / max(origAlpha, 0.001);

            if (uGuideResolution.x < 2.0 || uGuideResolution.y < 2.0) {
                return half4(origRgb * origAlpha, origAlpha);
            }

            float2 uv = clamp(fragCoord / max(uResolution, float2(1.0)), float2(0.0), float2(1.0));
            float2 maxGuide = max(uGuideResolution - float2(0.5), float2(0.5));
            float2 guideCoord = clamp(uv * uGuideResolution, float2(0.5), maxGuide);

            half4 g = uGuideMap.eval(guideCoord);
            float baseLum = float(g.r);
            float2 dbl = float2(float(g.g), float(g.b)) * 2.0 - 1.0;
            float coherence = clamp(length(dbl), 0.0, 1.0);
            float2 dir = (coherence > 0.02) ? normalize(dbl) : float2(1.0, 0.0);

            float halfCos = sqrt(max(0.5 * (1.0 + dir.x), 0.0));
            float halfSin = (dir.y >= 0.0 ? 1.0 : -1.0) * sqrt(max(0.5 * (1.0 - dir.x), 0.0));
            float2 tangent = float2(halfCos, halfSin);
            float2 normal = float2(-tangent.y, tangent.x);

            float longGuide = max(uGuideResolution.x, uGuideResolution.y);
            float guideUnit = max(longGuide / 1024.0, 0.25);

            float thickNorm = clamp((uThickness - 1.0) / 99.0, 0.0, 1.0);
            float detailNorm = clamp((uDetail - 1.0) / 99.0, 0.0, 1.0);
            float darkNorm = clamp((uDarkness - 1.0) / 99.0, 0.0, 1.0);
            float shadeNorm = clamp(uShading / 100.0, 0.0, 1.0);
            float smoothNorm = clamp(uSmoothness / 100.0, 0.0, 1.0);

            float sigmaC = mix(0.55, 2.40, thickNorm) * guideUnit;
            float sigmaS = 1.65 * sigmaC;
            float invTwoSigmaC2 = 1.0 / max(2.0 * sigmaC * sigmaC, 0.0001);
            float invTwoSigmaS2 = 1.0 / max(2.0 * sigmaS * sigmaS, 0.0001);
            float nStepLen = sigmaS * 0.85;
            float tangStepLen = mix(0.55, 2.10, smoothNorm) * (0.25 + 0.75 * coherence) * guideUnit;

            float sumGc = 0.0;
            float wSumC = 0.0;
            float sumGs = 0.0;
            float wSumS = 0.0;
            float sumPos = 0.0;
            float wPos = 0.0;
            float sumNeg = 0.0;
            float wNeg = 0.0;

            for (int j = -2; j <= 2; j++) {
                float wT = (j == 0) ? 0.36 : ((j == -1 || j == 1) ? 0.22 : 0.10);
                float2 tangOff = float(j) * tangStepLen * tangent;
                for (int i = -2; i <= 2; i++) {
                    float nDist = float(i) * nStepLen;
                    float d2 = nDist * nDist;
                    float wC = wT * exp(-d2 * invTwoSigmaC2);
                    float wS = wT * exp(-d2 * invTwoSigmaS2);
                    float2 sampleCoord = clamp(guideCoord + tangOff + nDist * normal, float2(0.5), maxGuide);
                    float sampleY = float(uGuideMap.eval(sampleCoord).r);
                    sumGc += wC * sampleY;
                    wSumC += wC;
                    sumGs += wS * sampleY;
                    wSumS += wS;
                    if (i > 0) {
                        sumPos += wS * sampleY;
                        wPos += wS;
                    } else if (i < 0) {
                        sumNeg += wS * sampleY;
                        wNeg += wS;
                    }
                }
            }

            float G_c = sumGc / max(wSumC, 0.00001);
            float G_s = sumGs / max(wSumS, 0.00001);
            float posMean = sumPos / max(wPos, 0.00001);
            float negMean = sumNeg / max(wNeg, 0.00001);
            float localMean = 0.5 * (posMean + negMean);
            float normalGrad = abs(posMean - negMean);
            float relDog = (G_c - G_s) / (0.28 + 0.72 * clamp(G_s, 0.0, 1.0));

            float rawCenterLum = dot(origRgb, vec3(0.2126, 0.7152, 0.0722));
            float longEdge = max(uResolution.x, uResolution.y);
            float mRad = max(longEdge / 1024.0, 0.25) * 1.1;
            float2 maxImg = max(uResolution - float2(0.5), float2(0.5));
            float avgNeighborLum = 0.5 * (
                sampleSafeLum(fragCoord + mRad * normal, maxImg, rawCenterLum) +
                sampleSafeLum(fragCoord - mRad * normal, maxImg, rawCenterLum)
            );
            float invSmooth = 1.0 - smoothNorm;
            float coherenceGate = smoothstep(0.10, 0.50, coherence);
            float microNoiseFloor = 0.006 + 0.014 * smoothNorm;
            float microEdge = max(0.0, avgNeighborLum - rawCenterLum - microNoiseFloor) * coherenceGate;

            float D = relDog * mix(1.15, 2.90, detailNorm) -
                microEdge * (invSmooth * invSmooth) * mix(0.10, 0.48, detailNorm);
            float epsFlat = mix(-0.020, -0.006, detailNorm);
            float epsCoherent = mix(-0.006, -0.0008, detailNorm);
            float eps = mix(epsFlat, epsCoherent, coherence);
            float phi = mix(7.0, 29.0, darkNorm);

            float e = clamp(phi * (D - eps), -12.0, 0.0);
            float fdogEdgePaper = (D >= eps) ? 1.0 : clamp(2.0 / (1.0 + exp(-2.0 * e)), 0.0, 1.0);
            float isDarkSide = smoothstep(-0.004, 0.012, localMean - G_c);
            float softStepRaw = normalGrad / (0.35 + 0.65 * clamp(localMean, 0.0, 1.0));
            float softStepThresh = mix(0.065, 0.025, detailNorm);
            float softStep = max(0.0, softStepRaw - softStepThresh) *
                smoothstep(0.18, 0.55, coherence) * isDarkSide;
            float softEdgePaper = clamp(
                1.0 - softStep * mix(1.4, 3.2, detailNorm) * mix(0.55, 1.0, darkNorm),
                0.28,
                1.0
            );
            float edgePaper = min(fdogEdgePaper, softEdgePaper);

            float rawShadow = 1.0 - smoothstep(0.0, 0.30, baseLum);
            float shadowCurve = (rawShadow > 0.0001) ? pow(rawShadow, 1.45) : 0.0;

            float2 p = uv * uGuideResolution / guideUnit;
            float nFine = valueNoise(p * 0.42);
            float nBroad = valueNoise(p * 0.11 + float2(17.3, 9.1));
            float graphiteTooth = mix(0.86, 1.12, 0.65 * nFine + 0.35 * nBroad);

            float relReliefDelta = (G_s - baseLum) / max(G_s, 0.06);
            float strandRelief = clamp(0.92 + 0.55 * clamp(relReliefDelta, -0.55, 0.65), 0.62, 1.24);
            float shadowDepth = clamp(shadowCurve * strandRelief * graphiteTooth, 0.0, 1.0);
            float shadowFloor = mix(0.56, 0.36, darkNorm);
            float shadingPaper = 1.0 - shadeNorm * shadowDepth * (1.0 - shadowFloor);

            float combinedPaper = edgePaper * shadingPaper;
            vec3 graphiteRgb = mix(vec3(0.14, 0.14, 0.16), vec3(0.06, 0.06, 0.08), darkNorm);
            vec3 sketchRgb = mix(graphiteRgb, vec3(1.0), combinedPaper);

            vec3 finalRgb = mix(origRgb, sketchRgb, clamp(uIntensity, 0.0, 1.0));
            return half4(finalRgb * origAlpha, origAlpha);
        }
    """

    /**
     * Complete AGSL Trace Shader (Filter #2) for Tulip.
     * Transparent colored line overlay using the shared 1024 px ETF guide map,
     * zero-DC 5x5 oriented FDoG contours, coherent 2-tap micro-edge detail, and
     * straight-to-premultiplied RGBA linear Intensity mixing.
     */
    const val TRACE_SHADER_SRC = """
        uniform shader image;
        uniform shader uGuideMap;
        uniform float2 uResolution;
        uniform float2 uGuideResolution;
        uniform float uIntensity;
        uniform float3 uInkColor;
        uniform float uThickness;
        uniform float uDetail;
        uniform float uSmoothness;

        float sampleSafeLum(float2 coord, float2 maxCoord, float fallbackLum) {
            float2 c = clamp(coord, float2(0.5), maxCoord);
            half4 s = image.eval(c);
            if (s.a < 0.5) {
                return fallbackLum;
            }
            vec3 rgb = vec3(s.rgb) / max(float(s.a), 0.001);
            return dot(rgb, vec3(0.2126, 0.7152, 0.0722));
        }

        half4 main(float2 fragCoord) {
            half4 orig = image.eval(fragCoord);
            if (orig.a < 0.001) {
                return half4(0.0);
            }
            float origAlpha = float(orig.a);
            vec3 origRgb = vec3(orig.rgb) / max(origAlpha, 0.001);
            float4 origPremul = float4(origRgb * origAlpha, origAlpha);

            if (uGuideResolution.x < 2.0 || uGuideResolution.y < 2.0) {
                return half4(origPremul);
            }

            float2 uv = clamp(fragCoord / max(uResolution, float2(1.0)), float2(0.0), float2(1.0));
            float2 maxGuide = max(uGuideResolution - float2(0.5), float2(0.5));
            float2 guideCoord = clamp(uv * uGuideResolution, float2(0.5), maxGuide);

            half4 g = uGuideMap.eval(guideCoord);
            float2 dbl = float2(float(g.g), float(g.b)) * 2.0 - 1.0;
            float coherence = clamp(length(dbl), 0.0, 1.0);
            float2 dir = (coherence > 0.02) ? normalize(dbl) : float2(1.0, 0.0);

            float halfCos = sqrt(max(0.5 * (1.0 + dir.x), 0.0));
            float halfSin = (dir.y >= 0.0 ? 1.0 : -1.0) * sqrt(max(0.5 * (1.0 - dir.x), 0.0));
            float2 tangent = float2(halfCos, halfSin);
            float2 normal = float2(-tangent.y, tangent.x);

            float longGuide = max(uGuideResolution.x, uGuideResolution.y);
            float guideUnit = max(longGuide / 1024.0, 0.25);

            float thickNorm = clamp((uThickness - 1.0) / 99.0, 0.0, 1.0);
            float detailNorm = clamp((uDetail - 1.0) / 99.0, 0.0, 1.0);
            float smoothNorm = clamp(uSmoothness / 100.0, 0.0, 1.0);

            float sigmaC = mix(0.55, 2.40, thickNorm) * guideUnit;
            float sigmaS = 1.65 * sigmaC;
            float invTwoSigmaC2 = 1.0 / max(2.0 * sigmaC * sigmaC, 0.0001);
            float invTwoSigmaS2 = 1.0 / max(2.0 * sigmaS * sigmaS, 0.0001);
            float nStepLen = sigmaS * 0.85;
            float tangStepLen = mix(0.55, 2.10, smoothNorm) * (0.25 + 0.75 * coherence) * guideUnit;

            float sumGc = 0.0;
            float wSumC = 0.0;
            float sumGs = 0.0;
            float wSumS = 0.0;
            float sumPos = 0.0;
            float wPos = 0.0;
            float sumNeg = 0.0;
            float wNeg = 0.0;

            for (int j = -2; j <= 2; j++) {
                float wT = (j == 0) ? 0.36 : ((j == -1 || j == 1) ? 0.22 : 0.10);
                float2 tangOff = float(j) * tangStepLen * tangent;
                for (int i = -2; i <= 2; i++) {
                    float nDist = float(i) * nStepLen;
                    float d2 = nDist * nDist;
                    float wC = wT * exp(-d2 * invTwoSigmaC2);
                    float wS = wT * exp(-d2 * invTwoSigmaS2);
                    float2 sampleCoord = clamp(guideCoord + tangOff + nDist * normal, float2(0.5), maxGuide);
                    float sampleY = float(uGuideMap.eval(sampleCoord).r);
                    sumGc += wC * sampleY;
                    wSumC += wC;
                    sumGs += wS * sampleY;
                    wSumS += wS;
                    if (i > 0) {
                        sumPos += wS * sampleY;
                        wPos += wS;
                    } else if (i < 0) {
                        sumNeg += wS * sampleY;
                        wNeg += wS;
                    }
                }
            }

            float G_c = sumGc / max(wSumC, 0.00001);
            float G_s = sumGs / max(wSumS, 0.00001);
            float posMean = sumPos / max(wPos, 0.00001);
            float negMean = sumNeg / max(wNeg, 0.00001);
            float localMean = 0.5 * (posMean + negMean);
            float normalGrad = abs(posMean - negMean);
            float relDog = (G_c - G_s) / (0.28 + 0.72 * clamp(G_s, 0.0, 1.0));

            float rawCenterLum = dot(origRgb, vec3(0.2126, 0.7152, 0.0722));
            float longEdge = max(uResolution.x, uResolution.y);
            float mRad = max(longEdge / 1024.0, 0.25) * 1.1;
            float2 maxImg = max(uResolution - float2(0.5), float2(0.5));
            float avgNeighborLum = 0.5 * (
                sampleSafeLum(fragCoord + mRad * normal, maxImg, rawCenterLum) +
                sampleSafeLum(fragCoord - mRad * normal, maxImg, rawCenterLum)
            );
            float invSmooth = 1.0 - smoothNorm;
            float coherenceGate = smoothstep(0.18, 0.58, coherence);
            float microNoiseFloor = 0.010 + 0.016 * smoothNorm;
            float microEdge = max(0.0, avgNeighborLum - rawCenterLum - microNoiseFloor) * coherenceGate;

            float D = relDog * mix(1.15, 2.90, detailNorm) -
                microEdge * (invSmooth * invSmooth) * mix(0.10, 0.48, detailNorm);
            float epsFlat = mix(-0.020, -0.006, detailNorm);
            float epsCoherent = mix(-0.006, -0.0008, detailNorm);
            float eps = mix(epsFlat, epsCoherent, coherence);
            float phi = 28.0;

            float e = clamp(phi * (D - eps), -12.0, 0.0);
            float fdogEdgePaper = (D >= eps) ? 1.0 : clamp(2.0 / (1.0 + exp(-2.0 * e)), 0.0, 1.0);
            float isDarkSide = smoothstep(-0.004, 0.012, localMean - G_c);
            float softStepRaw = normalGrad / (0.35 + 0.65 * clamp(localMean, 0.0, 1.0));
            float softStepThresh = mix(0.075, 0.032, detailNorm);
            float softStep = max(0.0, softStepRaw - softStepThresh) *
                smoothstep(0.28, 0.65, coherence) * isDarkSide;
            float softEdgePaper = clamp(
                1.0 - softStep * mix(1.4, 3.2, detailNorm) * 0.90,
                0.22,
                1.0
            );
            float edgePaper = min(fdogEdgePaper, softEdgePaper);
            float rawCoverage = clamp(1.0 - edgePaper, 0.0, 1.0);
            float lineCoverage = smoothstep(0.08, 0.78, rawCoverage);
            float traceAlpha = clamp(lineCoverage * origAlpha, 0.0, 1.0);
            float4 tracePremul = float4(uInkColor * traceAlpha, traceAlpha);

            return half4(mix(origPremul, tracePremul, clamp(uIntensity, 0.0, 1.0)));
        }
    """

    const val GRAYSCALE_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uContrast;
        uniform float uBrightness;
        uniform float uHighlights;
        uniform float uShadows;
        uniform float uChannelBalance;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 rgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            // Channel balance: 0 = Rec.709, -100 = cool/blue-heavy, +100 = warm/red-heavy
            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float3 coolW  = float3(0.0800, 0.4200, 0.5000);
            float3 warmW  = float3(0.5800, 0.3600, 0.0600);
            float bal = clamp(uChannelBalance / 100.0, -1.0, 1.0);
            float3 weights = (bal >= 0.0)
                ? mix(rec709, warmW, bal)
                : mix(rec709, coolW, -bal);

            float luma = clamp(dot(rgb, weights), 0.0, 1.0);

            // Shadows (-100..+100): smooth tonal roll-off on lower range (luma < 0.5)
            float sh = clamp(uShadows / 100.0, -1.0, 1.0);
            float shadowMask = smoothstep(0.55, 0.0, luma);
            if (sh >= 0.0) {
                luma += sh * 0.34 * shadowMask * (1.0 - luma) * smoothstep(0.0, 0.12, luma + 0.03);
            } else {
                luma += sh * 0.34 * shadowMask * luma;
            }
            luma = clamp(luma, 0.0, 1.0);

            // Highlights (-100..+100): smooth tonal roll-off on upper range (luma > 0.5)
            float hi = clamp(uHighlights / 100.0, -1.0, 1.0);
            float highMask = smoothstep(0.45, 1.0, luma);
            if (hi >= 0.0) {
                luma += hi * 0.34 * highMask * (1.0 - luma) * luma * 2.0;
            } else {
                luma += hi * 0.34 * highMask * luma;
            }
            luma = clamp(luma, 0.0, 1.0);

            // Brightness (-100..+100): midtone/exposure lift preserving pure black
            float br = clamp(uBrightness / 100.0, -1.0, 1.0);
            if (br >= 0.0) {
                luma += br * 0.36 * (luma * (1.0 - luma) * 2.1 + 0.18 * luma);
            } else {
                luma += br * 0.36 * luma * (1.0 - 0.25 * luma);
            }
            luma = clamp(luma, 0.0, 1.0);

            // Contrast (-100..+100): smooth S-curve around mid-gray (0.5) without harsh clipping
            float co = clamp(uContrast / 100.0, -1.0, 1.0);
            if (co >= 0.0) {
                float s1 = luma * luma * (3.0 - 2.0 * luma);
                float s2 = s1 * s1 * (3.0 - 2.0 * s1);
                float target = mix(s1, s2, co * 0.55);
                luma = mix(luma, target, co);
            } else {
                luma = mix(luma, 0.5, (-co) * 0.58);
            }
            luma = clamp(luma, 0.0, 1.0);

            float3 outRgb = mix(rgb, float3(luma), clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val VALUE_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uLevels;
        uniform float uSmoothness;
        uniform float uContrast;
        uniform float uBrightness;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float longEdge = max(max(uResolution.x, uResolution.y), 1.0);
            float stepPx = longEdge * clamp(uSmoothness / 100.0, 0.0, 1.0) * 0.006;

            float luma = 0.0;
            if (stepPx > 0.25) {
                float wSum = 0.0;
                float lSum = 0.0;
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        float fx = float(dx);
                        float fy = float(dy);
                        float r2 = fx * fx + fy * fy;
                        float w = exp(-0.22 * r2);
                        float4 s = image.eval(fragCoord + float2(fx, fy) * stepPx);
                        float sa = max(clamp(s.a, 0.0, 1.0), 0.0001);
                        float3 srgb = clamp(s.rgb / sa, 0.0, 1.0);
                        lSum += dot(srgb, rec709) * w;
                        wSum += w;
                    }
                }
                luma = clamp(lSum / max(wSum, 0.0001), 0.0, 1.0);
            } else {
                luma = clamp(dot(origRgb, rec709), 0.0, 1.0);
            }

            float br = clamp(uBrightness / 100.0, -1.0, 1.0);
            if (br >= 0.0) {
                luma += br * 0.36 * (luma * (1.0 - luma) * 2.1 + 0.18 * luma);
            } else {
                luma += br * 0.36 * luma * (1.0 - 0.25 * luma);
            }
            luma = clamp(luma, 0.0, 1.0);

            float co = clamp(uContrast / 100.0, -1.0, 1.0);
            if (co >= 0.0) {
                float s1 = luma * luma * (3.0 - 2.0 * luma);
                luma = mix(luma, s1, co * 0.9);
            } else {
                luma = mix(luma, 0.5, (-co) * 0.58);
            }
            luma = clamp(luma, 0.0, 1.0);

            float levels = clamp(floor(uLevels + 0.5), 2.0, 10.0);
            float q = floor(luma * (levels - 0.001)) / (levels - 1.0);

            float3 outRgb = mix(origRgb, float3(q), clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val NOTAN_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uThreshold;
        uniform float uMidtone;
        uniform float uPreBlur;
        uniform float uSoftness;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float longEdge = max(max(uResolution.x, uResolution.y), 1.0);
            float stepPx = longEdge * clamp(uPreBlur / 100.0, 0.0, 1.0) * 0.0075;

            float luma = 0.0;
            if (stepPx > 0.25) {
                float wSum = 0.0;
                float lSum = 0.0;
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        float fx = float(dx);
                        float fy = float(dy);
                        float r2 = fx * fx + fy * fy;
                        float w = exp(-0.22 * r2);
                        float4 s = image.eval(fragCoord + float2(fx, fy) * stepPx);
                        float sa = max(clamp(s.a, 0.0, 1.0), 0.0001);
                        float3 srgb = clamp(s.rgb / sa, 0.0, 1.0);
                        lSum += dot(srgb, rec709) * w;
                        wSum += w;
                    }
                }
                luma = clamp(lSum / max(wSum, 0.0001), 0.0, 1.0);
            } else {
                luma = clamp(dot(origRgb, rec709), 0.0, 1.0);
            }

            float thr = clamp(uThreshold / 100.0, 0.0, 1.0);
            float soft = max(0.002, clamp(uSoftness / 100.0, 0.0, 1.0) * 0.14);
            float mid = clamp(uMidtone / 100.0, 0.0, 1.0);

            float notan = 0.0;
            if (mid <= 0.005) {
                notan = smoothstep(thr - soft, thr + soft, luma);
            } else {
                float halfBand = mid * 0.28;
                float lowT = clamp(thr - halfBand, 0.0, 1.0);
                float highT = clamp(thr + halfBand, 0.0, 1.0);
                float s1 = smoothstep(lowT - soft, lowT + soft, luma);
                float s2 = smoothstep(highT - soft, highT + soft, luma);
                notan = 0.5 * s1 + 0.5 * s2;
            }

            float3 outRgb = mix(origRgb, float3(notan), clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val SQUINT_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uBlur;
        uniform float uContrast;
        uniform float uDesaturate;
        uniform float uBrightness;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float longEdge = max(max(uResolution.x, uResolution.y), 1.0);
            float stepPx = longEdge * clamp(uBlur / 100.0, 0.0, 1.0) * 0.0035;

            float3 blurRgb = origRgb;
            if (stepPx > 0.2) {
                float wSum = 0.0;
                float3 cSum = float3(0.0);
                for (int dy = -3; dy <= 3; dy++) {
                    for (int dx = -3; dx <= 3; dx++) {
                        float fx = float(dx);
                        float fy = float(dy);
                        float r2 = fx * fx + fy * fy;
                        float w = exp(-0.11 * r2);
                        float4 s = image.eval(fragCoord + float2(fx, fy) * stepPx);
                        float sa = max(clamp(s.a, 0.0, 1.0), 0.0001);
                        float3 srgb = clamp(s.rgb / sa, 0.0, 1.0);
                        cSum += srgb * w;
                        wSum += w;
                    }
                }
                blurRgb = clamp(cSum / max(wSum, 0.0001), 0.0, 1.0);
            }

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float gray = dot(blurRgb, rec709);
            float3 workRgb = mix(blurRgb, float3(gray), clamp(uDesaturate / 100.0, 0.0, 1.0));

            float br = clamp(uBrightness / 100.0, -1.0, 1.0);
            if (br >= 0.0) {
                workRgb += br * 0.36 * (workRgb * (1.0 - workRgb) * 2.1 + 0.18 * workRgb);
            } else {
                workRgb += br * 0.36 * workRgb * (1.0 - 0.25 * workRgb);
            }
            workRgb = clamp(workRgb, 0.0, 1.0);

            float co = clamp(uContrast / 100.0, -1.0, 1.0);
            if (co >= 0.0) {
                float3 s1 = workRgb * workRgb * (3.0 - 2.0 * workRgb);
                workRgb = mix(workRgb, s1, co * 0.9);
            } else {
                workRgb = mix(workRgb, float3(0.5), (-co) * 0.58);
            }
            workRgb = clamp(workRgb, 0.0, 1.0);

            float3 outRgb = mix(origRgb, workRgb, clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val INVERT_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uStrength;
        uniform float uDesaturate;
        uniform float uContrast;
        uniform float uBrightness;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float3 invRgb = 1.0 - origRgb;
            float3 workRgb = mix(origRgb, invRgb, clamp(uStrength / 100.0, 0.0, 1.0));

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float gray = dot(workRgb, rec709);
            workRgb = mix(workRgb, float3(gray), clamp(uDesaturate / 100.0, 0.0, 1.0));

            float br = clamp(uBrightness / 100.0, -1.0, 1.0);
            if (br >= 0.0) {
                workRgb += br * 0.36 * (workRgb * (1.0 - workRgb) * 2.1 + 0.18 * workRgb);
            } else {
                workRgb += br * 0.36 * workRgb * (1.0 - 0.25 * workRgb);
            }
            workRgb = clamp(workRgb, 0.0, 1.0);

            float co = clamp(uContrast / 100.0, -1.0, 1.0);
            if (co >= 0.0) {
                float3 s1 = workRgb * workRgb * (3.0 - 2.0 * workRgb);
                workRgb = mix(workRgb, s1, co * 0.9);
            } else {
                workRgb = mix(workRgb, float3(0.5), (-co) * 0.58);
            }
            workRgb = clamp(workRgb, 0.0, 1.0);

            float3 outRgb = mix(origRgb, workRgb, clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val HIGH_CONTRAST_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uContrast;
        uniform float uBrightness;
        uniform float uSaturation;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float expShift = clamp(uBrightness / 100.0, -1.0, 1.0) * 0.45;
            float3 workRgb = clamp(origRgb + expShift, 0.0, 1.0);

            float co = clamp(uContrast / 100.0, -1.0, 1.0);
            if (co >= 0.0) {
                float a = co * 12.0;
                float3 d = workRgb - 0.5;
                workRgb = clamp(0.5 + d * (1.0 + 0.5 * a) / (1.0 + a * abs(d)), 0.0, 1.0);
            } else {
                workRgb = mix(workRgb, float3(0.5), (-co) * 0.65);
            }

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float luma = dot(workRgb, rec709);
            workRgb = clamp(mix(float3(luma), workRgb, clamp(uSaturation, 0.0, 1.0)), 0.0, 1.0);

            float3 outRgb = mix(origRgb, workRgb, clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val STENCIL_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uThreshold;
        uniform float uSoftness;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float luma = clamp(dot(origRgb, rec709), 0.0, 1.0);

            float thr = clamp(uThreshold, 0.05, 0.95);
            float soft = clamp(uSoftness, 0.005, 0.15);
            float mask = smoothstep(thr - soft, thr + soft, luma);

            float3 outRgb = mix(origRgb, float3(mask), clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    const val POSTERISE_SHADER_SRC = """
        uniform shader image;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float uLevels;
        uniform float uSaturation;
        uniform float uContrast;

        half4 main(float2 fragCoord) {
            float4 src = image.eval(fragCoord);
            float alpha = clamp(src.a, 0.0, 1.0);
            float safeAlpha = max(alpha, 0.0001);
            float3 origRgb = clamp(src.rgb / safeAlpha, 0.0, 1.0);

            float3 workRgb = origRgb;
            float co = clamp(uContrast / 100.0, -1.0, 1.0);
            if (co >= 0.0) {
                float a = co * 8.0;
                float3 d = workRgb - 0.5;
                workRgb = clamp(0.5 + d * (1.0 + 0.5 * a) / (1.0 + a * abs(d)), 0.0, 1.0);
            } else {
                workRgb = mix(workRgb, float3(0.5), (-co) * 0.65);
            }

            float3 rec709 = float3(0.2126, 0.7152, 0.0722);
            float luma = dot(workRgb, rec709);
            workRgb = clamp(mix(float3(luma), workRgb, clamp(uSaturation, 0.0, 1.5)), 0.0, 1.0);

            float n = clamp(floor(uLevels + 0.5), 2.0, 12.0);
            float denom = max(n - 1.0, 1.0);
            float3 qRgb = clamp(floor(workRgb * (n - 0.001)) / denom, 0.0, 1.0);

            float3 outRgb = mix(origRgb, qRgb, clamp(uIntensity, 0.0, 1.0));
            return half4(outRgb * alpha, alpha);
        }
    """

    var lastShaderError: String? = null

    private fun shaderSourceFor(filterId: String): String? = when (filterId) {
        FilterRegistry.ID_SKETCH -> SKETCH_SHADER_SRC
        FilterRegistry.ID_TRACE -> TRACE_SHADER_SRC
        FilterRegistry.ID_GRAYSCALE -> GRAYSCALE_SHADER_SRC
        FilterRegistry.ID_VALUE -> VALUE_SHADER_SRC
        FilterRegistry.ID_NOTAN -> NOTAN_SHADER_SRC
        FilterRegistry.ID_SQUINT -> SQUINT_SHADER_SRC
        FilterRegistry.ID_INVERT -> INVERT_SHADER_SRC
        FilterRegistry.ID_HIGH_CONTRAST -> HIGH_CONTRAST_SHADER_SRC
        FilterRegistry.ID_STENCIL -> STENCIL_SHADER_SRC
        FilterRegistry.ID_POSTERISE -> POSTERISE_SHADER_SRC
        else -> null
    }

    private fun applySketchUniforms(
        shader: RuntimeShader,
        intensity: Float,
        thickness: Float,
        detail: Float,
        darkness: Float,
        shading: Float,
        smoothness: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uThickness", thickness.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uDetail", detail.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uDarkness", darkness.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uShading", shading.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uSmoothness", smoothness.coerceIn(0.0f, 100.0f))
    }

    private fun applyTraceUniforms(
        shader: RuntimeShader,
        intensity: Float,
        hueDeg: Float,
        saturationPct: Float,
        lightnessPct: Float,
        thickness: Float,
        detail: Float,
        smoothness: Float
    ) {
        val argb = TraceColorMath.hslToArgb(hueDeg, saturationPct, lightnessPct)
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uInkColor", r, g, b)
        shader.setFloatUniform("uThickness", thickness.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uDetail", detail.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uSmoothness", smoothness.coerceIn(0.0f, 100.0f))
    }

    private fun applyGrayscaleUniforms(
        shader: RuntimeShader,
        intensity: Float,
        contrast: Float,
        brightness: Float,
        highlights: Float,
        shadows: Float,
        channelBalance: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uContrast", contrast.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uBrightness", brightness.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uHighlights", highlights.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uShadows", shadows.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uChannelBalance", channelBalance.coerceIn(-100.0f, 100.0f))
    }

    private fun applyValueUniforms(
        shader: RuntimeShader,
        intensity: Float,
        levels: Float,
        smoothness: Float,
        contrast: Float,
        brightness: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uLevels", levels.coerceIn(2.0f, 10.0f))
        shader.setFloatUniform("uSmoothness", smoothness.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uContrast", contrast.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uBrightness", brightness.coerceIn(-100.0f, 100.0f))
    }

    private fun applyNotanUniforms(
        shader: RuntimeShader,
        intensity: Float,
        threshold: Float,
        midtone: Float,
        preBlur: Float,
        softness: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uThreshold", threshold.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uMidtone", midtone.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uPreBlur", preBlur.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uSoftness", softness.coerceIn(0.0f, 100.0f))
    }

    private fun applySquintUniforms(
        shader: RuntimeShader,
        intensity: Float,
        blur: Float,
        contrast: Float,
        desaturate: Float,
        brightness: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uBlur", blur.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uContrast", contrast.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uDesaturate", desaturate.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uBrightness", brightness.coerceIn(-100.0f, 100.0f))
    }

    private fun applyInvertUniforms(
        shader: RuntimeShader,
        intensity: Float,
        strength: Float,
        desaturate: Float,
        contrast: Float,
        brightness: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uStrength", strength.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uDesaturate", desaturate.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uContrast", contrast.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uBrightness", brightness.coerceIn(-100.0f, 100.0f))
    }

    private fun applyHighContrastUniforms(
        shader: RuntimeShader,
        intensity: Float,
        contrast: Float,
        brightness: Float,
        saturationPct: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uContrast", contrast.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uBrightness", brightness.coerceIn(-100.0f, 100.0f))
        shader.setFloatUniform("uSaturation", (saturationPct / 100.0f).coerceIn(0.0f, 1.0f))
    }

    private fun applyStencilUniforms(
        shader: RuntimeShader,
        intensity: Float,
        thresholdPct: Float,
        softnessPct: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uThreshold", (thresholdPct / 100.0f).coerceIn(0.05f, 0.95f))
        val soft = 0.005f + (softnessPct.coerceIn(0.0f, 100.0f) / 100.0f) * (0.15f - 0.005f)
        shader.setFloatUniform("uSoftness", soft.coerceIn(0.005f, 0.15f))
    }

    private fun applyPosteriseUniforms(
        shader: RuntimeShader,
        intensity: Float,
        levels: Float,
        saturationPct: Float,
        contrast: Float
    ) {
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uLevels", levels.coerceIn(2.0f, 12.0f))
        shader.setFloatUniform("uSaturation", (saturationPct / 100.0f).coerceIn(0.0f, 1.5f))
        shader.setFloatUniform("uContrast", contrast.coerceIn(-100.0f, 100.0f))
    }

    private fun bindSharedGuideForEffect(
        filterId: String,
        shader: RuntimeShader,
        guideBitmap: Bitmap?
    ) {
        val isValidGuide = guideBitmap != null && guideBitmap.width > 0 && guideBitmap.height > 0
        val targetKey: Any = if (isValidGuide) guideBitmap!! else noGuideSentinel
        if (boundGuideByEffectFilter[filterId] === targetKey) {
            return
        }

        val gShader = if (isValidGuide) {
            if (guideBitmap !== cachedGuideBitmap || cachedGuideShader == null) {
                cachedGuideBitmap = guideBitmap
                cachedGuideShader = BitmapShader(guideBitmap!!, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            shader.setFloatUniform("uGuideResolution", guideBitmap!!.width.toFloat(), guideBitmap.height.toFloat())
            cachedGuideShader!!
        } else {
            shader.setFloatUniform("uGuideResolution", 0.0f, 0.0f)
            getDummyGuideShader()
        }
        shader.setInputBuffer("uGuideMap", gShader)
        boundGuideByEffectFilter[filterId] = targetKey
    }

    /**
     * Creates a settled [RenderEffect] for the specified [filterId] and control map.
     * Maintains separate per-filter [RuntimeShader] instances and binds the shared identity-cached
     * guide [BitmapShader] once per filter/bitmap identity pair.
     */
    fun createFilterRenderEffect(
        filterId: String,
        width: Float,
        height: Float,
        guideBitmap: Bitmap?,
        values: Map<String, Float>
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val src = shaderSourceFor(filterId) ?: return null
        return try {
            val runtimeShader = (cachedEffectShaders[filterId] as? RuntimeShader)
                ?: RuntimeShader(src).also {
                    cachedEffectShaders[filterId] = it
                    boundGuideByEffectFilter.remove(filterId)
                }

            if (FilterRegistry.requiresGuideMap(filterId)) {
                bindSharedGuideForEffect(filterId, runtimeShader, guideBitmap)
            }

            runtimeShader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
            val intensity = ((values["intensity"] ?: 100f) / 100f).coerceIn(0.0f, 1.0f)
            when (filterId) {
                FilterRegistry.ID_SKETCH -> applySketchUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    thickness = values["thickness"] ?: 30f,
                    detail = values["detail"] ?: 55f,
                    darkness = values["darkness"] ?: 60f,
                    shading = values["shading"] ?: 35f,
                    smoothness = values["smoothness"] ?: 30f
                )
                FilterRegistry.ID_TRACE -> {
                    val hasHsl = values.containsKey("hue") ||
                        values.containsKey("saturation") ||
                        values.containsKey("lightness")
                    val legacyColor = values["color"]
                    val hue = if (!hasHsl && legacyColor != null) {
                        TraceColorMath.resolveLegacyColorHsl(legacyColor, "hue")
                    } else {
                        values["hue"] ?: TraceColorMath.DEFAULT_HUE
                    }
                    val sat = if (!hasHsl && legacyColor != null) {
                        TraceColorMath.resolveLegacyColorHsl(legacyColor, "saturation")
                    } else {
                        values["saturation"] ?: TraceColorMath.DEFAULT_SATURATION
                    }
                    val light = if (!hasHsl && legacyColor != null) {
                        TraceColorMath.resolveLegacyColorHsl(legacyColor, "lightness")
                    } else {
                        values["lightness"] ?: TraceColorMath.DEFAULT_LIGHTNESS
                    }
                    applyTraceUniforms(
                        shader = runtimeShader,
                        intensity = intensity,
                        hueDeg = hue,
                        saturationPct = sat,
                        lightnessPct = light,
                        thickness = values["thickness"] ?: 30f,
                        detail = values["detail"] ?: 55f,
                        smoothness = values["smoothness"] ?: 30f
                    )
                }
                FilterRegistry.ID_GRAYSCALE -> applyGrayscaleUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    contrast = values["contrast"] ?: 0f,
                    brightness = values["brightness"] ?: 0f,
                    highlights = values["highlights"] ?: 0f,
                    shadows = values["shadows"] ?: 0f,
                    channelBalance = values["channel_balance"] ?: 0f
                )
                FilterRegistry.ID_VALUE -> applyValueUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    levels = values["levels"] ?: 4f,
                    smoothness = values["smoothness"] ?: 15f,
                    contrast = values["contrast"] ?: 0f,
                    brightness = values["brightness"] ?: 0f
                )
                FilterRegistry.ID_NOTAN -> applyNotanUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    threshold = values["threshold"] ?: 50f,
                    midtone = values["midtone"] ?: 0f,
                    preBlur = values["pre_blur"] ?: 20f,
                    softness = values["softness"] ?: 5f
                )
                FilterRegistry.ID_SQUINT -> applySquintUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    blur = values["blur"] ?: 45f,
                    contrast = values["contrast"] ?: 25f,
                    desaturate = values["desaturate"] ?: 30f,
                    brightness = values["brightness"] ?: 0f
                )
                FilterRegistry.ID_INVERT -> applyInvertUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    strength = values["strength"] ?: 100f,
                    desaturate = values["desaturate"] ?: 0f,
                    contrast = values["contrast"] ?: 0f,
                    brightness = values["brightness"] ?: 0f
                )
                FilterRegistry.ID_HIGH_CONTRAST -> applyHighContrastUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    contrast = values["contrast"] ?: 60f,
                    brightness = values["brightness"] ?: 0f,
                    saturationPct = values["saturation"] ?: 100f
                )
                FilterRegistry.ID_STENCIL -> applyStencilUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    thresholdPct = values["threshold"] ?: 50f,
                    softnessPct = values["softness"] ?: 10f
                )
                FilterRegistry.ID_POSTERISE -> applyPosteriseUniforms(
                    shader = runtimeShader,
                    intensity = intensity,
                    levels = values["levels"] ?: 5f,
                    saturationPct = values["saturation"] ?: 100f,
                    contrast = values["contrast"] ?: 15f
                )
            }

            RenderEffect.createRuntimeShaderEffect(runtimeShader, "image")
        } catch (e: Throwable) {
            lastShaderError = "${e.javaClass.simpleName}: ${e.message}"
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "Failed to compile render effect shader for $filterId", e)
            }
            null
        }
    }

    /**
     * Single-pass direct GPU drawer for the working preview proxy during 120 Hz scrubbing.
     * Maintains its own per-filter [RuntimeShader] instances (separate from [createFilterRenderEffect]),
     * tracks per-filter image/guide bindings, and reads live [FloatState] values without boxing.
     */
    class FilterDirectDrawer(private val bitmap: Bitmap) {
        private class ShaderSlot(val runtimeShader: RuntimeShader) {
            var boundWidth: Float = -1f
            var boundHeight: Float = -1f
            var boundGuideKey: Any? = null
        }

        private val slotsByFilter: MutableMap<String, ShaderSlot> = mutableMapOf()
        private val bitmapShader: BitmapShader = BitmapShader(
            bitmap,
            Shader.TileMode.CLAMP,
            Shader.TileMode.CLAMP
        )
        private val matrix = Matrix()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        private var lastMatrixWidth = -1f
        private var lastMatrixHeight = -1f
        private var lastGuideBitmap: Bitmap? = null
        private var cachedGuideShader: BitmapShader? = null
        private val localNoGuideSentinel = Any()

        init {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                FilterRegistry.ALL_FILTERS.forEach { descriptor ->
                    getOrCreateSlot(descriptor.id)
                }
            }
        }

        private fun getOrCreateSlot(filterId: String): ShaderSlot? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            slotsByFilter[filterId]?.let { return it }
            val src = shaderSourceFor(filterId) ?: return null
            return try {
                val shader = RuntimeShader(src)
                ShaderSlot(shader).also { slotsByFilter[filterId] = it }
            } catch (e: Throwable) {
                lastShaderError = "${e.javaClass.simpleName}: ${e.message}"
                if (BuildConfig.DEBUG) {
                    Log.e(TAG, "Failed to compile direct shader for $filterId", e)
                }
                null
            }
        }

        private fun readLiveFloat(
            params: Map<String, FloatState>,
            key: String,
            default: Float
        ): Float {
            val state = params[key]
            return if (state != null) state.floatValue else default
        }

        private fun bindImageIfNeeded(slot: ShaderSlot, drawWidth: Float, drawHeight: Float) {
            if (slot.boundWidth == drawWidth && slot.boundHeight == drawHeight) return
            if (drawWidth != lastMatrixWidth || drawHeight != lastMatrixHeight) {
                lastMatrixWidth = drawWidth
                lastMatrixHeight = drawHeight
                matrix.setScale(
                    drawWidth / bitmap.width.toFloat(),
                    drawHeight / bitmap.height.toFloat()
                )
                bitmapShader.setLocalMatrix(matrix)
            }
            slot.runtimeShader.setInputShader("image", bitmapShader)
            slot.runtimeShader.setFloatUniform("uResolution", drawWidth.coerceAtLeast(1f), drawHeight.coerceAtLeast(1f))
            slot.boundWidth = drawWidth
            slot.boundHeight = drawHeight
        }

        private fun bindGuideIfNeeded(slot: ShaderSlot, guideBitmap: Bitmap?) {
            val isValidGuide = guideBitmap != null && guideBitmap.width > 0 && guideBitmap.height > 0
            val targetKey: Any = if (isValidGuide) guideBitmap!! else localNoGuideSentinel
            if (slot.boundGuideKey === targetKey) return

            if (isValidGuide) {
                val bmp = guideBitmap!!
                val gShader = if (bmp === lastGuideBitmap && cachedGuideShader != null) {
                    cachedGuideShader!!
                } else {
                    lastGuideBitmap = bmp
                    BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                        cachedGuideShader = it
                    }
                }
                slot.runtimeShader.setInputBuffer("uGuideMap", gShader)
                slot.runtimeShader.setFloatUniform("uGuideResolution", bmp.width.toFloat(), bmp.height.toFloat())
            } else {
                slot.runtimeShader.setInputBuffer("uGuideMap", getDummyGuideShader())
                slot.runtimeShader.setFloatUniform("uGuideResolution", 0.0f, 0.0f)
            }
            slot.boundGuideKey = targetKey
        }

        fun draw(
            canvas: Canvas,
            filterId: String,
            drawWidth: Float,
            drawHeight: Float,
            guideBitmap: Bitmap?,
            liveParams: Map<String, FloatState>
        ): Boolean {
            if (drawWidth <= 0f || drawHeight <= 0f) return false
            if (bitmap.width <= 0 || bitmap.height <= 0) return false
            val slot = getOrCreateSlot(filterId) ?: return false

            return try {
                val shader = slot.runtimeShader
                bindImageIfNeeded(slot, drawWidth, drawHeight)
                if (FilterRegistry.requiresGuideMap(filterId)) {
                    bindGuideIfNeeded(slot, guideBitmap)
                }

                val intensity = (readLiveFloat(liveParams, "intensity", 100f) / 100f).coerceIn(0.0f, 1.0f)
                when (filterId) {
                    FilterRegistry.ID_SKETCH -> applySketchUniforms(
                        shader = shader,
                        intensity = intensity,
                        thickness = readLiveFloat(liveParams, "thickness", 30f),
                        detail = readLiveFloat(liveParams, "detail", 55f),
                        darkness = readLiveFloat(liveParams, "darkness", 60f),
                        shading = readLiveFloat(liveParams, "shading", 35f),
                        smoothness = readLiveFloat(liveParams, "smoothness", 30f)
                    )
                    FilterRegistry.ID_TRACE -> applyTraceUniforms(
                        shader = shader,
                        intensity = intensity,
                        hueDeg = readLiveFloat(liveParams, "hue", TraceColorMath.DEFAULT_HUE),
                        saturationPct = readLiveFloat(liveParams, "saturation", TraceColorMath.DEFAULT_SATURATION),
                        lightnessPct = readLiveFloat(liveParams, "lightness", TraceColorMath.DEFAULT_LIGHTNESS),
                        thickness = readLiveFloat(liveParams, "thickness", 30f),
                        detail = readLiveFloat(liveParams, "detail", 55f),
                        smoothness = readLiveFloat(liveParams, "smoothness", 30f)
                    )
                    FilterRegistry.ID_GRAYSCALE -> applyGrayscaleUniforms(
                        shader = shader,
                        intensity = intensity,
                        contrast = readLiveFloat(liveParams, "contrast", 0f),
                        brightness = readLiveFloat(liveParams, "brightness", 0f),
                        highlights = readLiveFloat(liveParams, "highlights", 0f),
                        shadows = readLiveFloat(liveParams, "shadows", 0f),
                        channelBalance = readLiveFloat(liveParams, "channel_balance", 0f)
                    )
                    FilterRegistry.ID_VALUE -> applyValueUniforms(
                        shader = shader,
                        intensity = intensity,
                        levels = readLiveFloat(liveParams, "levels", 4f),
                        smoothness = readLiveFloat(liveParams, "smoothness", 15f),
                        contrast = readLiveFloat(liveParams, "contrast", 0f),
                        brightness = readLiveFloat(liveParams, "brightness", 0f)
                    )
                    FilterRegistry.ID_NOTAN -> applyNotanUniforms(
                        shader = shader,
                        intensity = intensity,
                        threshold = readLiveFloat(liveParams, "threshold", 50f),
                        midtone = readLiveFloat(liveParams, "midtone", 0f),
                        preBlur = readLiveFloat(liveParams, "pre_blur", 20f),
                        softness = readLiveFloat(liveParams, "softness", 5f)
                    )
                    FilterRegistry.ID_SQUINT -> applySquintUniforms(
                        shader = shader,
                        intensity = intensity,
                        blur = readLiveFloat(liveParams, "blur", 45f),
                        contrast = readLiveFloat(liveParams, "contrast", 25f),
                        desaturate = readLiveFloat(liveParams, "desaturate", 30f),
                        brightness = readLiveFloat(liveParams, "brightness", 0f)
                    )
                    FilterRegistry.ID_INVERT -> applyInvertUniforms(
                        shader = shader,
                        intensity = intensity,
                        strength = readLiveFloat(liveParams, "strength", 100f),
                        desaturate = readLiveFloat(liveParams, "desaturate", 0f),
                        contrast = readLiveFloat(liveParams, "contrast", 0f),
                        brightness = readLiveFloat(liveParams, "brightness", 0f)
                    )
                    FilterRegistry.ID_HIGH_CONTRAST -> applyHighContrastUniforms(
                        shader = shader,
                        intensity = intensity,
                        contrast = readLiveFloat(liveParams, "contrast", 60f),
                        brightness = readLiveFloat(liveParams, "brightness", 0f),
                        saturationPct = readLiveFloat(liveParams, "saturation", 100f)
                    )
                    FilterRegistry.ID_STENCIL -> applyStencilUniforms(
                        shader = shader,
                        intensity = intensity,
                        thresholdPct = readLiveFloat(liveParams, "threshold", 50f),
                        softnessPct = readLiveFloat(liveParams, "softness", 10f)
                    )
                    FilterRegistry.ID_POSTERISE -> applyPosteriseUniforms(
                        shader = shader,
                        intensity = intensity,
                        levels = readLiveFloat(liveParams, "levels", 5f),
                        saturationPct = readLiveFloat(liveParams, "saturation", 100f),
                        contrast = readLiveFloat(liveParams, "contrast", 15f)
                    )
                    else -> return false
                }

                if (paint.shader !== shader) {
                    paint.shader = shader
                }
                canvas.drawRect(0f, 0f, drawWidth, drawHeight, paint)
                true
            } catch (e: Throwable) {
                lastShaderError = "${e.javaClass.simpleName}: ${e.message}"
                if (BuildConfig.DEBUG) {
                    Log.e(TAG, "Failed to draw direct shader for $filterId", e)
                }
                false
            }
        }
    }

    /**
     * Single-pass AGSL styling shader for Neural Line Art.
     * Reads cached opaque A=255 contour map (0 = paper, 255 = solid ink) via setInputBuffer,
     * applies morphological Thickness, Cleanup noise floor, Strength smoothstep, HSL ink tint,
     * Always-Knockout transparent background, and premultiplied Intensity blending while preserving orig.a.
     */
    const val NEURAL_LINE_ART_SHADER_SRC = """
        uniform shader image;
        uniform shader uContourMap;
        uniform float2 uResolution;
        uniform float2 uContourResolution;
        uniform float uIntensity;
        uniform float uStrength;
        uniform float uThickness;
        uniform float uCleanup;
        uniform float3 uInkColor;

        half4 main(float2 fragCoord) {
            half4 orig = image.eval(fragCoord);
            if (orig.a < 0.001) {
                return half4(0.0);
            }
            float origAlpha = float(orig.a);
            vec3 origRgb = vec3(orig.rgb) / max(origAlpha, 0.001);
            float4 origPremul = float4(origRgb * origAlpha, origAlpha);

            if (uContourResolution.x < 2.0 || uContourResolution.y < 2.0) {
                return half4(origPremul);
            }

            float2 uv = clamp(fragCoord / max(uResolution, float2(1.0)), float2(0.0), float2(1.0));
            float2 maxC = max(uContourResolution - float2(0.5), float2(0.5));
            float2 cCoord = clamp(uv * uContourResolution, float2(0.5), maxC);
            float contourUnit = max(max(uContourResolution.x, uContourResolution.y) / 512.0, 0.25);

            float aaStep = 0.5;
            float cCenter = float(uContourMap.eval(cCoord).r);
            float cLeft = float(uContourMap.eval(clamp(cCoord - float2(aaStep, 0.0), float2(0.5), maxC)).r);
            float cRight = float(uContourMap.eval(clamp(cCoord + float2(aaStep, 0.0), float2(0.5), maxC)).r);
            float cUp = float(uContourMap.eval(clamp(cCoord - float2(0.0, aaStep), float2(0.5), maxC)).r);
            float cDown = float(uContourMap.eval(clamp(cCoord + float2(0.0, aaStep), float2(0.5), maxC)).r);
            float cSmooth = 0.52 * cCenter + 0.12 * (cLeft + cRight + cUp + cDown);
            float aaMix = clamp((768.0 - max(uContourResolution.x, uContourResolution.y)) / 256.0, 0.0, 1.0);
            float c0 = mix(cCenter, cSmooth, aaMix);
            float rawInk = c0;

            if (uThickness >= 30.0) {
                float thickFrac = clamp((uThickness - 30.0) / 70.0, 0.0, 1.0);
                if (thickFrac > 0.001) {
                    float rStep = mix(0.60, 1.85, thickFrac) * contourUnit;
                    float maxNeighbor = c0;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if (dx != 0 || dy != 0) {
                                float2 sc = clamp(
                                    cCoord + float2(float(dx), float(dy)) * rStep,
                                    float2(0.5),
                                    maxC
                                );
                                float s = float(uContourMap.eval(sc).r);
                                float diagW = (dx != 0 && dy != 0) ? 0.85 : 1.0;
                                maxNeighbor = max(maxNeighbor, s * diagW);
                            }
                        }
                    }
                    float outerWeight = smoothstep(0.35, 1.0, thickFrac);
                    if (outerWeight > 0.001) {
                        float outerStep = 2.0 * rStep;
                        float outerMax = c0;
                        outerMax = max(outerMax, float(uContourMap.eval(clamp(cCoord + float2(outerStep, 0.0), float2(0.5), maxC)).r));
                        outerMax = max(outerMax, float(uContourMap.eval(clamp(cCoord - float2(outerStep, 0.0), float2(0.5), maxC)).r));
                        outerMax = max(outerMax, float(uContourMap.eval(clamp(cCoord + float2(0.0, outerStep), float2(0.5), maxC)).r));
                        outerMax = max(outerMax, float(uContourMap.eval(clamp(cCoord - float2(0.0, outerStep), float2(0.5), maxC)).r));
                        maxNeighbor = max(maxNeighbor, mix(c0, outerMax * 0.96, outerWeight));
                    }
                    rawInk = mix(c0, maxNeighbor, smoothstep(0.0, 1.0, thickFrac));
                }
            } else {
                float thinFrac = clamp((30.0 - uThickness) / 29.0, 0.0, 1.0);
                float rStep = mix(0.50, 1.20, thinFrac) * contourUnit;
                float minNeighbor = c0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx != 0 || dy != 0) {
                            float2 sc = clamp(
                                cCoord + float2(float(dx), float(dy)) * rStep,
                                float2(0.5),
                                maxC
                            );
                            float s = float(uContourMap.eval(sc).r);
                            float diagW = (dx != 0 && dy != 0) ? 0.85 : 1.0;
                            minNeighbor = min(minNeighbor, mix(c0, s, diagW));
                        }
                    }
                }
                rawInk = mix(c0, minNeighbor, thinFrac * 0.85);
            }

            float cleanupNorm = clamp(uCleanup / 100.0, 0.0, 1.0);
            float strengthNorm = clamp((uStrength - 1.0) / 99.0, 0.0, 1.0);
            float noiseFloor = mix(0.02, 0.28, cleanupNorm);
            float hiThresh = clamp(noiseFloor + mix(0.62, 0.16, strengthNorm), noiseFloor + 0.14, 0.96);
            float t = smoothstep(noiseFloor, hiThresh, rawInk);
            float lineCoverage = clamp(t * (1.28 - 0.28 * t), 0.0, 1.0);

            float outA = clamp(lineCoverage * origAlpha, 0.0, 1.0);
            float4 styledPremul = float4(uInkColor * outA, outA);

            return half4(mix(origPremul, styledPremul, clamp(uIntensity, 0.0, 1.0)));
        }
    """

    private fun applyNeuralLineArtUniforms(
        shader: RuntimeShader,
        intensity: Float,
        strength: Float,
        thickness: Float,
        cleanup: Float,
        hueDeg: Float,
        saturationPct: Float,
        lightnessPct: Float
    ) {
        val argb = TraceColorMath.hslToArgb(hueDeg, saturationPct, lightnessPct)
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        shader.setFloatUniform("uIntensity", intensity.coerceIn(0.0f, 1.0f))
        shader.setFloatUniform("uStrength", strength.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uThickness", thickness.coerceIn(1.0f, 100.0f))
        shader.setFloatUniform("uCleanup", cleanup.coerceIn(0.0f, 100.0f))
        shader.setFloatUniform("uInkColor", r, g, b)
    }

    private fun bindNeuralContourForEffect(
        shader: RuntimeShader,
        contourBitmap: Bitmap
    ) {
        if (boundNeuralContourKey === contourBitmap) {
            return
        }
        val cShader = if (contourBitmap === cachedNeuralContourBitmap && cachedNeuralContourShader != null) {
            cachedNeuralContourShader!!
        } else {
            cachedNeuralContourBitmap = contourBitmap
            BitmapShader(contourBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                cachedNeuralContourShader = it
            }
        }
        shader.setInputBuffer("uContourMap", cShader)
        shader.setFloatUniform("uContourResolution", contourBitmap.width.toFloat(), contourBitmap.height.toFloat())
        boundNeuralContourKey = contourBitmap
    }

    /**
     * Creates a settled [RenderEffect] for Neural Line Art in [EditorScreen] or [NeuralLineArtScreen].
     * Returns null safely while contourBitmap is unavailable or on shader failure.
     */
    fun createNeuralLineArtRenderEffect(
        width: Float,
        height: Float,
        contourBitmap: Bitmap?,
        state: NeuralLineArtState
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (contourBitmap == null || contourBitmap.width < 2 || contourBitmap.height < 2) return null
        if (width <= 0f || height <= 0f) return null

        return try {
            val runtimeShader = (cachedNeuralEffectShader as? RuntimeShader)
                ?: RuntimeShader(NEURAL_LINE_ART_SHADER_SRC).also {
                    cachedNeuralEffectShader = it
                    boundNeuralContourKey = null
                }

            bindNeuralContourForEffect(runtimeShader, contourBitmap)
            runtimeShader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))

            val values = state.values
            val intensity = ((values[NeuralLineArtControls.ID_INTENSITY] ?: 100f) / 100f).coerceIn(0.0f, 1.0f)
            applyNeuralLineArtUniforms(
                shader = runtimeShader,
                intensity = intensity,
                strength = values[NeuralLineArtControls.ID_STRENGTH] ?: 50f,
                thickness = values[NeuralLineArtControls.ID_THICKNESS] ?: 30f,
                cleanup = values[NeuralLineArtControls.ID_CLEANUP] ?: 15f,
                hueDeg = values[NeuralLineArtControls.ID_HUE] ?: TraceColorMath.DEFAULT_HUE,
                saturationPct = values[NeuralLineArtControls.ID_SATURATION] ?: TraceColorMath.DEFAULT_SATURATION,
                lightnessPct = values[NeuralLineArtControls.ID_LIGHTNESS] ?: TraceColorMath.DEFAULT_LIGHTNESS
            )

            RenderEffect.createRuntimeShaderEffect(runtimeShader, "image")
        } catch (e: Throwable) {
            lastShaderError = "${e.javaClass.simpleName}: ${e.message}"
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "Failed to compile Neural Line Art render effect shader", e)
            }
            null
        }
    }

    /**
     * Zero-allocation direct GPU drawer for 120 Hz scrubbing on [NeuralLineArtScreen].
     * Maintains its own [RuntimeShader] instance isolated from [createNeuralLineArtRenderEffect].
     */
    class NeuralLineArtDirectDrawer(private val bitmap: Bitmap) {
        private var runtimeShader: RuntimeShader? = null
        private val bitmapShader: BitmapShader = BitmapShader(
            bitmap,
            Shader.TileMode.CLAMP,
            Shader.TileMode.CLAMP
        )
        private val matrix = Matrix()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        private var boundWidth = -1f
        private var boundHeight = -1f
        private var lastContourBitmap: Bitmap? = null
        private var cachedContourShader: BitmapShader? = null

        init {
            getOrCreateShader()
        }

        private fun getOrCreateShader(): RuntimeShader? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            runtimeShader?.let { return it }
            return try {
                RuntimeShader(NEURAL_LINE_ART_SHADER_SRC).also { runtimeShader = it }
            } catch (e: Throwable) {
                lastShaderError = "${e.javaClass.simpleName}: ${e.message}"
                if (BuildConfig.DEBUG) {
                    Log.e(TAG, "Failed to compile direct Neural Line Art shader", e)
                }
                null
            }
        }

        private fun readLiveFloat(
            params: Map<String, FloatState>,
            key: String,
            default: Float
        ): Float {
            val state = params[key]
            return if (state != null) state.floatValue else default
        }

        private fun bindImageIfNeeded(shader: RuntimeShader, drawWidth: Float, drawHeight: Float) {
            if (boundWidth == drawWidth && boundHeight == drawHeight) return
            boundWidth = drawWidth
            boundHeight = drawHeight
            matrix.setScale(
                drawWidth / bitmap.width.toFloat(),
                drawHeight / bitmap.height.toFloat()
            )
            bitmapShader.setLocalMatrix(matrix)
            shader.setInputShader("image", bitmapShader)
            shader.setFloatUniform("uResolution", drawWidth.coerceAtLeast(1f), drawHeight.coerceAtLeast(1f))
        }

        private fun bindContourIfNeeded(shader: RuntimeShader, contourBitmap: Bitmap) {
            if (lastContourBitmap === contourBitmap && cachedContourShader != null) return
            lastContourBitmap = contourBitmap
            val cShader = BitmapShader(contourBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                cachedContourShader = it
            }
            shader.setInputBuffer("uContourMap", cShader)
            shader.setFloatUniform("uContourResolution", contourBitmap.width.toFloat(), contourBitmap.height.toFloat())
        }

        fun draw(
            canvas: Canvas,
            drawWidth: Float,
            drawHeight: Float,
            contourBitmap: Bitmap?,
            liveParams: Map<String, FloatState>
        ): Boolean {
            if (drawWidth <= 0f || drawHeight <= 0f) return false
            if (bitmap.width <= 0 || bitmap.height <= 0) return false
            if (contourBitmap == null || contourBitmap.width < 2 || contourBitmap.height < 2) return false
            val shader = getOrCreateShader() ?: return false

            return try {
                bindImageIfNeeded(shader, drawWidth, drawHeight)
                bindContourIfNeeded(shader, contourBitmap)

                val intensity = (readLiveFloat(liveParams, NeuralLineArtControls.ID_INTENSITY, 100f) / 100f)
                    .coerceIn(0.0f, 1.0f)
                applyNeuralLineArtUniforms(
                    shader = shader,
                    intensity = intensity,
                    strength = readLiveFloat(liveParams, NeuralLineArtControls.ID_STRENGTH, 50f),
                    thickness = readLiveFloat(liveParams, NeuralLineArtControls.ID_THICKNESS, 30f),
                    cleanup = readLiveFloat(liveParams, NeuralLineArtControls.ID_CLEANUP, 15f),
                    hueDeg = readLiveFloat(liveParams, NeuralLineArtControls.ID_HUE, TraceColorMath.DEFAULT_HUE),
                    saturationPct = readLiveFloat(liveParams, NeuralLineArtControls.ID_SATURATION, TraceColorMath.DEFAULT_SATURATION),
                    lightnessPct = readLiveFloat(liveParams, NeuralLineArtControls.ID_LIGHTNESS, TraceColorMath.DEFAULT_LIGHTNESS)
                )

                if (paint.shader !== shader) {
                    paint.shader = shader
                }
                canvas.drawRect(0f, 0f, drawWidth, drawHeight, paint)
                true
            } catch (e: Throwable) {
                lastShaderError = "${e.javaClass.simpleName}: ${e.message}"
                if (BuildConfig.DEBUG) {
                    Log.e(TAG, "Failed to draw direct Neural Line Art shader", e)
                }
                false
            }
        }
    }
}
