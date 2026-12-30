#version 300 es
// Shows the finished picture on screen, over a checkerboard where it is transparent.
precision highp float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uTexture;
uniform mat3 uToCanvas;     // view 0..1 to canvas 0..1
uniform vec2 uViewSize;
uniform float uCheckSize;
uniform vec3 uSurround;

void main() {
    vec2 uv = (uToCanvas * vec3(vUv, 1.0)).xy;
    vec2 pixel = max(fwidth(uv), vec2(1e-7));
    vec4 c = texture(uTexture, uv);
    vec2 cell = floor(vUv * uViewSize / uCheckSize);
    vec3 check = vec3(mod(cell.x + cell.y, 2.0) < 1.0 ? 0.46 : 0.36);
    vec2 inside = clamp(0.5 + min(uv, 1.0 - uv) / pixel, 0.0, 1.0);
    outColor = vec4(mix(uSurround, c.rgb + check * (1.0 - c.a), inside.x * inside.y), 1.0);
}
