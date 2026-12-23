precision highp float;precision highp sampler2D;
// Words and soft shapes: t holds only how solid each point is.
varying vec2 uv;
uniform sampler2D t;
uniform vec4 col;
void main() { gl_FragColor = vec4(col.rgb, col.a * texture2D(t, uv).r); }
