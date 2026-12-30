#version 300 es
// Blur mix, adjustments and filter in one pass. Input and output are premultiplied sRGB.
precision highp float;
in vec2 vUv;
out vec4 outColor;

uniform sampler2D uSharp;
uniform sampler2D uBlurred;
uniform float uBlurMix;

uniform vec4 uCrop;          // visible part of the image: left, top, width, height
uniform vec2 uSharpenStep;
uniform vec2 uGrainCells;    // grain grid, relative to the image so that preview and export match

uniform float uExposure, uContrast, uSaturation, uHighlights, uShadows;
uniform float uTemperature, uTint, uSharpness, uFade, uVignette, uGrain;

uniform float uFilterMix;
uniform mat3 uFilterMatrix;
uniform vec3 uFilterShadowTint, uFilterHighlightTint;
uniform float uFilterGamma, uFilterContrast, uFilterFade, uFilterPosterize, uFilterVignette, uFilterGrain;

const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

float luma(vec3 c) { return dot(c, LUMA); }

vec3 contrast(vec3 c, float amount) {
    return (c - 0.5) * (amount >= 0.0 ? 1.0 + amount : 1.0 + amount * 0.75) + 0.5;
}

vec3 fade(vec3 c, float amount) { return mix(c, c * 0.78 + 0.14, amount); }

vec3 vignette(vec3 c, float amount, float edge) {
    return amount >= 0.0 ? c * (1.0 - 0.85 * amount * edge) : mix(c, vec3(1.0), -0.85 * amount * edge);
}

float noise(vec2 cell) {
    vec3 p = fract(vec3(cell.xyx) * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z) - 0.5;
}

vec3 grain(vec3 c, float amount, float n) {
    float midtones = 1.0 - abs(luma(c) - 0.5);
    return c + n * 0.35 * amount * midtones;
}

vec3 adjust(vec3 c, float edge, float n) {
    c = pow(pow(c, vec3(2.2)) * exp2(uExposure * 2.0), vec3(1.0 / 2.2));
    c *= vec3(1.0 + 0.2 * uTemperature + 0.06 * uTint, 1.0 - 0.12 * uTint, 1.0 - 0.2 * uTemperature + 0.06 * uTint);
    c = clamp(c, 0.0, 1.0);

    float l = luma(c);
    float dark = 1.0 - smoothstep(0.0, 0.6, l);
    float light = smoothstep(0.4, 1.0, l);
    c += uShadows * dark * (uShadows > 0.0 ? sqrt(c) - c : c * 0.6);
    c += uHighlights * light * (uHighlights > 0.0 ? (1.0 - c) * 0.7 : c * 0.35);

    c = contrast(c, uContrast);
    c = mix(vec3(luma(c)), c, 1.0 + uSaturation);
    c = fade(c, uFade);
    c = vignette(c, uVignette, edge);
    return clamp(grain(c, uGrain, n), 0.0, 1.0);
}

vec3 applyFilter(vec3 c, float edge, float n) {
    c = clamp(uFilterMatrix * c, 0.0, 1.0);
    c = pow(c, vec3(1.0 / uFilterGamma));
    c = clamp(contrast(c, uFilterContrast), 0.0, 1.0);
    float l = luma(c);
    c += uFilterShadowTint * (1.0 - l) + uFilterHighlightTint * l;
    c = fade(c, uFilterFade);
    if (uFilterPosterize > 1.0) c = floor(clamp(c, 0.0, 1.0) * (uFilterPosterize - 1.0) + 0.5) / (uFilterPosterize - 1.0);
    c = vignette(c, uFilterVignette, edge);
    return clamp(grain(c, uFilterGrain, n), 0.0, 1.0);
}

vec4 source(vec2 uv) { return mix(texture(uSharp, uv), texture(uBlurred, uv), uBlurMix); }

void main() {
    vec4 center = source(vUv);
    if (center.a <= 0.0) {
        outColor = vec4(0.0);
        return;
    }
    vec3 c = center.rgb / center.a;

    if (uSharpness > 0.0) {
        vec4 around = source(vUv + vec2(uSharpenStep.x, 0.0)) + source(vUv - vec2(uSharpenStep.x, 0.0))
                    + source(vUv + vec2(0.0, uSharpenStep.y)) + source(vUv - vec2(0.0, uSharpenStep.y));
        if (around.a > 0.0) c = clamp(c + (c - around.rgb / around.a) * uSharpness * 1.5, 0.0, 1.0);
    }

    vec2 local = (vUv - uCrop.xy) / uCrop.zw;
    float edge = smoothstep(0.35, 1.05, length(local - 0.5) * 1.41421356);
    float n = noise(floor(vUv * uGrainCells));

    c = adjust(c, edge, n);
    if (uFilterMix > 0.0) c = mix(c, applyFilter(c, edge, n), uFilterMix);
    outColor = vec4(c * center.a, center.a);
}
