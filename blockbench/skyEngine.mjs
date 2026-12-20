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
const hz=48000;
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
save('idle',idle);

// Both takes run at steady speed. Let the drive, rather than a recorded
// acceleration, set the pitch. Crossfade each recording before mixing.
const load=loop(read('453627_612689',15.6,14.38,'highpass=f=32,bass=g=6:f=118,lowpass=f=2200',0.128),0.86);
const low=loop(read('637514_612689',1.8,14.38,'highpass=f=50,lowpass=f=920,bass=g=3:f=120',0.093),0.86);
for (let i=0;i<load.length;i++) load[i]+=low[i];
save('load',load);
save('tracks',loop(read('187676_71257',0.18,5.22,'highpass=f=420,lowpass=f=5000',0.088),0.47));
