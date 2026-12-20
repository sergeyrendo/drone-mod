// node blockbench/skySounds.mjs [path-to-ffmpeg]
// Original mono cues. OpenAL supplies the direction and distance at playback.
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {mkdirSync} from 'node:fs';

const dest=new URL('../src/main/resources/assets/kvn/sounds/sky/',import.meta.url);
mkdirSync(dest,{recursive:true});
const hz=48000, tau=2*Math.PI;
let seed=35711;
function random() {
    seed=(Math.imul(1664525,seed)+1013904223)>>>0;
    return seed/2147483648-1;
}

function cue(name,duration,peak,draw,cutoff=16000) {
    const track=new Float32Array(Math.round(duration*hz));
    // Frequency bands get independent attacks and decays. Each transient
    // draws fresh noise, so overlapping reports do not reinforce identically.
    function layer(start,decay,level,wave,attack=0.0006) {
        const from=Math.round(start*hz);
        for (let i=from;i<track.length;i++) {
            const t=(i-from)/hz;
            track[i]+=level*(1-Math.exp(-t/attack))*Math.exp(-t/decay)*wave(t);
        }
    }
    function band(start,low,high,decay,level,attack) {
        const a=1-Math.exp(-tau*low/hz), b=1-Math.exp(-tau*high/hz);
        let l=0,h=0;
        layer(start,decay,level,()=>{
            const n=random();
            h+=b*(n-h);
            l+=a*(n-l);
            return (h-l)/Math.sqrt(b);
        },attack);
    }
    function tone(start,from,to,decay,level) {
        const fall=decay*0.26;
        layer(start,decay,level,t=>Math.sin(tau*(to*t+(from-to)*fall*(1-Math.exp(-t/fall)))));
    }
    draw(band,tone);
    // Small early reflections, then a diffuse fading tail.
    for (const [ms,amount] of [[11,0.18],[27,0.14],[67,0.10],[138,0.07],[211,0.04]]) {
        const lag=Math.round((ms+random()*2)*hz/1000);
        let v=0;
        for (let i=lag;i<track.length;i++) {
            v+=0.44*(track[i-lag]-v);
            track[i]+=amount*v;
        }
    }
    let dc=0,lp=0,max=0;
    const k=1-Math.exp(-tau*cutoff/hz);
    for (let i=0;i<track.length;i++) {
        lp+=k*(track[i]-lp);
        dc+=0.004*(lp-dc);
        track[i]=Math.tanh((lp-dc)*1.6)*Math.min(1,(track.length-i)/1900);
        max=Math.max(max,Math.abs(track[i]));
    }
    for (let i=0;i<track.length;i++) track[i]*=peak/max;
    const path=fileURLToPath(new URL(name+'.ogg',dest));
    const result=spawnSync(process.argv[2]||'ffmpeg',['-y','-v','error','-f','f32le','-ar',String(hz),'-ac','1',
        '-i','pipe:0','-c:a','libvorbis','-q:a','5',path],{input:Buffer.from(track.buffer),windowsHide:true});
    if (result.error || result.status!==0) throw result.error || new Error(result.stderr.toString());
}

for (let i=0;i<3;i++) {
    const far=i===2;
    cue(far?'gun_far':'gun'+i,far?0.91:0.58,0.81,(band,tone)=>{
        band(0,1100,12500,0.006,1.55);
        band(0.001,320,4100,0.023,0.85);
        band(0.003,80,560,0.052,0.93);
        tone(0,184+i*11,62+i*4,0.036,0.82);
        band(0.016,40,220,far?0.157:0.096,far?0.48:0.25,0.006);
        band(0.04,180,1850,far?0.16:0.093,0.16,0.015);
        if (!far) {
            band(0.038,1800,7200,0.004,0.42);
            tone(0.038,1150,880+80*i,0.016,0.11);
            band(0.065,740,3200,0.009,0.25);
        }
    },far?1150:15600);
    cue(far?'blast_far':'blast'+i,far?1.48:1.18,0.84,(band,tone)=>{
        band(0,460,8700,0.018,1.07);
        band(0.003,75,820,0.087,0.95);
        tone(0.003,125+8*i,38,0.084,0.58);
        band(0.021,32,165,0.21,0.79,0.009);
        band(0.046,86,990,0.155,0.31,0.012);
        band(0.089,27,130,0.27,0.35,0.035);
        for(let j=0;j<9;j++) band(0.085+j*0.026+random()*0.01,700,3400,0.009,0.11/(1+j*0.15));
    },far?920:10400);
}
cue('strike',0.32,0.76,(band,tone)=>{
    band(0,1100,11000,0.008,1.85);
    band(0.001,240,1800,0.025,0.69);
    for (let i=0;i<5;i++) band(0.018+i*0.018+random()*0.006,500,6000,0.007,0.19);
    tone(0.001,730,285,0.017,0.27);
});
cue('metal',0.44,0.74,(band,tone)=>{
    band(0,910,14400,0.008,1.65);
    for (const f of [541,1278,2421,3508]) tone(0.001,f*1.08,f,0.084,0.19);
    band(0.018,330,2300,0.029,0.3);
});
