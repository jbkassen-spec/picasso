#version 300 es
// One direction of a separable Gaussian or box blur, on premultiplied colour.
precision highp float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uTexture;
uniform vec2 uStep;       // one texel along the blur direction
uniform float uSize;      // Gaussian: sigma in texels. Box: half width in texels.
uniform bool uBox;

void main() {
    int reach = int(ceil(uBox ? uSize : uSize * 3.0));
    vec4 sum = texture(uTexture, vUv);
    float total = 1.0;
    for (int i = 1; i <= reach; i++) {
        float d = float(i);
        // The outermost box sample is weighted by the part that is inside, so the size can vary smoothly.
        float w = uBox ? clamp(uSize - d + 1.0, 0.0, 1.0) : exp(-0.5 * d * d / (uSize * uSize));
        sum += (texture(uTexture, vUv + uStep * d) + texture(uTexture, vUv - uStep * d)) * w;
        total += 2.0 * w;
    }
    outColor = sum / total;
}
