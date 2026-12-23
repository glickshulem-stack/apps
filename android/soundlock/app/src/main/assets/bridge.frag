precision highp float;precision highp sampler2D;
varying vec2 uv;uniform sampler2D n,b,s,b2;uniform float mode;uniform vec3 val;float rb(vec2 p,vec2 h,float r){vec2 d=abs(p)-h+r;return length(max(d,0.))+min(max(d.x,d.y),0.)-r;}
float wn(vec2 p){return min(min(rb(p-vec2(-51,0),vec2(20.5,20.),3.),rb(p,vec2(20.5,20.),3.)),rb(p-vec2(51,0),vec2(20.5,20.),3.));}
float pl(vec2 p){float y=31.+13.*smoothstep(78.,112.,abs(p.x));return (abs(p.y)-y)*.96;}uniform vec2 lg;uniform float ang;
vec3 lite(vec3 b,float g,vec2 gr,float lit){float cs=cos(ang),sn=sin(ang);vec3 N=normalize(vec3(-(gr.x*cs-gr.y*sn),-(gr.x*sn+gr.y*cs),1.));vec3 L=normalize(vec3(-lg,.9)),H=normalize(L+vec3(0,0,1));float d=max(dot(N,L),0.)*lit,h=max(dot(N,H),0.);
return b*(.24+1.15*d)+g*lit*(pow(h,30.)*.55*vec3(1.,.86,.58)+pow(h,7.)*.10*vec3(1.,.8,.48));}
// The watch screen shows brass paler and pinker than it is drawn, so every colour is made a little deeper here; steel stays grey.
vec3 brass(vec3 c){c=max(c,0.);float k=smoothstep(.12,.40,1.-c.b/max(c.r,.004));return mix(pow(c,vec3(1.08))*vec3(.98,.97,.95),pow(c,vec3(1.08,1.05,1.24))*vec3(1.,1.02,.95),k);}
void main(){vec2 p=(uv-.5)*256.;if(mode>.5){gl_FragColor=vec4(0,0,0,.75*smoothstep(5.,-5.,pl(p))*smoothstep(125.,119.,length(p)));return;}
vec4 m=texture2D(n,uv);if(m.a<.003)discard;vec4 c=texture2D(b,uv);float w=wn(p);vec3 col=lite(c.rgb,c.a,m.xy,1.);
if(w<.8){int i=p.x<-25.5?0:p.x<25.5?1:2;float v=i==0?val.x:i==1?val.y:val.z;vec2 q=p-vec2(float(i-1)*51.,0.);vec2 toL=-lg/.9;
float R=114.6,a=asin(clamp(q.y/R,-1.,1.));vec2 su=vec2((float(i)*47.+23.5+q.x)/141.,fract((v+.5)/24.+a/6.28318));
vec4 g=texture2D(s,su),k=texture2D(b2,su);float dep=3.2+R*(1.-cos(a));float lit=smoothstep(1.4,-2.2,wn(p+toL*dep));
vec3 dr=lite(k.rgb,k.a,vec2(g.x,g.y+tan(a)*1.5),mix(.12,1.,lit));dr*=mix(.45,1.,smoothstep(0.,-3.2,w));
float sd=20.5-abs(q.x);col=mix(dr,col,smoothstep(-.5,.5,w));}
gl_FragColor=vec4(brass(col),m.a);}