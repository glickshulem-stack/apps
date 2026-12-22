attribute vec2 q;
uniform vec2 pos;
uniform float sz, ang;
uniform vec4 cam;   // scale, turn, shift x, shift y (about the point between the upper gears)
varying vec2 uv;
void main() {
    uv = q * .5 + .5;
    float c = cos(ang), s = sin(ang);
    vec2 p = vec2(q.x * c - q.y * s, q.x * s + q.y * c) * sz + pos;
    vec2 v = vec2(0., -85.5);
    p -= v;
    float k = cos(cam.y), n = sin(cam.y);
    p = vec2(p.x * k - p.y * n, p.x * n + p.y * k) * cam.x + v + cam.zw;
    gl_Position = vec4(p.x / 225., -p.y / 225., 0., 1.);
}
