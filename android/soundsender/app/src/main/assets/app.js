// The screen. The phone part (Java) sends the state with ui(...) and the list with videos(...); taps go back through App.
const $=id=>document.getElementById(id),A=window.App||{};
const clamp=(x,a=0,b=1)=>Math.max(a,Math.min(b,x));
for(const [x,y] of [['left',12],['right',12],['left',700],['right',700]]){const d=document.createElement('div');d.className='scr';d.style[x]='12px';d.style.top=y+'px';d.innerHTML='<i></i>';$('panel').append(d)}
let scale=1;const fit=()=>{scale=Math.min(innerWidth/1280,innerHeight/800);$('stage').style.transform=`scale(${scale}) translate(-50%,-50%)`};fit();addEventListener('resize',fit);

// gears: teeth counted from the photos, sized and phased so the teeth really mesh
const TE={a:[85,-1.52],b:[83,3],c:[85,.45],d:[92,3.12],e:[66,2.83],f:[48,2.33]},K=1.294;
const GS=[['a',690,262,-1],['e',712,446.7,0],['d',672,637.5,1],['c',1262,60,-1],['f',1225,219.8,3],['b',1265,652,-1],['f',1275,491.3,5]],PH=[];
GS.forEach(g=>{const [T,f]=TE[g[0]];if(g[3]<0)PH.push([0,1]);else{const q=GS[g[3]],[T1,f1]=TE[q[0]],al=Math.atan2(g[2]-q[2],g[1]-q[1]),P1=T1*(al-PH[g[3]][0])+f1;PH.push([(T*(al+Math.PI)+f-Math.PI+P1)/T,-PH[g[3]][1]*T1/T])}
const R=T*K,d=document.createElement('div');d.className='gear';d.style.cssText=`left:${g[1]-R}px;top:${g[2]-R}px;width:${2*R}px;height:${2*R}px`;d.innerHTML=`<img src="G${g[0]}.png">`;$('gs').append(d);if(PH.length<4)$('gs2').append(d.cloneNode(true))});
const wheels=[...document.querySelectorAll('#gs img')],wheels2=[...document.querySelectorAll('#gs2 img')];

const time=ms=>{const m=Math.round(ms/60000),h=Math.floor(m/60);return h?`${h} hr ${m%60} min`:m?`${m} min`:`${Math.max(1,Math.round(ms/1000))} sec`};
const mb=b=>b<1048576?'less than 1 MB':Math.round(b/1048576)+' MB';
let setOpen=false,form=false,picking=false,out=false,sel=new Set(),S={phase:'idle',paired:false,saved:0,total:0,ms:0,name:''},V=[];

// ---- picking: tick as many as you like, they all start together
let shown='';
window.videos=v=>{V=v;const ids=v.map(x=>x.id).join();if(ids!==shown){shown=ids;$('list').innerHTML='';for(const x of v){const r=document.createElement('div');r.className='row';r.innerHTML='<div class="th"></div><div class="nm en" dir="auto"></div><div class="ds en sm"></div><div class="ck"><svg viewBox="0 0 24 24" fill="none" stroke="#20262c" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"><path d="M4 13l5 5L20 6"/></svg></div>';
const i=new Image();i.loading='lazy';i.onerror=()=>i.remove();i.src='thumb/'+x.id;r.firstChild.append(i);r.querySelector('.nm').textContent=x.name;if(/^[^A-Za-z]*[\u0590-\u05ff]/.test(x.name))r.querySelector('.ds').style.textAlign='right';r.onclick=()=>{if(out)return;sel.has(x.id)?sel.delete(x.id):sel.add(x.id);ticks()};$('list').append(r)}}
[...$('list').children].forEach((r,i)=>{r.querySelector('.ds').textContent=v[i].err||time(v[i].ms);r.classList.toggle('bad',!!(v[i].on&&v[i].err))});if(out&&!v.some(x=>x.on&&x.err))out=picking=false;ticks();show()};
const chosen=()=>V.filter(x=>x.on);
const leftOut=()=>!picking&&!form&&!setOpen&&S.phase!=='waiting'&&S.phase!=='sending'&&S.phase!=='pairing'&&V.some(x=>x.on&&x.err);
function ticks(){[...$('list').children].forEach((r,i)=>r.classList.toggle('on',!!V[i]&&sel.has(V[i].id)));const n=V.filter(x=>sel.has(x.id)).length;
$('al').textContent=S.noAccess&&!V.length?'Allow videos':n?`Add ${n===1?'1 video':n+' videos'}`:chosen().length?'Take all away':'Add videos';if(out)$('al').textContent='Try again';$('ad').classList.toggle('off',!out&&!(S.noAccess&&!V.length)&&!n&&!chosen().length)}
const pick=v=>{if(v&&(S.phase==='waiting'||S.phase==='sending'||S.phase==='pairing'))return;picking=v;out=false;if(v){sel=new Set(chosen().map(x=>x.id));$('list').scrollTop=0;ticks()}show()};
$('hop').onclick=()=>pick(true);$('bk').onclick=()=>pick(false);$('fi').onclick=()=>A.files();
// chosen in the file manager: ticked on top of what was ticked already
window.tick=ids=>{for(const x of ids.split(','))if(x)sel.add(x);if(!picking){const s=sel;pick(true);s.forEach(x=>sel.add(x))}$('list').scrollTop=0;ticks()};
// tapping the plate shows only the videos that were left out, with the reason
$('t').onclick=()=>{if(!leftOut())return;pick(true);out=picking;ticks();show()};
$('ad').onclick=()=>{if(S.noAccess&&!V.length)return A.allow();if(!sel.size&&!chosen().length)return;A.choose([...sel].join());pick(false)};

// ---- words
window.ui=s=>{S=s;show()};
function show(){const on=V.filter(x=>x.on&&!x.err),n=on.length,ready=on.every(x=>x.ready),busy=S.phase==='waiting'||S.phase==='sending',pair=S.phase==='pairing';
if(busy||pair)setOpen=form=picking=false;const home=!(pair||form||setOpen);$('stage').classList.toggle('home',home);$('panel').classList.toggle('wide',picking);$('panel').classList.toggle('out',out);$('fi').style.display=out?'none':'';$('t').classList.toggle('go',leftOut());$('hop').style.visibility=picking?'hidden':'';$('panel').style.display=home&&!picking?'none':'';$('hop').classList.toggle('off',busy);const set=setOpen;$('hd').textContent=pair?'Pair your watch':form?'Your hotspot':set?'Settings':out?'Left out':'Pick videos';$('set').style.display=set&&!form?'flex':'none';$('form').style.display=form?'flex':'none';$('hs').textContent=S.hotspot?S.hotspot:'Name and password not typed in yet';$('pair').style.display=pair?'flex':'none';$('foot').style.display=setOpen&&!form&&!pair?'':'none';
const msg=!picking?'':S.noAccess?'Sound Sender needs to see the videos on this tablet.':V.length?'':'No videos on this tablet yet.';
$('list').style.display=!picking||msg?'none':'';$('msg').style.display=msg?'flex':'none';$('msg').textContent=msg;
$('ag').textContent=S.paired?'Your watch is paired. Tap to pair again':'Needed once, before the first sound';$('ver').textContent='Version '+(S.version||'');
if(pair){const c=S.code||[];if($('code').dataset.c!==c.join()){$('code').dataset.c=c.join();$('code').innerHTML=c.map(x=>`<div class="en">${x}</div>`).join('')}$('left').textContent=S.left>0?`${Math.floor(S.left/60)}:${String(S.left%60).padStart(2,'0')} left`:''}
const bad=V.filter(x=>x.on&&x.err),done=on.filter(x=>x.ready).length;let a,b,l,off=false;const what=n===1?'1 video':n+' videos',size=on.reduce((q,x)=>q+(x.bytes||0),0);
if(pair){[a,b]=S.step==='here'?['The watch is here','Checking the numbers']:S.step==='wrong'?['Wrong numbers','Turn in these 4 on the watch again']:['Waiting for the watch','Its Wi-Fi is not needed for this'];l='Cancel'}
else if(form){a='The watch needs these';b='It gets them when you pair';l='Next'}
else if(S.phase==='sending'&&S.stuck){a='The watch gets nothing';const m=x=>Math.round(x/1048576);b=`${m(S.given)} MB sent, ${m(S.saved)} MB arrived, try ${S.tries}`;l='Stop'}
else if(S.phase==='sending'){a='Sending '+S.name;b=`${Math.round(S.saved/1048576)} of ${mb(S.total)}, sound only`;l='Stop'}
else if(S.phase==='waiting'&&S.apOff){a='No Wi-Fi yet';b='Turn on the hotspot or join a Wi-Fi';l='Stop'}
else if(S.phase==='waiting'){a=S.link?'Open Get sounds on the watch':'Getting ready';b=S.link?S.where==='wifi'?'It must be on the same Wi-Fi as this tablet':S.where==='hotspot'?'It joins your hotspot by itself':'It starts by itself':'Taking the sound out of the video';l='Stop'}
else if(S.phase==='done'){a='All sent';b=S.count===1?`${S.name} is on your watch`:`${S.count} sounds are on your watch`;l='Send sound';off=!n}
else if(!S.paired){a='No watch yet';b='Pair it once, then it stays paired';l='Pair the watch'}
else if(S.apOff){a='No Wi-Fi yet';b='Turn on the hotspot or join a Wi-Fi';l='Hotspot'}
else if(n&&!ready){a=`Taking out the sound, ${S.percent||0}%`;b=`${done} of ${n} ${done===1?'is':'are'} ready`+(S.togo>=0?S.togo<60?', less than a minute left':`, about ${time(S.togo*1000)} left`:'');l='Send sound';off=true}
else if(!n&&bad.length){a='Nothing to send';b=`${bad.length===1?'1 video was':bad.length+' videos were'} left out. Tap to see why`;l='Send sound';off=true}
else{a=n?'Ready to send':'Pick a video';b=n?`${what}, ${mb(size)}`+(bad.length?`. ${bad.length} left out, tap here`:''):'Only the sound goes to the watch';l='Send sound';off=!n}
if(S.error&&!busy&&!pair&&!form){a=S.error[0];b=S.error[1]}
$('t1').textContent=a;$('t2').textContent=b;$('bl').textContent=l;$('bt').classList.toggle('off',off);wake()}
$('bt').onclick=()=>{if(S.phase==='pairing')A.cancelPair();else if(form)next();else if(S.phase==='waiting'||S.phase==='sending')A.stop();else if(!S.paired)pairNow();else if(S.apOff)A.hotspotSettings();else if(V.some(x=>x.on&&!x.err)&&V.every(x=>!x.on||x.err||x.ready))A.send()};
$('browse').onclick=()=>settings(false);$('again').onclick=()=>pairNow();$('hot').onclick=()=>openForm();
// name and password of the hotspot, typed once
const openForm=()=>{form=true;$('hn').value=S.hotspot||S.guess||'';$('hp').value='';$('bad').textContent='';show()};
const pairNow=()=>S.typed||S.hotspot?A.pair():openForm();
const next=()=>{const n=$('hn').value.trim(),p=$('hp').value;const bad=!n&&!p?'':!n?'The name is missing':new TextEncoder().encode(n).length>32?'This name is too long':p.length<8?'A password has at least 8 letters':'';$('bad').textContent=bad;if(bad)return;document.activeElement.blur();form=setOpen=false;A.hotspot(n,p);show()};
// the keyboard covers the lower half, so the page moves up while typing
for(const i of [$('hn'),$('hp')]){i.onfocus=()=>document.body.classList.add('typing');i.onblur=()=>document.body.classList.remove('typing')}
$('hn').onkeydown=e=>{if(e.key==='Enter')$('hp').focus()};$('hp').onkeydown=e=>{if(e.key==='Enter')next()};
window.back=()=>{if(picking){pick(false);return true}if(form){form=false;show();return true}if(setOpen){settings(false);return true}return false};$('ref').onclick=()=>{A.refresh();settings(false)};
// the middle gear is the settings button: it gives the whole train a push
const settings=v=>{form=false;if(S.phase==='waiting'||S.phase==='sending'||S.phase==='pairing')return;setOpen=v;M.sp=v?1.6:-1.6;show()};$('cog').onclick=()=>settings(!setOpen);

// ---- the moving parts: they run only while something moves
let pipe,watch,face='',M={a:0,sp:0,m:0,fl:0,fv:0,sh:0,t:0,p:0,d:0,dr:0},last=0,on=false,calm=0;
const taking=()=>S.phase!=='waiting'&&S.phase!=='sending'&&S.phase!=='pairing'&&V.some(x=>x.on&&!x.err&&!x.ready);
const faceName=()=>{const k=V.filter(x=>x.on&&!x.err&&!x.ready).length;return taking()&&k>1?k+' videos left':taking()&&S.work?S.work:S.phase==='sending'||S.phase==='done'?S.name||'':(V.find(x=>x.on&&!x.err)||{}).name||'Sound Lock'};
function step(dt){const run=S.phase==='sending',full=S.phase==='done',flow=run||full;M.t+=dt;
const take=taking();
// taking the sound out: the time runs down to nothing, and drops of mercury fill the ring with the percentage
const left=take?S.sound||0:0;if(take&&!M.p)M.p=left;M.p+=(left-M.p)*(1-Math.exp(-dt*2.5));if(!take&&M.p<900)M.p=0;
M.dr=clamp(M.dr+(take?dt:-dt)*1.5);const pool=M.m>0?0:take?(S.percent||0)/100:!flow&&S.phase==='idle'&&V.some(x=>x.on&&x.ready)?1:0;
M.d+=clamp((pool-M.d)*(1-Math.exp(-dt*2.2)),-dt*1.1,dt*.6);if(Math.abs(pool-M.d)<.002)M.d=pool;
M.sp+=((run||take?1:0)-M.sp)*(1-Math.exp(-dt*2.8));M.a+=M.sp*.63*dt;
// first the pipe fills, then the ring follows what the watch has really saved
if(flow&&!M.d&&!M.dr)M.m=Math.min(1,M.m+dt/1.2);
const goal=!flow?0:M.m<1?0:full?1:S.total?clamp(S.saved/S.total)*.995:0,W=3.2;M.fv+=((goal-M.fl)*W*W-2*W*M.fv)*dt;M.fl=clamp(M.fl+M.fv*dt);if(full&&M.fl>.997){M.fl=1;M.fv=0}
if(!flow){M.fl=Math.max(0,M.fl-dt*1.2);if(M.fl<=.001){M.fl=0;M.fv=0;M.m=Math.max(0,M.m-dt/.7)}}
return Math.abs(M.sp)>.004||flow&&(M.m<1||M.fl<1)||!flow&&M.m>0||run||take||M.p>0||M.dr>0||M.d!==pool}
function paint(){wheels.forEach((d,i)=>d.style.transform=`rotate(${PH[i][0]+PH[i][1]*M.a}rad)`);wheels2.forEach((d,i)=>d.style.transform=wheels[i].style.transform);
if(pipe)pipe.draw(M.m,M.fl>.0005?M.fl:0,M.t%600,.5,.55,M.dr,M.d);
if(watch&&watch.ready){const f=faceName();if(f!==face){face=f;watch.name(f)}const T=M.p>0&&!M.fl?M.p/1000:M.fl*(S.ms||0)/1000,h=T/3600|0,m=(T/60|0)%60,s=T%60;watch.draw(.5,.55,M.a*70,[h,m,M.fl>=1?Math.floor(s):s],0,0,0)}}
function frame(now){const dt=Math.min(.05,(now-last)/1000||.016);last=now;const moving=step(dt);paint();calm=moving?0:calm+1;if(calm<4)requestAnimationFrame(frame);else on=false}
function wake(){calm=0;if(!on&&pipe){on=true;last=performance.now();requestAnimationFrame(frame)}}
window.test={pick,settings,openForm,M,step,paint};
function gl(){const old=$('pc'),c=old.cloneNode();old.replaceWith(c);const q=Math.min(2,Math.max(1,(devicePixelRatio||1)*scale));c.width=680*q;c.height=570*q;c.addEventListener('webglcontextlost',()=>location.reload());pipe=makePipe(c,brass,{x:560,y:34,w:680,h:570,cx:1015,cy:384,R:183.1,hw:8.7,x0:560,y0:84,b1:47,c0:46,c1:20});
$('w').addEventListener('webglcontextlost',()=>location.reload());face=faceName();watch=makeWatch($('w'),face,()=>{wake();window.ready=1})}
const brass=new Image();brass.onload=()=>document.fonts.load('700 30px "Liberation Serif"').then(()=>{gl();if(A.ready)A.ready()});brass.src='brass.jpg';show();
