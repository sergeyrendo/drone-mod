// node blockbench/skySounds.mjs <recording directory> [ffmpeg] [--gun-only|--blast-only]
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
    // Raise the body of the gun report without hard-clipping the attack.
    const drive=name.startsWith('gun') ? 1.85 : 0;
    const gain=(drive || 0.88)/peak(mix);
    const ceiling=drive ? 0.88/Math.tanh(drive) : 1;
    for (let i=0;i<mix.length;i++) mix[i]=drive ? ceiling*Math.tanh(mix[i]*gain) : mix[i]*gain;
    if (name.startsWith('blast')) {
        // Double RMS at the source. Minecraft clamps gain above one and
        // uses it to change attenuation distance. Keep the same falloff.
        const target=4*mix.reduce((sum,x)=>sum+x*x,0);
        let lo=2, hi=8;
        for (let pass=0;pass<18;pass++) {
            const factor=(lo+hi)/2;
            const energy=mix.reduce((sum,x)=>sum+(0.88*Math.tanh(factor*x/0.88))**2,0);
            if (energy<target) lo=factor;
            else hi=factor;
        }
        for (let i=0;i<mix.length;i++) mix[i]=0.88*Math.tanh(lo*mix[i]/0.88);
    }
    ff([...pcm,'-i','pipe:0','-c:a','libvorbis','-q:a','6',
        fileURLToPath(new URL(name+'.ogg',out))],Buffer.from(mix.buffer));
    console.log(name,mix.length/hz,'s');
}
const bass=read('162363_71257-hq.mp3');
function blasts(hit) {
    const boom=read('189778_71257-hq.mp3');
    for (let i=0;i<2;i++) {
        save('blast'+i,
            cut(boom,i?4.123:2.023,1.36,0.94,'highpass=f=32,lowpass=f=7800'),
            cut(hit,0.601,0.32,0.73,low));
    }
    save('blast_far',cut(bass,0,0.51,0.91,'lowpass=f=970',0.82),
        cut(boom,4.224,1.43,0.52,'lowpass=f=1300'));
}
const low='highpass=f=38,lowpass=f=245,bass=g=5:f=95';
if (process.argv.includes('--blast-only')) {
    blasts(read('182797_71257-hq.mp3'));
    process.exit(0);
}
const gun=read('oerlikon.webm');
const sky=read('skyranger-unian.wav');
// Two individual transients from the brief burst under the soundtrack.
// End before the next round and use field recordings for the outdoor decay.
const report='highpass=f=82,lowpass=f=4100,equalizer=f=420:t=q:w=1:g=3';
for (let i=0;i<2;i++) {
    save('gun'+i,
        cut(sky,i?16.130:16.007,0.036,1,report,1,0,0.011),
        cut(gun,i?33.113:26.480,0.054,0.40,'highpass=f=1300,lowpass=f=9500'),
        cut(bass,0,0.50,0.69,low,0.89,0.009),
        cut(gun,27.28,0.77,0.14,'lowpass=f=3100',1,0.033,0.43));
}
save('gun_far',
    cut(sky,16.130,0.036,1,'highpass=f=65,lowpass=f=1050',0.96,0,0.011),
    cut(gun,153.56,0.96,0.15,'lowpass=f=1700',1,0.036,0.59),
    cut(bass,0,0.51,0.62,'highpass=f=45,lowpass=f=420',0.86,0.012));

if (process.argv.includes('--gun-only')) process.exit(0);
const hit=read('182797_71257-hq.mp3');
blasts(hit);
save('metal',cut(gun,134.36,0.216,1,'highpass=f=390',1.09));
save('strike',cut(hit,5.775,0.24,1,'highpass=f=570'));
