#version 300 es
// Draws one layer over the picture so far. Both are premultiplied.
precision highp float;
in vec2 vUv;
out vec4 outColor;

uniform sampler2D uBackdrop;
uniform sampler2D uLayer;
uniform sampler2D uMask;
uniform bool uHasMask;
uniform bool uAdjustment;   // uLayer is a processed copy of the backdrop, in canvas coordinates
uniform mat3 uToLayer;      // canvas 0..1 to layer content 0..1
uniform vec4 uCrop;         // visible part of the layer image: left, top, width, height
uniform float uOpacity;
uniform int uBlend;         // BlendMode.ordinal

vec3 softLight(vec3 b, vec3 s) {
    vec3 d = mix(((16.0 * b - 12.0) * b + 4.0) * b, sqrt(b), step(0.25, b));
    return mix(b - (1.0 - 2.0 * s) * b * (1.0 - b), b + (2.0 * s - 1.0) * (d - b), step(0.5, s));
}

// Plain ifs with one exit: some drivers lose the caller's values after a return inside a switch.
vec3 blend(vec3 b, vec3 s) {
    vec3 r = s;
    if (uBlend == 1) r = b * s;
    else if (uBlend == 2) r = b + s - b * s;
    else if (uBlend == 3) r = mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(0.5, b));
    else if (uBlend == 4) r = min(b, s);
    else if (uBlend == 5) r = max(b, s);
    else if (uBlend == 6) r = min(b + s, 1.0);
    else if (uBlend == 7) r = softLight(b, s);
    return r;
}

void main() {
    vec4 back = texture(uBackdrop, vUv);
    vec2 local = (uToLayer * vec3(vUv, 1.0)).xy;
    // Derivatives and mipmapped reads come before any branch, where they are well defined.
    vec2 pixel = max(fwidth(local), vec2(1e-7));
    vec2 imageUv = uCrop.xy + local * uCrop.zw;
    vec4 src = texture(uLayer, uAdjustment ? vUv : imageUv);
    float strength = uOpacity;
    if (uHasMask) strength *= texture(uMask, imageUv).a;

    vec3 b = back.a > 0.0 ? back.rgb / back.a : vec3(0.0);
    vec3 s = src.a > 0.0 ? clamp(src.rgb / src.a, 0.0, 1.0) : vec3(0.0);

    if (uAdjustment) {
        outColor = vec4(mix(b, blend(b, s), strength) * back.a, back.a);
        return;
    }

    // Fraction of this pixel that lies inside the layer, for smooth edges.
    vec2 inside = clamp(0.5 + min(local, 1.0 - local) / pixel, 0.0, 1.0);
    float a = src.a * strength * inside.x * inside.y;
    vec3 rgb = s * a * (1.0 - back.a) + back.rgb * (1.0 - a) + blend(b, s) * a * back.a;
    outColor = vec4(rgb, a + back.a * (1.0 - a));
}
