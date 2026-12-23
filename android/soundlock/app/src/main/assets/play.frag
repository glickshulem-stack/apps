precision highp float;precision highp sampler2D;
// The playing screen: brass plates, number wheels, mercury ring. Shape and colour come from ready-made pictures.
varying vec2 uv;
float hs(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5);}
float ns(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hs(i),hs(i+vec2(1,0)),f.x),mix(hs(i+vec2(0,1)),hs(i+vec2(1,1)),f.x),f.y);}
uniform sampler2D n,b,s,b2,eg,sh;uniform float dep;uniform vec3 press;uniform float mode,time,fill,slosh;uniform vec2 lg;uniform float ang;uniform vec3 val,mc;
float rb(vec2 p,vec2 h,float r){vec2 d=abs(p)-h+r;return length(max(d,0.))+min(max(d.x,d.y),0.)-r;}
float wn(vec2 p){p.y+=24.;return min(min(rb(p-vec2(-78,0),vec2(32,25),3.),rb(p,vec2(32,25),3.)),rb(p-vec2(78,0),vec2(32,25),3.));}
float sring(vec2 p){return abs(length(p)-207.)-18.5;}
float sarc(vec2 p){float r=length(p),t=atan(p.x,-p.y);vec2 e=vec2(sin(.80),-cos(.80));float d=max(abs(r-168.)-23.,0.);float a=(abs(t)-.80)*r;return length(max(vec2(abs(r-168.)-19.,a-0.),0.))+min(max(abs(r-168.)-19.,a),0.)-4.;}
float sbr(vec2 p){float y=42.+12.*smoothstep(128.,176.,abs(p.x));return (abs(p.y+14.)-y)*.95;}
float splate(vec2 p){float b=max(sbr(p),length(p)-192.);return min(min(sring(p),sarc(p)),b);}
float sbt(vec2 p){return min(length(p-vec2(0,110))-47.,min(length(p-vec2(-103,91))-35.,length(p-vec2(103,91))-35.));}
float scr(vec2 p){return min(length(p-vec2(143,-14)),length(p+vec2(143,14)));}

float ns0(float a){float i=floor(a),f=fract(a);f=f*f*(3.-2.*f);return mix(fract(sin(i*12.99)*4375.5),fract(sin((i+1.)*12.99)*4375.5),f);}
vec3 Lp(vec2 p){return normalize(vec3(-lg*330.-p*.55,250.));}
vec3 metal(vec3 a,float g,vec2 gr,vec2 p,float lit){vec3 N=normalize(vec3(-gr,1.)),L=Lp(p),V=normalize(vec3(-p*.35,420.)),H=normalize(L+V);float d=max(dot(N,L),0.),h=max(dot(N,H),0.);vec3 R=reflect(-V,N);vec2 up=-lg/max(length(lg),.05);
float e=dot(R.xy,up),q=dot(R.xy,vec2(up.y,-up.x));float env=.10+.95*smoothstep(-.10,.62,e+.10*q)+.55*smoothstep(.10,.0,abs(e+.13+.3*q))-.12*smoothstep(-.15,-.6,e);
vec3 f=a*(.10+.34*d*lit)+g*a*env*1.15*mix(.55,1.,lit);f+=g*lit*(a*1.5*pow(h,12.)+(a*1.2+.22)*pow(h,90.)*.8);return f;}
float E(vec2 p){return texture2D(eg,p/450.+.5).r*dep;}
float march(vec2 p,float z){vec2 l=-lg;float ll=length(l);vec2 d=l/max(ll,.01);float tn=.80/max(ll,.05),lit=1.;for(int k=1;k<=16;k++){float s=float(k)*.62;lit=min(lit,1.-clamp((texture2D(n,(p+d*s)/450.+.5).z-2.3*E(p+d*s)-z-s*tn)/.6,0.,1.));}return lit;}
// The watch screen shows brass paler and pinker than it is drawn, so every colour is made a little deeper here; steel stays grey.
vec3 brass(vec3 c){c=max(c,0.);float k=smoothstep(.12,.40,1.-c.b/max(c.r,.004));return mix(pow(c,vec3(1.08))*vec3(.98,.97,.95),pow(c,vec3(1.08,1.05,1.24))*vec3(1.,1.02,.95),k);}
void main(){vec2 p=(uv-.5)*450.;
if(mode>.5){vec4 q=texture2D(sh,uv);gl_FragColor=vec4(0.,0.,0.,.8*(mode>1.5?q.g:q.r));return;}
vec4 m=texture2D(n,uv);if(m.a<.003)discard;vec4 c=texture2D(b,uv);float en=E(p);m.xy-=2.3*vec2(E(p+vec2(.5,0.))-E(p-vec2(.5,0.)),E(p+vec2(0.,.5))-E(p-vec2(0.,.5)));m.z-=2.3*en;float ek=smoothstep(.4,.95,en);c.rgb=mix(c.rgb,vec3(.035,.022,.012),ek*.9);c.a*=1.-.9*ek;float lit=march(p,m.z);vec3 col=metal(c.rgb,c.a,m.xy,p,mix(.10,1.,lit));
if(sbt(p)>0.){float sh=smoothstep(5.,-3.,sbt(p-lg*7.));col*=1.-.6*sh;}
float w=wn(p);if(w<.8){float i=p.x<-39.?0.:p.x<39.?1.:2.;float v=i<.5?val.x:i<1.5?val.y:val.z;vec2 q=p-vec2((i-1.)*78.,-24.);vec2 su=vec2(q.x/70.+.5,(v+.5)/60.+q.y/2400.);vec4 g=texture2D(s,fract(su)),k=texture2D(b2,fract(su));
vec2 tl=-lg/.9;float l2=smoothstep(1.8,-2.6,wn(p+tl*6.5));vec2 l=-lg;float ll=length(l);vec2 dd=l/max(ll,.01);float tn=.8/max(ll,.05);for(int j=1;j<=5;j++){float s1=float(j)*.6;l2=min(l2,1.-clamp((texture2D(s,fract(su+dd*s1/vec2(70.,2400.))).z-g.z-s1*tn)/.6,0.,1.));}
float cu=q.y/25.;vec3 dr=metal(k.rgb,k.a,vec2(g.x,g.y+cu*.16),p,mix(.10,1.,l2));dr*=mix(.4,1.,smoothstep(0.,-5.,w))*(1.-.22*cu*cu);col=mix(dr,col,smoothstep(-.5,.5,w));}
col=brass(pow(max(col,0.),vec3(.80)));float r=length(p),x=(r-206.)/9.7;if(abs(x)<1.05){vec2 dir=p/r;float th=atan(p.x,-p.y);th=th<0.?th+6.28318:th;float nz=sqrt(max(0.,1.-x*x));vec3 N=normalize(vec3(dir*x,nz+.02)),L=Lp(p),H=normalize(L+vec3(0,0,1));
float edge=fill*6.28318+(slosh*x*7.+1.5*sin(time*5.)*x-7.*(1.-nz))/206.;float liq=smoothstep(.9,-.9,(th-edge)*206.)*smoothstep(-.9,.9,th*206.-7.*(1.-nz));
vec2 up=-lg/max(length(lg),.05);float side=dot(dir,up)*x;
vec3 ch=vec3(.16,.105,.05)*(.35+.65*smoothstep(-.9,.9,-side));
float dm=(edge-th)*206.;// liquid metal: one bright stream that slides across the round tube as the light goes round, so it never jumps sides
float al0=dot(dir,up);float rip=.10*sin(3.*th+time*.8)+.065*sin(7.*th-time*1.15+1.)+.035*sin(12.*th+time*1.7+2.);float wd=1.+.16*sin(5.*th-time*.9)+.10*sin(9.*th+time*1.3);
float cap=pow(smoothstep(9.,0.,dm),2.)+pow(smoothstep(8.,0.,th*206.),2.);
float x0=.42*al0+rip,tt=(x-x0);float at=abs(tt)/wd+cap*.75*(1.-.3*nz);
float br1=.80+.20*al0*al0+.12*(ns(p*.02-time*.1)-.5);
float sky=.13+1.0*br1*(1.-smoothstep(.14,.58,at))+.34*smoothstep(.62,.88,at)*(1.-smoothstep(.95,1.30,at))-.07*smoothstep(.74,.60,at)*smoothstep(.46,.58,at);
vec3 mt=mc*sky*(.42+.58*sqrt(nz))+vec3(.50,.35,.15)*smoothstep(.62,1.,abs(x))*.30;mt+=vec3(.35)*smoothstep(.16,.0,at);mt*=mix(.30,1.,smoothstep(1.02,.80,abs(x)));
vec3 tu=mix(ch,mt,liq);tu*=mix(.35,1.,smoothstep(1.02,.55,side))*mix(.55,1.,smoothstep(1.,.8,abs(x)));
tu+=(1.-liq)*vec3(1.,.96,.9)*(smoothstep(.13,.02,abs(x-.62*al0))*(.16+.42*al0*al0)+smoothstep(.10,0.,abs(x+.66*al0))*.07);tu+=vec3(.8,.66,.5)*pow(1.-nz,4.)*.13;
col=mix(col,pow(max(tu,0.),vec3(.80)),smoothstep(1.03,.95,abs(x)));}   // the mercury stays silver
if(sbt(p)<0.)col*=1.-.24*(p.x<-50.?press.x:p.x>50.?press.z:press.y);
gl_FragColor=vec4(col,m.a);}