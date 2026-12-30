#version 300 es
// Plain copy. Drawn into a half-size target it averages 2x2 pixels.
precision highp float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uTexture;

void main() {
    outColor = texture(uTexture, vUv);
}
