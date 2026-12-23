// Mercury pipe: one unbroken stream from the panel, down into the top of the watch and round its ring.
// Units are page pixels (1280 x 800). region = part of the page the canvas covers.
window.makePipe=(cv,brass,o)=>{
const gl=cv.getContext('webgl2',{premultipliedAlpha:true,antialias:false});
const {x,y,w,h,cx,cy,R,hw,x0,y0,b1}=o,rho=18,th0=Math.asin(rho/(R+rho)),by=cy-Math.sqrt((R+rho)**2-rho*rho);
const L1=cx-b1-x0,L2=L1+Math.PI/2*b1,L3=L2+by-(y0+b1),L4=L3+rho*(Math.PI/2-th0),L5=L4+R*(2*Math.PI-th0);
const f=n=>Number(n).toFixed(4);
const fs=`#version 300 es
precision highp float;in vec2 uv;out vec4 O;uniform sampler2D t;uniform float head,time;uniform vec2 dp;uniform vec2 lg;uniform float px;
const vec2 C=vec2(${f(cx)},${f(cy)});const float R=${f(R)},HW=${f(hw)},W0=12.5,L1=${f(L1)},L2=${f(L2)},L3=${f(L3)},L4=${f(L4)},L5=${f(L5)},PI=3.14159265;
const vec2 A1=vec2(${f(cx-b1)},${f(y0+b1)}),A2=vec2(${f(cx+rho)},${f(by)});
float hs(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5);}
float ns(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hs(i),hs(i+vec2(1,0)),f.x),mix(hs(i+vec2(0,1)),hs(i+vec2(1,1)),f.x),f.y);}
float wd(float s){return mix(W0,HW,smoothstep(L2+4.,L3+2.,s));}
// cross position (left of the flow = plus), distance along, left normal
void pick(inout vec4 b,inout float q,float c,float s,vec2 n){float k=abs(c)/wd(s);if(k<q){q=k;b=vec4(c,s,n);}}
vec4 path(vec2 p,bool ring){vec4 b=vec4(999.,0.,0.,-1.);float q=1e3;
if(p.x<=A1.x)pick(b,q,${f(y0)}-p.y,p.x-${f(x0)},vec2(0,-1));
vec2 d=p-A1;float l=length(d);if(d.x>=0.&&d.y<=0.)pick(b,q,l-${f(b1)},L1+${f(b1)}*atan(d.x,-d.y),d/l);
if(p.y>=A1.y&&p.y<=A2.y)pick(b,q,p.x-C.x,L2+p.y-A1.y,vec2(1,0));
d=p-A2;l=length(d);if(d.y>=0.&&d.x<=0.){float a=atan(d.y,-d.x);if(a<=PI*.5-${f(th0)})pick(b,q,${f(rho)}-l,L3+${f(rho)}*a,-d/l);}
if(ring){d=p-C;l=length(d);float a=atan(d.x,-d.y);bool wrap=a<${f(th0)};if(wrap)a+=2.*PI;if(!(q<1.&&a>5.))pick(b,q,l-R,L4+R*(a-${f(th0)}),d/l);}
return b;}
vec3 br(vec2 p){vec3 b=pow(texture(t,fract(p/900.)).rgb,vec3(1.55));return b;}
vec3 lit(vec3 a,vec3 N){vec3 L=normalize(vec3(-lg,.85)),H=normalize(L+vec3(0,0,1));vec2 up=-lg/length(lg);float d=max(dot(N,L),0.),e=dot(N.xy,up);
return a*(.20+.85*d)+a*1.1*smoothstep(.15,.75,e)*.7+(a+.18)*pow(max(dot(N,H),0.),40.)*.75-a*.22*smoothstep(-.2,-.9,e);}
float outer(vec2 p){vec4 q=path(p,false);if(q.x>900.)return 99.;float s=q.y,o=abs(q.x)-wd(s)-mix(8.,6.,smoothstep(L2,L3,s));
return o;}
float coll(vec4 q,out float a,out float hw2){float s=q.y;a=min(abs(s-${f(o.c0)})-9.,1e3);hw2=27.5;float c2=abs(s-(L3-${f(o.c1)}))-9.;if(c2<a){a=c2;hw2=26.5;}return max(a,abs(q.x)-hw2);}
// how deep inside the mercury this place is: the stream from the pipe, or (dp.y>0) a pool in the ring that starts at dp.y
float body(float s){float e=head-s+(s>L4+40.?40.*smoothstep(L5-12.,L5,head):0.);return dp.y>0.?min(e,s-dp.y):e;}
// a drop on its way to the pool: round in front, drawn out behind, shaded like a bead of liquid metal
vec4 drop(float x,float s,vec2 dir){float t=s-time*130.,k=floor(t/150.),r=(8.6+2.4*hs(vec2(k,7.)))*dp.x,v=t-k*150.-75.-34.*(hs(vec2(k,2.))-.5);
r*=wd(s)/W0*(1.+.05*sin(time*9.+k*2.));float ln=v>0.?1.12:1.9+.25*sin(time*6.+k),q=length(vec2(x,v/ln)),m=smoothstep(px,-px,q-r)*step(.1,dp.x)*smoothstep(L4+30.,L4+8.,s);if(m<=0.)return vec4(0);
vec2 n=vec2(x,v/ln)/r,w=dir*n.x+vec2(-dir.y,dir.x)*n.y;float z=sqrt(max(0.,1.-dot(n,n)));vec2 up=-lg/length(lg);float e=dot(w,up);
float sky=.16+.95*smoothstep(-.15,.55,e)*(1.-smoothstep(.62,.95,e))+.30*smoothstep(-.45,-.75,e)*z;sky*=.45+.55*z;
vec2 g=w-up*.42;return vec4(vec3(.80,.83,.88)*sky+vec3(.95)*exp(-dot(g,g)*26.)+vec3(.50,.35,.15)*smoothstep(.75,1.,length(n))*.18,m);}
// liquid metal, same recipe as the watch, plus swells that travel with the flow
vec4 merc(float u,float s,vec2 dir,float dm){float nz=sqrt(max(0.,1.-u*u));vec2 up=-lg/length(lg);float al0=dot(dir,up);
float g=s/183.;float edge=dm-wd(s)*.95*(1.-nz)+.9*sin(time*5.)*u;float m=smoothstep(-px,px,edge)*step(.5,head);
float fl=s*.034-time*2.6;float rip=.08*sin(3.*g+time*.8)+.06*sin(fl)+.045*sin(fl*2.3+1.)+.03*sin(12.*g-time*3.7+2.);float wi=1.+.13*sin(5.*g-time*.9)+.13*sin(fl*1.37+.6);
float cap=pow(smoothstep(9.,0.,dm),2.);float x0=.42*al0+rip,tt=u-x0,at=abs(tt)/wi+cap*.75*(1.-.3*nz);
float b1=.80+.20*al0*al0+.14*(ns(vec2(s*.03-time*2.2,3.))-.5);
float sky=.13+1.0*b1*(1.-smoothstep(.14,.58,at))+.34*smoothstep(.62,.88,at)*(1.-smoothstep(.95,1.30,at))-.07*smoothstep(.74,.60,at)*smoothstep(.46,.58,at);
vec3 mt=vec3(.80,.83,.88)*sky*(.42+.58*sqrt(nz))+vec3(.50,.35,.15)*smoothstep(.62,1.,abs(u))*.30;mt+=vec3(.35)*smoothstep(.16,.0,at);return vec4(mt*mix(.30,1.,smoothstep(1.02,.80,abs(u))),m);}
void main(){vec2 p=vec2(${f(x)},${f(y)})+vec2(uv.x,1.-uv.y)*vec2(${f(w)},${f(h)});float rr=length(p-C);
// soft shadow of the pipe on the bench
float sh=0.;for(int i=0;i<10;i++){float k=float(i),a=k*2.4;vec2 o=vec2(cos(a),sin(a))*1.6*sqrt(k+.5)*1.5;vec2 pp=p-lg*17.-o;sh+=smoothstep(2.,-2.,outer(pp));}
sh*=.1*.72*smoothstep(R+16.,R+22.,rr);
vec3 c=vec3(0);float al=sh;
vec4 q=path(p,true);float s=q.y,W=wd(s),u=q.x/W;vec2 dir=q.zw;float ring=smoothstep(L4-1.,L4+1.,s);
vec4 qp=path(p,false);float od=outer(p);float rd=abs(rr-R)-HW; // ring channel
// brass walls: rounded rims either side of the open channel, never across the ring's own channel
{float t0=wd(qp.y),wl=mix(8.,6.,smoothstep(L2,L3,qp.y)),k=(abs(qp.x)-t0)/wl;float m=smoothstep(px,-px,od)*smoothstep(-px,px,rd)*step(qp.x,900.)*step(R-HW,rr);
if(m>0.){k=clamp(k,0.,1.);float z=k*2.-1.;vec3 N=normalize(vec3(qp.zw*sign(qp.x)*z*.93,sqrt(max(1.-z*z*.86,0.))));vec3 b=lit(br(p*1.7+90.),N);b*=mix(.35,1.,smoothstep(0.,.16,k))*mix(.5,1.,smoothstep(1.,.86,k));c=mix(c,b,m);al=mix(al,1.,m);}}
// the channel and what runs in it
vec2 up=-lg/length(lg);float al0=dot(dir,up),side=al0*u;
float inp=smoothstep(1.+px/W,1.-px/W,abs(u));
{float m=inp*(1.-ring);vec3 ch=vec3(.115,.074,.036)*(.30+.75*smoothstep(-.9,.9,-side));ch*=mix(.3,1.,smoothstep(1.02,.55,side))*mix(.5,1.,smoothstep(1.,.78,abs(u)));
ch+=vec3(1.,.95,.88)*(smoothstep(.13,.02,abs(u-.62*al0))*(.10+.30*al0*al0)+smoothstep(.10,0.,abs(u+.66*al0))*.05);c=mix(c,ch,m);al=mix(al,1.,m);}
{vec4 r=merc(u,s,dir,body(s));float m=inp*r.a;vec3 mc=r.rgb;if(dp.x>.01){vec4 dq=drop(q.x,s,dir);dq.a*=inp;mc=mix(dq.rgb,mc,m/max(m+dq.a*(1.-m),1e-4));m=max(m,dq.a);}
// when the ring closes, its end melts into the stream that comes down the pipe
vec2 rd2=(p-C)/rr;float ra=atan(rd2.x,-rd2.y),ru=(rr-R)/HW;
if(head>L5-30.&&abs(ru)<1.&&ra<${f(th0)}&&ra>-.2&&s<=L4+1.){float e=L5+R*ra;vec4 z=merc(ru,e,rd2,head+40.*smoothstep(L5-12.,L5,head)-e);float k=max(smoothstep(.15,-.85,u),1.-m)*z.a;mc=mix(mc,z.rgb,k);m=max(m,k);}
if(m>0.){c=mix(c,mc,m);al=mix(al,1.,m);}}
// two brass collars
{float a,h2;float d=coll(qp,a,h2);float m=smoothstep(px,-px,d)*step(qp.x,900.);if(m>0.){float z=clamp(qp.x/h2,-1.,1.);vec2 tn=vec2(-qp.w,qp.z);float bev=smoothstep(-4.,0.,a)*sign(qp.y-(qp.y<L1*.5?${f(o.c0)}:L3-${f(o.c1)}));
vec3 N=normalize(vec3(qp.zw*z*.95+vec2(-qp.w,qp.z)*bev*.8,sqrt(1.-z*z*.9)));vec3 b=lit(br(p*1.4+300.),N);b*=mix(.45,1.,smoothstep(0.,-1.6,d));c=mix(c,b,m);al=mix(al,1.,m);}}
O=vec4(pow(max(c,0.),vec3(.80))*smoothstep(sh*.999,1.,al+1e-4),al);}`;
const vs=`#version 300 es
in vec2 q;out vec2 uv;void main(){uv=q*.5+.5;gl_Position=vec4(q,0,1);}`;
const P=gl.createProgram();for(const [k,s] of [[gl.VERTEX_SHADER,vs],[gl.FRAGMENT_SHADER,fs]]){const a=gl.createShader(k);gl.shaderSource(a,s);gl.compileShader(a);if(!gl.getShaderParameter(a,gl.COMPILE_STATUS))console.log('SHADER',gl.getShaderInfoLog(a));gl.attachShader(P,a)}gl.bindAttribLocation(P,0,'q');gl.linkProgram(P);gl.useProgram(P);
gl.bindBuffer(gl.ARRAY_BUFFER,gl.createBuffer());gl.bufferData(gl.ARRAY_BUFFER,new Float32Array([-1,-1,1,-1,-1,1,1,1]),gl.STATIC_DRAW);gl.enableVertexAttribArray(0);gl.vertexAttribPointer(0,2,gl.FLOAT,false,0,0);
gl.bindTexture(gl.TEXTURE_2D,gl.createTexture());gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,brass);gl.generateMipmap(gl.TEXTURE_2D);gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,gl.LINEAR_MIPMAP_LINEAR);
const U=n=>gl.getUniformLocation(P,n),uh=U('head'),ut=U('time'),ul=U('lg'),up=U('px'),ud=U('dp');gl.viewport(0,0,cv.width,cv.height);
return {pipe:L4,all:L5,draw(m,fill,time,gx=.5,gy=.55,drops=0,pool=0){const drip=drops>.001||pool>.0005;const sm=Math.max(0,Math.min(1,(pool-.97)/.03));gl.uniform2f(ud,drops,drip?L4-8-38*sm:0);gl.uniform1f(uh,drip?L4-8+pool*(L5-L4+8):fill>0?L4+fill*(L5-L4):m*L4);gl.uniform1f(ut,time);gl.uniform2f(ul,gx,gy);gl.uniform1f(up,.6*w/cv.width);gl.clearColor(0,0,0,0);gl.clear(gl.COLOR_BUFFER_BIT);gl.drawArrays(gl.TRIANGLE_STRIP,0,4)}}};
