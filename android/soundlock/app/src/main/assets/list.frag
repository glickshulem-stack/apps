precision highp float;precision highp sampler2D;
// The sound list: one brass bar with the chosen name engraved in it.
varying vec2 uv;
float hs(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5);}
float ns(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hs(i),hs(i+vec2(1,0)),f.x),mix(hs(i+vec2(0,1)),hs(i+vec2(1,1)),f.x),f.y);}
uniform sampler2D n,b,s,b2,eg,sh;uniform float dep;uniform vec3 press;uniform float mode,time,fill,slosh;uniform vec2 lg;uniform float ang;uniform vec3 val,mc;
float ns0(float a){float i=floor(a),f=fract(a);f=f*f*(3.-2.*f);return mix(fract(sin(i*12.99)*4375.5),fract(sin((i+1.)*12.99)*4375.5),f);}
vec3 Lp(vec2 p){return normalize(vec3(-lg*330.-p*.55,250.));}
vec3 metal(vec3 a,float g,vec2 gr,vec2 p,float lit){vec3 N=normalize(vec3(-gr,1.)),L=Lp(p),V=normalize(vec3(-p*.35,420.)),H=normalize(L+V);float d=max(dot(N,L),0.),h=max(dot(N,H),0.);vec3 R=reflect(-V,N);vec2 up=-lg/max(length(lg),.05);
float e=dot(R.xy,up),q=dot(R.xy,vec2(up.y,-up.x));float env=.10+.95*smoothstep(-.10,.62,e+.10*q)+.55*smoothstep(.10,.0,abs(e+.13+.3*q))-.12*smoothstep(-.15,-.6,e);
vec3 f=a*(.10+.34*d*lit)+g*a*env*1.15*mix(.55,1.,lit);f+=g*lit*(a*1.5*pow(h,12.)+(a*1.2+.22)*pow(h,90.)*.8);return f;}
float E(vec2 p){return texture2D(eg,p/450.+.5).r*dep;}
float march(vec2 p,float z){vec2 l=-lg;float ll=length(l);vec2 d=l/max(ll,.01);float tn=.80/max(ll,.05),lit=1.;for(int k=1;k<=16;k++){float s=float(k)*.62;lit=min(lit,1.-clamp((texture2D(n,(p+d*s)/450.+.5).z-2.3*E(p+d*s)-z-s*tn)/.6,0.,1.));}return lit;}
void main(){vec2 p=(uv-.5)*450.;
if(mode>.5){vec4 q=texture2D(sh,uv);gl_FragColor=vec4(0.,0.,0.,.8*(mode>1.5?q.g:q.r));return;}
vec4 m=texture2D(n,uv);if(m.a<.003)discard;vec4 c=texture2D(b,uv);float en=E(p);m.xy-=2.3*vec2(E(p+vec2(.5,0.))-E(p-vec2(.5,0.)),E(p+vec2(0.,.5))-E(p-vec2(0.,.5)));m.z-=2.3*en;float ek=smoothstep(.4,.95,en);c.rgb=mix(c.rgb,vec3(.035,.022,.012),ek*.9);c.a*=1.-.9*ek;float lit=march(p,m.z);vec3 col=metal(c.rgb,c.a,m.xy,p,mix(.10,1.,lit));
gl_FragColor=vec4(pow(max(col,0.),vec3(.80)),m.a);}