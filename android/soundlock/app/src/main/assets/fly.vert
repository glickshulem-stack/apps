attribute vec2 q;
uniform vec3 C, U, V;      // middle and half sides, as the camera sees them: x right, y down, z ahead
varying vec2 uv; varying vec3 P;
void main() { uv = q * .5 + .5; P = C + q.x * U + q.y * V; gl_Position = vec4(P.x * 2., -P.y * 2., P.z - 12., P.z); }
