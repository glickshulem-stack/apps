precision highp float;precision highp sampler2D;
uniform sampler2D t;uniform vec2 tx,lg;uniform float ang,mode,shine,bump,al;varying vec2 uv;
float H(vec2 u){vec4 c=texture2D(t,u);return c.a*.7+dot(c.rgb,vec3(.3,.59,.11))*bump;}
// The watch screen shows brass paler and pinker than it is drawn, so every colour is made a little deeper here; steel stays grey.
vec3 brass(vec3 c){c=max(c,0.);float k=smoothstep(.12,.40,1.-c.b/max(c.r,.004));return mix(pow(c,vec3(1.08))*vec3(.98,.97,.95),pow(c,vec3(1.08,1.05,1.24))*vec3(1.,1.02,.95),k);}
void main(){vec4 c=texture2D(t,uv);if(mode>.5){gl_FragColor=vec4(0,0,0,c.a*.65);return;}
float dx=H(uv+vec2(tx.x,0))-H(uv-vec2(tx.x,0)),dy=H(uv+vec2(0,tx.y))-H(uv-vec2(0,tx.y));float cs=cos(ang),sn=sin(ang);vec2 gs=vec2(dx*cs-dy*sn,dx*sn+dy*cs)*6.;vec3 N=normalize(vec3(-gs,1.)),L=normalize(vec3(-lg,.9)),Hh=normalize(L+vec3(0,0,1));
gl_FragColor=vec4(brass(c.rgb*(.28+1.1*max(dot(N,L),0.))+pow(max(dot(N,Hh),0.),36.)*shine*vec3(1.,.86,.6)),c.a*al);}