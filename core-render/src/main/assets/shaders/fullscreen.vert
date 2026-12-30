#version 300 es
// One oversized triangle that covers the target. vUv is (0,0) at the first row of the texture,
// which holds the top row of the picture, so nothing needs flipping until it reaches the screen.
out vec2 vUv;
uniform bool uFlipY;

void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vUv = p;
    vec2 ndc = p * 2.0 - 1.0;
    gl_Position = vec4(ndc.x, uFlipY ? -ndc.y : ndc.y, 0.0, 1.0);
}
