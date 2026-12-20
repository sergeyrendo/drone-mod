// node blockbench/skySounds.mjs <recording directory> [ffmpeg]
// Use mono samples to preserve OpenAL positioning. Source list in credits.txt.
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {mkdirSync} from 'node:fs';
import {join} from 'node:path';

const dir=process.argv[2];
if (!dir) throw Error('Supply the directory of recordings');
const out=new URL('../src/main/resources/assets/kvn/sounds/sky/',import.meta.url);
mkdirSync(out,{recursive:true});
const hz=48000;
const pcm=['-f','f32le','-ar',String(hz),'-ac','1'];
function ff(args,input) {
    const r=spawnSync(process.argv[3]||'ffmpeg',['-y','-v','error',...args],
        {input,windowsHide:true,maxBuffer:64*1024*1024});
    if (r.error || r.status!==0) throw r.error || Error(r.stderr.toString());
    return r.stdout;
}
function read(file) {
    return ff(['-i',join(dir,file),'-vn',...pcm,'pipe:1']);
}
function peak(samples) {
    return samples.reduce((v,x)=>Math.max(v,Math.abs(x)),0);
}
function cut(source,start,seconds,level,filters,rate=1,delay=0,fade=seconds*0.38) {
    const raw=source.subarray(Math.round(start*hz)*4,Math.round((start+seconds)*hz)*4);
    if (raw.length/4<seconds*hz-1) throw Error('Recording too short for cut at '+start);
    const data=ff([...pcm,'-i','pipe:0','-af','asetrate='+Math.round(rate*hz)+',aresample=48000,'+filters,...pcm,'pipe:1'],raw);
    const a=new Float32Array(data.buffer,data.byteOffset,data.length/4);
    for (let i=0;i<a.length;i++) a[i]*=Math.min(1,i/34,(a.length-1-i)/(fade*hz));
    const scale=level/peak(a);
    if (!Number.isFinite(scale)) throw Error('Empty clip at '+start);
    return {a,scale,offset:Math.round(delay*hz)};
}
function save(name,...layers) {
    const mix=new Float32Array(Math.max(...layers.map(l=>l.offset+l.a.length)));
    for (const {a,scale,offset} of layers) {
        for (let i=0;i<a.length;i++) mix[i+offset]+=a[i]*scale;
    }
    const gain=0.88/peak(mix);
    for (let i=0;i<mix.length;i++) mix[i]*=gain;
    ff([...pcm,'-i','pipe:0','-c:a','libvorbis','-q:a','6',
        fileURLToPath(new URL(name+'.ogg',out))],Buffer.from(mix.buffer));
    console.log(name,mix.length/hz,'s');
}
const gun=read('oerlikon.webm');
const bass=read('162363_71257-hq.mp3');
const hit=read('182797_71257-hq.mp3');
const boom=read('189778_71257-hq.mp3');
const low='highpass=f=38,lowpass=f=245,bass=g=5:f=95';
for (let i=0;i<2;i++) {
    // Separate the impulses from adjacent rounds in the recorded burst.
    save('gun'+i,
        cut(gun,i?33.113:26.480,0.055,0.82,'highpass=f=72,lowpass=f=7800',0.93),
        cut(gun,i?15.818:15.677,0.064,0.53,'highpass=f=260,lowpass=f=8900'),
        cut(bass,0,0.51,0.87,low,0.85),
        cut(gun,27.28,0.77,0.18,'lowpass=f=3100',1,0.033,0.43));
    save('blast'+i,
        cut(boom,i?4.123:2.023,1.36,0.94,'highpass=f=32,lowpass=f=7800'),
        cut(hit,0.601,0.32,0.73,low));
}
save('gun_far',
    cut(gun,152.429,0.117,0.9,'lowpass=f=1300',0.91),
    cut(gun,153.56,0.96,0.17,'lowpass=f=2100',1,0.054,0.59),
    cut(bass,0,0.51,0.38,low));
save('blast_far',cut(bass,0,0.51,0.91,'lowpass=f=970',0.82),
    cut(boom,4.224,1.43,0.52,'lowpass=f=1300'));
save('metal',cut(gun,134.36,0.216,1,'highpass=f=390',1.09));
save('strike',cut(hit,5.775,0.24,1,'highpass=f=570'));
