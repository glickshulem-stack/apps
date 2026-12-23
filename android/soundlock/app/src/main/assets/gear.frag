precision highp float;precision highp sampler2D;
uniform sampler2D t;uniform vec2 tx,lg;uniform float ang,mode,shine,bump,al;varying vec2 uv;
float H(vec2 u){vec4 c=texture2D(t,u);return c.a*.7+dot(c.rgb,vec3(.3,.59,.11))*bump;}
void main(){vec4 c=texture2D(t,uv);if(mode>.5){gl_FragColor=vec4(0,0,0,c.a*.65);return;}
float dx=H(uv+vec2(tx.x,0))-H(uv-vec2(tx.x,0)),dy=H(uv+vec2(0,tx.y))-H(uv-vec2(0,tx.y));float cs=cos(ang),sn=sin(ang);vec2 gs=vec2(dx*cs-dy*sn,dx*sn+dy*cs)*6.;vec3 N=normalize(vec3(-gs,1.)),L=normalize(vec3(-lg,.9)),Hh=normalize(L+vec3(0,0,1));
gl_FragColor=vec4(c.rgb*(.28+1.1*max(dot(N,L),0.))+pow(max(dot(N,Hh),0.),36.)*shine*vec3(1.,.86,.6),c.a*al);}