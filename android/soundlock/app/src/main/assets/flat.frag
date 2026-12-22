precision highp float;precision highp sampler2D;

varying vec2 uv;
uniform sampler2D t;
uniform vec4 col;   // colour of the fade; a below 0 = draw the picture
void main() { gl_FragColor = col.a < 0. ? texture2D(t, uv) : col; }
