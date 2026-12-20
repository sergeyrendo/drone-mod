// node blockbench/skyEngine.mjs <directory of CC0 HQ MP3 files> [path-to-ffmpeg]
// Source pages and credits are in README.md. The game only needs the baked Oggs.
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {mkdirSync} from 'node:fs';
import {join} from 'node:path';

const dir=process.argv[2];
if (!dir) throw Error("Supply the source sample directory");
const out=new URL('../src/main/resources/assets/kvn/sounds/sky/',import.meta.url);
mkdirSync(out,{recursive:true});
const hz=48000, tau=Math.PI*2;
const pcm=['-f','f32le','-ar',String(hz),'-ac','1'];
function ff(args,input) {
    const r=spawnSync(process.argv[3]||'ffmpeg',['-y','-v','error',...args],
        {input,windowsHide:true,maxBuffer:12*1024*1024});
    if (r.error || r.status!==0) throw r.error || Error(r.stderr.toString());
    return r.stdout;
}

function read(id,start,duration,filter,level) {
    const data=ff(['-ss',String(start),'-t',String(duration),'-i',join(dir,id+'-hq.mp3'),
        '-af',filter,...pcm,'pipe:1']);
    const a=new Float32Array(data.buffer,data.byteOffset,data.length/4);
    if (a.length<Math.round(duration*hz)-1) throw Error('Missing samples in '+id);
    const gain=level/Math.sqrt(a.reduce((s,x)=>s+x*x,0)/a.length);
    for (let i=0;i<a.length;i++) a[i]*=gain;
    return a;
}

// Overlap the end with the head. The final output sample immediately precedes
// the first one in the recording. Crossfade before encoding to avoid a click.
function loop(a,seconds=0.38) {
    const n=Math.round(seconds*hz), b=a.slice(n);
    for (let i=0;i<n;i++) {
        const k=i/(n-1)*Math.PI/2;
        b[b.length-n+i]=b[b.length-n+i]*Math.cos(k)+a[i]*Math.sin(k);
    }
    return b;
}

// Two five-cylinder banks, with slightly different pulse strengths. Use
// integral engine cycles so this low layer wraps with the recorded loop.
function rumble(a,rpm,level) {
    const cycles=Math.round(rpm/120*a.length/hz);
    for (let i=0;i<a.length;i++) {
        const t=tau*i/a.length;
        const p=cycles*t+0.012*Math.sin(5*t)+0.02*Math.sin(2*t);
        const bank=Math.sin(p*5)+0.38*Math.sin(p*15+0.4);
        const exhaust=Math.sin(p*10+0.2)+0.47*Math.sin(p*20)+0.2*Math.sin(p*30+0.7);
        a[i]+=level*(bank*0.68+exhaust)*(1+0.1*Math.sin(p)+0.07*Math.cos(9*t));
    }
}

function save(name,a) {
    for (let i=0;i<a.length;i++) a[i]=0.89*Math.tanh(a[i]*1.25);
    ff([...pcm,'-i','pipe:0','-c:a','libvorbis','-q:a','5',
        fileURLToPath(new URL(name+'.ogg',out))],Buffer.from(a.buffer,a.byteOffset,a.byteLength));
    console.log(name,a.length/hz,'s');
}

const start=read('443319_2417207',0,2.16,'highpass=f=36,lowpass=f=6300',0.16);
for (let i=0;i<start.length;i++) start[i]*=Math.min(1,i/470,(start.length-1-i)/(0.62*hz));
save('start',start);

const idle=loop(read('443319_2417207',2.35,5.72,'highpass=f=35,lowpass=f=2600',0.12));
const clatter=loop(read('453627_612689',1.1,5.72,'highpass=f=430,lowpass=f=4100',0.047));
for (let i=0;i<idle.length;i++) idle[i]+=clatter[i];
rumble(idle,690,0.063);
save('idle',idle);

const rev=read('637913_612689',2.91,4.76,'highpass=f=43,lowpass=f=4800',0.15);
// Compensate for the original vehicle approaching the microphone.
let mean=0.02;
for (let i=0;i<rev.length;i++) {
    mean+=(rev[i]*rev[i]-mean)/(hz*0.22);
    rev[i]*=0.15/Math.sqrt(mean+0.001);
}
const load=loop(rev,0.54);
rumble(load,1620,0.078);
save('load',load);

const tread=loop(read('187676_71257',0.18,5.22,'highpass=f=370,lowpass=f=6500',0.105),0.47);
// Emphasize the short articulating-link transients over the rolling noise.
for (let i=0;i<tread.length;i++) {
    const p=i/tread.length*114;
    const j=Math.floor(p), t=(p-j)/24;
    const strength=0.8+0.15*Math.cos(1.73*j)+0.1*Math.sin(0.6*j);
    tread[i]*=0.83+strength*0.7*Math.exp(-185*t);
    tread[i]+=strength*Math.exp(-166*t)*(0.089*Math.sin(tau*517*t)+0.055*Math.sin(tau*1273*t));
}
save('tracks',tread);
