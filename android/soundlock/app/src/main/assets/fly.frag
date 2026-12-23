precision highp float;precision highp sampler2D;
// The flight through the movement. kind: 0 gear, 1 shadow, 3 shaft, 4 the next screen at the end.
varying vec2 uv;varying vec3 P;
uniform sampler2D t;uniform vec3 U,V;uniform vec2 tx,lg;uniform float kind,shade,glow,al,lock;
const vec3 FAR=vec3(.060,.038,.018);
float H(vec2 u,float b){vec4 c=texture2D(t,u,b);return c.a*.7+dot(c.rgb,vec3(.3,.59,.11))*.35;}
float hs(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5);}
float ns(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hs(i),hs(i+vec2(1,0)),f.x),mix(hs(i+vec2(0,1)),hs(i+vec2(1,1)),f.x),f.y);}
vec3 light(vec3 a,float g,vec3 N){
 vec3 E=normalize(-P),L=vec3(-lg*260.,-30.)-P;float d=length(L);L/=d;
 float at=1./(1.+d*d/330000.);vec3 h=normalize(L+E);
 vec3 c=a*(.33+2.6*at*max(dot(N,L),0.))+g*at*vec3(1.,.84,.55)*(pow(max(dot(N,h),0.),26.)*1.5);
 vec3 R=reflect(-E,N);                                  // a warm window and a dark floor, seen in the metal
 c+=a*g*(1.5*smoothstep(.15,.75,-R.y+.3*R.x)*at+.35*at);
 c+=a*glow*vec3(1.,.72,.36)*max(dot(N,vec3(0,0,1)),0.)*.9;c*=vec3(1.05,.94,.84);return c*1.05/(1.+.55*max(c.r,max(c.g,c.b)));}
// The watch screen shows brass paler and pinker than it is drawn, so every colour is made a little deeper here; steel stays grey.
vec3 brass(vec3 c){c=max(c,0.);float k=smoothstep(.12,.40,1.-c.b/max(c.r,.004));return mix(pow(c,vec3(1.08))*vec3(.98,.97,.95),pow(c,vec3(1.08,1.05,1.24))*vec3(1.,1.02,.95),k);}
void main(){
 float z=P.z,near=smoothstep(4.,9.,z),fog=exp(-max(z-250.,0.)/560.);vec3 n=normalize(cross(U,V));if(dot(n,P)>0.)n=-n;
 vec3 a=normalize(U),b=normalize(V);
 if(kind>3.5){vec4 c=texture2D(t,vec2(uv.x,1.-uv.y));float r=length(uv-.5)*2.;gl_FragColor=vec4(c.rgb,smoothstep(1.,.985,r));return;}
 if(kind>2.5){float x=uv.x*2.-1.;vec3 N=normalize(a*x+n*sqrt(max(0.,1.-x*x)));vec3 c=light(vec3(.42,.37,.30)*(.9+.2*ns(vec2(uv.x*4.,uv.y*90.))),1.,N);gl_FragColor=vec4(brass(mix(FAR,c,fog)),near);return;}
 float soft=clamp(log2(150./z)*1.5,0.,4.);              // close to the eye it goes out of focus
 vec4 c=texture2D(t,uv,soft);if(z<330.){float q=mix(1.5,.6,smoothstep(40.,330.,z));vec2 o=tx*q;float l=max(soft,1.2*smoothstep(330.,60.,z));c=(texture2D(t,uv+o,l)+texture2D(t,uv-o,l)+texture2D(t,uv+vec2(o.x,-o.y),l)+texture2D(t,uv+vec2(-o.x,o.y),l))*.25;c.rgb/=max(c.a,.35)*.35+.65;c.a=mix(c.a,smoothstep(.22,.78,c.a),smoothstep(12.,40.,z));}
 if(kind>.5){gl_FragColor=vec4(0.,0.,0.,texture2D(t,uv,2.5).a*.5*fog);return;}
 if(c.a<.02)discard;
 vec3 N=n;if(shade>.95&&z<800.){float w=mix(2.,1.,smoothstep(60.,330.,z)),l=max(soft,1.2*smoothstep(330.,60.,z));vec2 tx=tx*w;float dx=H(uv+vec2(tx.x,0),l)-H(uv-vec2(tx.x,0),l),dy=H(uv+vec2(0,tx.y),l)-H(uv-vec2(0,tx.y),l);N=normalize(n-(a*dx+b*dy)*mix(1.0,3.4,smoothstep(40.,330.,z)));}
 if(lock>.5){                                           // a piece of the lock: exactly the light it has while locked (gear.frag)
  float close=mix(.22,1.,smoothstep(40.,330.,z));vec2 gs=vec2(0.);if(shade>.95){float w=mix(1.6,1.,smoothstep(60.,330.,z)),l=clamp(1.2*smoothstep(330.,60.,z),0.,2.);vec2 e=tx*w;
   gs=(a.xy*(H(uv+vec2(e.x,0),l)-H(uv-vec2(e.x,0),l))+b.xy*(H(uv+vec2(0,e.y),l)-H(uv-vec2(0,e.y),l)))*6./w*close;}
  vec3 M=normalize(vec3(-gs,1.)),L=normalize(vec3(-lg,.9)),h=normalize(L+vec3(0,0,1));
  gl_FragColor=vec4(brass((c.rgb*(.28+1.1*max(dot(M,L),0.))+pow(max(dot(M,h),0.),36.)*(lock-1.)*mix(.3,1.,close)*vec3(1.,.86,.6))*shade),c.a*near*al);return;}
 vec3 col=light(pow(c.rgb,vec3(1.15))*1.25,.9,N)*shade;gl_FragColor=vec4(brass(mix(FAR,col,fog)),c.a*near*al);}
