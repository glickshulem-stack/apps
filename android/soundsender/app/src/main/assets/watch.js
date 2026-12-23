// The watch face of Sound Lock (same shaders), drawn live. The name on the arch can change.
window.makeWatch=(c,firstName,done)=>{let ready=false,setName,draw;const B=1200;
// letters along the arch; Hebrew runs right to left, long names get smaller and then end in dots
const arcName=(y,name)=>{const heb=/[\u0590-\u05ff]/,sp=1.5,R0=158.5,MAX=212;let t=name.trim();if(!t)return;
const width=q=>{y.font='bold '+size+'px '+F;return [...q].reduce((a,g)=>a+y.measureText(g).width+sp,0)};let size=29;while(size>19&&width(t)>MAX)size-=1;
if(width(t)>MAX){let g=[...t];while(g.length>1&&width(g.join('')+'…')>MAX)g.pop();t=g.join('').trimEnd()+'…'}
let ch=t.match(/\P{M}\p{M}*/gu)||[];if(heb.test(t)){const runs=t.match(/[A-Za-z0-9][A-Za-z0-9.,:'/-]*|[^A-Za-z0-9]/gu)||[];ch=[];let m='';for(const r of runs){if(/^\p{M}$/u.test(r)&&ch.length)ch[ch.length-1][0]+=r;else ch.push(/^[A-Za-z0-9]/.test(r)?[...r]:[{'(':')',')':'('}[r]||r])}ch=ch.reverse().flat()}
y.font='bold '+size+'px '+F;const W=ch.map(q=>y.measureText(q).width+sp),tot=W.reduce((a,b)=>a+b,0);let u=-tot/2;const rr=R0+(29-size)*.3;ch.forEach((q,i)=>{const a=(u+W[i]/2)/(R0+8);y.save();y.rotate(a);y.fillText(q,0,-rr);y.restore();u+=W[i]})};
const gl=c.getContext('webgl2',{alpha:false,antialias:false});gl.getExtension('EXT_color_buffer_float');gl.getExtension('OES_texture_float_linear');
const P=[['a',50,-44,-92,2,1,.0],['c',42,40,-97,2,-1,.2],['b',15,0,-134,3,-1,0],['f',19,-104,-74,3,-1,0],['e',21,98,-76,3,1,0],['g',50,-62,96,2,-1,.3],['d',62,46,112,2,1,.1],['h',30,-140,52,1,1,0],['b',24,134,60,3,-1,.4],['f',22,-22,160,3,1,0],['c',26,112,150,1,-1,0]].map(g=>({img:g[0],R:g[1],x:g[2],y:g[3],z:g[4],k:g[5]*50/g[1],a:g[6]}));
const vs=`attribute vec2 q;uniform vec2 pos;uniform float sz,ang;varying vec2 uv;void main(){uv=q*.5+.5;float c=cos(ang),s=sin(ang);vec2 p=vec2(q.x*c-q.y*s,q.x*s+q.y*c)*sz+pos;gl_Position=vec4(p.x/225.,-p.y/225.,0,1);}`;
const vb=`attribute vec2 q;varying vec2 uv;void main(){uv=q*.5+.5;gl_Position=vec4(q,0,1);}`;
const NO=`precision highp float;varying vec2 uv;
float hs(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5);}
float ns(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hs(i),hs(i+vec2(1,0)),f.x),mix(hs(i+vec2(0,1)),hs(i+vec2(1,1)),f.x),f.y);}
float pitm(vec2 q){return smoothstep(.80,.93,ns(q*120.+31.))*smoothstep(.5,.75,ns(q*13.+4.));}
float wear(vec2 q,float br){float a=ns(q*vec2(26.,420.)+vec2(q.y*160.,0.)),c2=ns(vec2(q.x*300.+q.y*240.,q.y*16.)+77.);
return br-pitm(q)*.0011-smoothstep(.88,.97,a)*.0006-smoothstep(.90,.97,c2)*.0005+(ns(q*150.)-.5)*.00022;}
vec3 brass(vec2 p){float pat=ns(p*9.+3.)*.6+ns(p*23.)*.4;vec3 b=vec3(.45,.365,.205)*mix(.66,1.12,pat)*(1.-.5*pitm(p));return mix(b,b*vec3(.72,.62,.55),smoothstep(.55,.8,ns(p*14.+9.))*.5);}
`;

const GEO=`
float rb(vec2 p,vec2 h,float r){vec2 d=abs(p)-h+r;return length(max(d,0.))+min(max(d.x,d.y),0.)-r;}
float wn(vec2 p){p.y+=24.;return min(min(rb(p-vec2(-78,0),vec2(32,25),3.),rb(p,vec2(32,25),3.)),rb(p-vec2(78,0),vec2(32,25),3.));}
float sring(vec2 p){return abs(length(p)-207.)-18.5;}
float sarc(vec2 p){float r=length(p),t=atan(p.x,-p.y);vec2 e=vec2(sin(.80),-cos(.80));float d=max(abs(r-168.)-23.,0.);float a=(abs(t)-.80)*r;return length(max(vec2(abs(r-168.)-19.,a-0.),0.))+min(max(abs(r-168.)-19.,a),0.)-4.;}
float sbr(vec2 p){float y=42.+12.*smoothstep(128.,176.,abs(p.x));return (abs(p.y+14.)-y)*.95;}
float splate(vec2 p){float b=max(sbr(p),length(p)-192.);return min(min(sring(p),sarc(p)),b);}
float sbt(vec2 p){return min(length(p-vec2(0,110))-47.,min(length(p-vec2(-103,91))-35.,length(p-vec2(103,91))-35.));}
float scr(vec2 p){return min(length(p-vec2(143,-14)),length(p+vec2(143,14)));}
`;
const BK=NO+GEO+`uniform sampler2D t,e;uniform float part;
float bev(float s,float w){float x=clamp(-s/w,0.,1.);return sqrt(1.-(1.-x)*(1.-x));}
float Z(vec2 p){float r=length(p),h=5.*bev(splate(p),3.2);h-=2.6*smoothstep(2.4,0.,wn(p));
h+=2.2*bev(sring(p),6.);h-=9.*smoothstep(10.9,9.5,abs(r-206.));
float sa=sarc(p);h+=1.2*bev(sa,2.5)*step(r,188.);
float b=sbt(p);if(b<0.)h=9.*bev(b,5.)-1.4*smoothstep(1.1,0.,abs(b+8.));
float d=scr(p);h+=1.6*bev(d-6.5,2.);vec2 q=p-vec2(sign(p.x)*143.,-14.);h-=1.8*smoothstep(1.1,.5,abs(q.x*.7+q.y*.71*sign(p.x)))*smoothstep(6.,5.2,d);
return h-2.3*texture2D(e,p/450.+.5).a;}
vec2 tc(vec2 p){if(sbt(p)<0.){float i=p.x<-50.?1.:p.x>50.?2.:0.;return p/330.+vec2(.31+i*.27,.2+i*.37);}if(length(p)>187.)return vec2(length(p)/330.,atan(p.y,p.x)*.62);return p/470.+.47;}
float lum(vec2 u){return dot(texture2D(t,fract(u)).rgb,vec3(.33));}
float F(vec2 p){return Z(p)+.16*lum(tc(p))+(ns(p*.03+7.)-.5)*.9+(ns(vec2(p.x*.06,p.y*2.6))-.5)*.035;}
void main(){vec2 p=(uv-.5)*450.;float ep=.45;float s=min(splate(p),sbt(p));float al=smoothstep(.35,-.35,s);
if(part<.5){gl_FragColor=vec4((F(p+vec2(ep,0))-F(p-vec2(ep,0)))/(2.*ep),(F(p+vec2(0,ep))-F(p-vec2(0,ep)))/(2.*ep),Z(p),al);return;}
vec3 b=pow(texture2D(t,fract(tc(p))).rgb,vec3(1.75));b=mix(vec3(dot(b,vec3(.35,.5,.15))),b,.86)*vec3(.98,1.0,.86);b*=mix(.62,1.08,smoothstep(.25,.7,ns(p*.017+9.)*.6+ns(p*.06+2.)*.4));float en=texture2D(e,uv).a;
float g=max(smoothstep(2.6,0.,abs(sbt(p))),max(smoothstep(2.,0.,abs(scr(p)-7.)),smoothstep(1.6,0.,abs(sbt(p)+8.))));g=max(g,smoothstep(2.6,.2,wn(p))*.6);g=max(g,.8*smoothstep(12.,10.6,abs(length(p)-206.)));
b*=1.-.6*g;b*=.8+.3*ns(p*.02+4.);b=mix(b,vec3(.035,.022,.012),smoothstep(.4,.95,en)*.9);gl_FragColor=vec4(b,(1.-.9*smoothstep(.4,.95,en))*(1.-.4*g));}`;
const WB=NO+`uniform sampler2D t,e;uniform float part;float lum(vec2 u){return dot(texture2D(t,fract(u)).rgb,vec3(.33));}
vec2 tc(vec2 p){return vec2(p.x/420.+.12,p.y/420.);}float F(vec2 p){return .16*lum(tc(p))+(ns(p*.055+3.)-.5)*.3-2.3*texture2D(e,p/vec2(70.,2400.)).a;}
void main(){vec2 p=uv*vec2(70.,2400.);float ep=.45;if(part<.5){gl_FragColor=vec4((F(p+vec2(ep,0))-F(p-vec2(ep,0)))/(2.*ep),(F(p+vec2(0,ep))-F(p-vec2(0,ep)))/(2.*ep),-2.3*texture2D(e,uv).a,1.);return;}
float en=texture2D(e,uv).a;gl_FragColor=vec4(mix(mix(vec3(dot(pow(texture2D(t,fract(tc(p))).rgb,vec3(1.75)),vec3(.35,.5,.15))),pow(texture2D(t,fract(tc(p))).rgb,vec3(1.75)),.86)*vec3(.98,1.0,.86),vec3(.035,.022,.012),smoothstep(.4,.95,en)*.9),1.-.9*smoothstep(.4,.95,en));}`;
const RT=NO+`uniform sampler2D n,b,s,b2;uniform float mode,time,fill,slosh;uniform vec2 lg;uniform float ang;uniform vec3 val,mc;`+GEO+`
float ns0(float a){float i=floor(a),f=fract(a);f=f*f*(3.-2.*f);return mix(fract(sin(i*12.99)*4375.5),fract(sin((i+1.)*12.99)*4375.5),f);}
vec3 Lp(vec2 p){return normalize(vec3(-lg*330.-p*.55,250.));}
vec3 metal(vec3 a,float g,vec2 gr,vec2 p,float lit){vec3 N=normalize(vec3(-gr,1.)),L=Lp(p),V=normalize(vec3(-p*.35,420.)),H=normalize(L+V);float d=max(dot(N,L),0.),h=max(dot(N,H),0.);vec3 R=reflect(-V,N);vec2 up=-lg/max(length(lg),.05);
float e=dot(R.xy,up),q=dot(R.xy,vec2(up.y,-up.x));float env=.10+.95*smoothstep(-.10,.62,e+.10*q)+.55*smoothstep(.10,.0,abs(e+.13+.3*q))-.12*smoothstep(-.15,-.6,e);
vec3 f=a*(.10+.34*d*lit)+g*a*env*1.15*mix(.55,1.,lit);f+=g*lit*(a*1.5*pow(h,12.)+(a*1.2+.22)*pow(h,90.)*.8);return f;}
float march(vec2 p,float z){vec2 l=-lg;float ll=length(l);vec2 d=l/max(ll,.01);float tn=.80/max(ll,.05),lit=1.;for(int k=1;k<=16;k++){float s=float(k)*.62;lit=min(lit,1.-clamp((texture2D(n,(p+d*s)/450.+.5).z-z-s*tn)/.6,0.,1.));}return lit;}
void main(){vec2 p=(uv-.5)*450.;
if(mode>.5){float a=0.;for(int i=0;i<12;i++){float t=float(i)*2.4,r=1.1*sqrt(float(i)+.5);vec2 q=p+r*vec2(cos(t),sin(t))*2.;a+=smoothstep(1.5,-1.5,mode>1.5?sbt(q):splate(q));}gl_FragColor=vec4(0,0,0,a/12.*.8);return;}
vec4 m=texture2D(n,uv);if(m.a<.003)discard;vec4 c=texture2D(b,uv);float lit=march(p,m.z);vec3 col=metal(c.rgb,c.a,m.xy,p,mix(.10,1.,lit));
if(sbt(p)>0.){float sh=smoothstep(5.,-3.,sbt(p-lg*7.));col*=1.-.6*sh;}
float w=wn(p);if(w<.8){float i=p.x<-39.?0.:p.x<39.?1.:2.;float v=i<.5?val.x:i<1.5?val.y:val.z;vec2 q=p-vec2((i-1.)*78.,-24.);vec2 su=vec2(q.x/70.+.5,(v+.5)/60.+q.y/2400.);vec4 g=texture2D(s,fract(su)),k=texture2D(b2,fract(su));
vec2 tl=-lg/.9;float l2=smoothstep(1.8,-2.6,wn(p+tl*6.5));vec2 l=-lg;float ll=length(l);vec2 dd=l/max(ll,.01);float tn=.8/max(ll,.05);for(int j=1;j<=5;j++){float s1=float(j)*.6;l2=min(l2,1.-clamp((texture2D(s,fract(su+dd*s1/vec2(70.,2400.))).z-g.z-s1*tn)/.6,0.,1.));}
float cu=q.y/25.;vec3 dr=metal(k.rgb,k.a,vec2(g.x,g.y+cu*.16),p,mix(.10,1.,l2));dr*=mix(.4,1.,smoothstep(0.,-5.,w))*(1.-.22*cu*cu);col=mix(dr,col,smoothstep(-.5,.5,w));}
float r=length(p),x=(r-206.)/9.7;if(abs(x)<1.05){vec2 dir=p/r;float th=atan(p.x,-p.y);th=th<0.?th+6.28318:th;float nz=sqrt(max(0.,1.-x*x));vec3 N=normalize(vec3(dir*x,nz+.02)),L=Lp(p),H=normalize(L+vec3(0,0,1));
float edge=fill*6.28318+(slosh*x*7.+1.5*sin(time*5.)*x-7.*(1.-nz))/206.;float liq=smoothstep(.9,-.9,(th-edge)*206.)*smoothstep(-.9,.9,th*206.-7.*(1.-nz));
vec2 up=-lg/max(length(lg),.05);float side=dot(dir,up)*x;
vec3 ch=texture2D(b,vec2(.5)+p*.93/450.).rgb;ch=vec3(.16,.105,.05)*(.35+.65*smoothstep(-.9,.9,-side));
float ca=pow(max(-side*.75+.35,0.),1.6);vec3 lq=mix(vec3(.10,.001,.006),vec3(1.05,.075,.03),clamp(ca*1.1,0.,1.));lq*=.42+.58*nz;lq+=vec3(.55,.02,.02)*pow(nz,5.)*.22;vec2 fp=vec2(th*206.-time*5.,(r-206.));vec2 wr=vec2(ns(fp*.055+time*.25),ns(fp*.055+20.-time*.2))*16.;float w1=ns((fp+wr)*vec2(.05,.10)),w2=ns((fp*1.2-wr*1.3)*vec2(.09,.15)+9.+time*.2);lq*=.45+.55*w1+.28*w2;lq+=vec3(.95,.16,.05)*pow(max(1.-abs(w1-w2)*2.6,0.),4.)*.20*nz*clamp(ca*1.6+.25,0.,1.);
for(int j=0;j<14;j++){float fj=float(j);float a=fract(.173*fj+time*(.010+.007*fract(fj*.37)));vec2 bp=vec2((th-a*fill*6.28318)*206.,(r-206.)-4.2*sin(fj*2.3+time*.9));float br=.7+1.6*fract(fj*.61)*fract(fj*.61),bd=length(bp);float inb=smoothstep(br+.35,br-.35,bd);lq=mix(lq,lq*.55,inb*smoothstep(br*.3,br,bd));lq+=vec3(1.,.55,.40)*inb*smoothstep(-.2,1.,dot(bp,-up)/br)*.55;lq+=vec3(1.,.9,.8)*smoothstep(.55,0.,length(bp-up*br*.5))*.9;}
float dm=(edge-th)*206.;lq*=1.-.55*smoothstep(3.2,1.4,dm);lq+=vec3(1.,.42,.30)*smoothstep(1.5,.9,dm)*(.35+.6*nz);

// liquid metal: one bright stream that slides across the round tube as the light goes round, so it never jumps sides
float al0=dot(dir,up);float rip=.10*sin(3.*th+time*.8)+.065*sin(7.*th-time*1.15+1.)+.035*sin(12.*th+time*1.7+2.);float wd=1.+.16*sin(5.*th-time*.9)+.10*sin(9.*th+time*1.3);
float cap=pow(smoothstep(9.,0.,dm),2.)+pow(smoothstep(8.,0.,th*206.),2.);
float x0=.42*al0+rip,tt=(x-x0);float at=abs(tt)/wd+cap*.75*(1.-.3*nz);
float br1=.80+.20*al0*al0+.12*(ns(p*.02-time*.1)-.5);
float sky=.13+1.0*br1*(1.-smoothstep(.14,.58,at))+.34*smoothstep(.62,.88,at)*(1.-smoothstep(.95,1.30,at))-.07*smoothstep(.74,.60,at)*smoothstep(.46,.58,at);
vec3 mt=mc*sky*(.42+.58*sqrt(nz))+vec3(.50,.35,.15)*smoothstep(.62,1.,abs(x))*.30;mt+=vec3(.35)*smoothstep(.16,.0,at);mt*=mix(.30,1.,smoothstep(1.02,.80,abs(x)));
vec3 tu=mix(ch,mt,liq);tu*=mix(.35,1.,smoothstep(1.02,.55,side))*mix(.55,1.,smoothstep(1.,.8,abs(x)));
float s9=(side-.50*max(dot(dir,up),-dot(dir,up)));float al=abs(dot(dir,up));tu+=(1.-liq)*vec3(1.,.96,.9)*(smoothstep(.13,.02,abs(x-.62*al0))*(.16+.42*al0*al0)+smoothstep(.10,0.,abs(x+.66*al0))*.07);tu+=vec3(.8,.66,.5)*pow(1.-nz,4.)*.13;
col=mix(col,tu,smoothstep(1.03,.95,abs(x)));}
gl_FragColor=vec4(pow(max(col,0.),vec3(.80)),m.a);}`;
const GF=`precision highp float;uniform sampler2D t;uniform vec2 tx,lg;uniform float ang,mode,shine,bump;varying vec2 uv;
float H(vec2 u){vec4 c=texture2D(t,u);return c.a*.7+dot(c.rgb,vec3(.3,.59,.11))*bump;}
void main(){vec4 c=texture2D(t,uv);if(mode>.5){gl_FragColor=vec4(0,0,0,c.a*.65);return;}
float dx=H(uv+vec2(tx.x,0))-H(uv-vec2(tx.x,0)),dy=H(uv+vec2(0,tx.y))-H(uv-vec2(0,tx.y));float cs=cos(ang),sn=sin(ang);vec2 gs=vec2(dx*cs-dy*sn,dx*sn+dy*cs)*6.;vec3 N=normalize(vec3(-gs,1.)),L=normalize(vec3(-lg,.9)),Hh=normalize(L+vec3(0,0,1));
gl_FragColor=vec4(c.rgb*(.28+1.1*max(dot(N,L),0.))+pow(max(dot(N,Hh),0.),36.)*shine*vec3(1.,.86,.6),c.a);}`;
function mk(v,f){const p=gl.createProgram();for(const [t,s] of [[gl.VERTEX_SHADER,v],[gl.FRAGMENT_SHADER,f]]){const o=gl.createShader(t);gl.shaderSource(o,s);gl.compileShader(o);if(!gl.getShaderParameter(o,gl.COMPILE_STATUS))console.log('SHADER',gl.getShaderInfoLog(o));gl.attachShader(p,o)}gl.bindAttribLocation(p,0,'q');gl.linkProgram(p);const U={};return {p,u:n=>U[n]??(U[n]=gl.getUniformLocation(p,n))}}
const b=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,b);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array([-1,-1,1,-1,-1,1,1,1]),gl.STATIC_DRAW);gl.enableVertexAttribArray(0);gl.vertexAttribPointer(0,2,gl.FLOAT,false,0,0);
const par=(w)=>{gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,gl.LINEAR);gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MAG_FILTER,gl.LINEAR);gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_S,gl.CLAMP_TO_EDGE);gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_T,w||gl.CLAMP_TO_EDGE)};
function tex(src,w){const T=gl.createTexture();gl.bindTexture(gl.TEXTURE_2D,T);gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,src);par(w);T.w=src.width;T.h=src.height;return T}
const bind=(i,T)=>{gl.activeTexture(gl.TEXTURE0+i);gl.bindTexture(gl.TEXTURE_2D,T);gl.activeTexture(gl.TEXTURE0)};
function bake(pr,sz,part,fl,ts,hz){hz=hz||sz;const T=gl.createTexture();gl.bindTexture(gl.TEXTURE_2D,T);if(fl)gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA16F,sz,hz,0,gl.RGBA,gl.HALF_FLOAT,null);else gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,sz,hz,0,gl.RGBA,gl.UNSIGNED_BYTE,null);par();
const f=gl.createFramebuffer();gl.bindFramebuffer(gl.FRAMEBUFFER,f);gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.COLOR_ATTACHMENT0,gl.TEXTURE_2D,T,0);gl.viewport(0,0,sz,hz);gl.disable(gl.BLEND);gl.useProgram(pr.p);gl.uniform1f(pr.u('part'),part);if(ts){bind(0,ts[0]);bind(1,ts[1]);gl.uniform1i(pr.u('t'),0);gl.uniform1i(pr.u('e'),1)}gl.drawArrays(gl.TRIANGLE_STRIP,0,4);gl.bindFramebuffer(gl.FRAMEBUFFER,null);gl.viewport(0,0,c.width,c.height);gl.enable(gl.BLEND);gl.blendFunc(gl.SRC_ALPHA,gl.ONE_MINUS_SRC_ALPHA);return T}

const load=s=>new Promise(r=>{const i=new Image();i.onload=()=>r(i);i.src=s});const TX={};let pg,pp;const F='"Liberation Serif",Georgia,serif';
(async()=>{for(const k of 'abcdefgh')TX[k]=tex(await load('G'+k+'.png'));TX.plate=tex(await load('plate.png'));const br=tex(await load('brass.jpg'),gl.REPEAT);gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_S,gl.REPEAT);
const engrave=name=>{const ec=document.createElement('canvas');ec.width=ec.height=B;const y=ec.getContext('2d');y.filter='blur('+1.8*B/1800+'px)';y.translate(B/2,B/2);y.scale(B/450,B/450);y.fillStyle=y.strokeStyle='#fff';y.textAlign='center';y.lineCap='round';
arcName(y,name);
for(const a of [-.70,.70]){y.beginPath();y.arc(Math.sin(a)*168,-Math.cos(a)*168,2.6,0,7);y.fill()}
y.font='bold 12.5px '+F;y.letterSpacing='.7px';['HOURS','MINUTES','SECONDS'].forEach((q,i)=>y.fillText(q,(i-1)*78,19));y.letterSpacing='0px';
y.fillRect(-18,88,13,44);y.fillRect(5,88,13,44);
for(const d of [-1,1]){y.save();y.translate(103*d,92);y.font='bold 25px '+F;y.fillText('15',0,9);y.scale(d,1);y.lineWidth=4;y.beginPath();y.arc(0,0,22,-Math.PI*.38,Math.PI*1.27);y.stroke();y.beginPath();y.moveTo(-9,-28);y.lineTo(-7,-12);y.lineTo(6,-21);y.closePath();y.restore();y.save();y.translate(103*d,92);y.scale(d,1);y.beginPath();const a0=Math.PI*1.27;const ax=22*Math.cos(a0),ay=22*Math.sin(a0);y.translate(ax,ay);y.rotate(a0+Math.PI/2);y.moveTo(-1,-6.5);y.lineTo(10,0);y.lineTo(-1,6.5);y.closePath();y.fill();y.restore()}
return ec};
const sc=document.createElement('canvas');sc.width=140;sc.height=4800;const z=sc.getContext('2d');z.filter='blur(.95px)';z.scale(2/3,2/3);z.fillStyle='#fff';z.font='bold 111px '+F;z.textAlign='center';for(let i=0;i<60;i++)z.fillText(String(i).padStart(2,'0'),105,i*120+60+37);const se=tex(sc);
const bk=mk(vb,BK),wb=mk(vb,WB);setName=n=>{const e=tex(engrave(n));for(const k of ['pn','pb'])if(TX[k])gl.deleteTexture(TX[k]);TX.pn=bake(bk,B,0,1,[br,e]);TX.pb=bake(bk,B,1,0,[br,e]);gl.deleteTexture(e)};setName(firstName);TX.wn=bake(wb,140,0,1,[br,se],4800);TX.wb=bake(wb,140,1,0,[br,se],4800);for(const T of [TX.wn,TX.wb]){gl.bindTexture(gl.TEXTURE_2D,T);par(gl.REPEAT)}
pg=mk(vs,GF);pp=mk(vs,RT);ready=true;done()})();
let G=[-.5,.5];function quad(p,x,y,r,a,mode){gl.uniform2f(p.u('pos'),x,y);gl.uniform1f(p.u('sz'),r);gl.uniform1f(p.u('ang'),a);gl.uniform2f(p.u('lg'),G[0],G[1]);gl.uniform1f(p.u('mode'),mode);gl.drawArrays(gl.TRIANGLE_STRIP,0,4)}
function gear(T,x,y,r,a,mode,shine,bump){bind(0,T);gl.uniform2f(pg.u('tx'),1/T.w,1/T.h);gl.uniform1f(pg.u('shine'),shine);gl.uniform1f(pg.u('bump'),bump);quad(pg,x,y,r,a,mode)}
draw=(gx,gy,A,val,fill,slosh,time)=>{G=[gx,gy];const D=Math.PI/180;gl.clearColor(0,0,0,1);gl.clear(gl.COLOR_BUFFER_BIT);gl.useProgram(pg.p);gl.uniform1i(pg.u('t'),0);gear(TX.plate,0,0,205,0,0,.22,.5);
for(const z of [1,2,3]){const h=3+z*3,q=P.filter(p=>p.z==z);for(const p of q)gear(TX[p.img],p.x+gx*h,p.y+gy*h,p.R,p.a+A*p.k*D,1,0,0);for(const p of q)gear(TX[p.img],p.x,p.y,p.R,p.a+A*p.k*D,0,.9,.35)}
gl.useProgram(pp.p);bind(0,TX.pn);bind(1,TX.pb);bind(2,TX.wn);bind(3,TX.wb);for(const [k,i] of [['n',0],['b',1],['s',2],['b2',3]])gl.uniform1i(pp.u(k),i);gl.uniform3f(pp.u('val'),...val);gl.uniform1f(pp.u('fill'),fill);gl.uniform1f(pp.u('slosh'),slosh);gl.uniform1f(pp.u('time'),time);gl.uniform3f(pp.u('mc'),.80,.83,.88);
quad(pp,gx*15,gy*15,225,0,1);quad(pp,gx*20,gy*20,225,0,2);quad(pp,0,0,225,0,0);
};

return {get ready(){return ready},name:n=>ready&&setName(n),draw:(...a)=>ready&&draw(...a)}};
