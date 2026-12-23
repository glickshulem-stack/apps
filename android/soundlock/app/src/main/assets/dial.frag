precision highp float;precision highp sampler2D;
varying vec2 uv;uniform sampler2D n,b;uniform float mode;uniform vec2 lg;uniform float ang;
vec3 lite(vec3 b,float g,vec2 gr,float lit){float cs=cos(ang),sn=sin(ang);vec3 N=normalize(vec3(-(gr.x*cs-gr.y*sn),-(gr.x*sn+gr.y*cs),1.));vec3 L=normalize(vec3(-lg,.9)),H=normalize(L+vec3(0,0,1));float d=max(dot(N,L),0.)*lit,h=max(dot(N,H),0.);
return b*(.24+1.15*d)+g*lit*(pow(h,30.)*.55*vec3(1.,.86,.58)+pow(h,7.)*.10*vec3(1.,.8,.48));}
// The watch screen shows brass paler and pinker than it is drawn, so every colour is made a little deeper here; steel stays grey.
vec3 brass(vec3 c){c=max(c,0.);float k=smoothstep(.12,.40,1.-c.b/max(c.r,.004));return mix(pow(c,vec3(1.08))*vec3(.98,.97,.95),pow(c,vec3(1.08,1.05,1.24))*vec3(1.,1.02,.95),k);}
void main(){float r=length(uv-.5);if(mode>.5){gl_FragColor=vec4(0,0,0,.72*smoothstep(.252,.272,r));return;}
vec4 m=texture2D(n,uv);if(m.a<.003)discard;vec4 c=texture2D(b,uv);float cs=cos(ang),sn=sin(ang);vec2 lt=vec2(-lg.x*cs-lg.y*sn,lg.x*sn-lg.y*cs);float ll=length(lt);vec2 ld=lt/max(ll,.001);float tn=.75/max(ll,.05),lit=1.;
for(int k=1;k<=14;k++){float s=float(k)*.0016;lit=min(lit,1.-clamp((texture2D(n,uv+ld*s).z-m.z-s*tn)/.0014,0.,1.));}
gl_FragColor=vec4(brass(lite(c.rgb,c.a,m.xy,lit)),m.a);}