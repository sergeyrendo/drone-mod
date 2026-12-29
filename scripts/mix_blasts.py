"""From repository root, with NumPy, ffmpeg and the recordings in SOUND_CREDITS.md.
Never mix comparison-only recordings. Outputs mono Vorbis, separate WAVs and a QC report.
"""
from pathlib import Path
from functools import lru_cache
import csv, os, subprocess as sp
import numpy as np

FF = os.getenv('FFMPEG','build/sky-audio-tools/package/ffmpeg.exe')
R = 48000
studio = Path('build/BlastStudio')
assets = Path('src/main/resources/assets/kvn/sounds/flight')
video_dir = Path(os.getenv('FPV_VIDEO_DIR',studio/'source'))
# Seconds relative to the decoded audio stream, excluding speech and the outro.
impacts = [('Download (2).mp4',26.913,30.52),
           ('7615550945006587158@uasaverbot.mp4',15.839,16.50),
           ('Download (3).mp4',3.231,4.29)]
stats = []
def read(path):
    data=sp.check_output([FF,'-loglevel','error','-i',str(path),'-vn','-ac','1','-ar',str(R),'-f','f32le','-'])
    return np.frombuffer(data,'<f4').astype(float)

def save(path,x,*args):
    path.parent.mkdir(exist_ok=True,parents=True)
    sp.run([FF,'-y','-loglevel','error','-f','f32le','-ac','1','-ar',str(R),'-i','-',*args,str(path)],
           input=x.astype('<f4').tobytes(),check=True)

@lru_cache(None)
def raw(k):
    if isinstance(k,str) and k.endswith('.mp4'): return read(video_dir/k)
    if k in (788692,752681): raise ValueError('Comparison only')
    if k==768370: return read('build/FieldAudio/source/768370.mp3')
    return read(studio/'source'/('velenje.webm' if k=='video' else f'{k}.mp3'))

def rms(x): return np.sqrt(np.mean(x*x))
def peak(x): return np.max(np.abs(x))
def unit(x): return x/max(1e-9,peak(x))
def db(v): return round(20*np.log10(max(1e-9,v)),2)
def band(x,lo,hi):
    # Zero pad the ends to keep a transient out of its own tail.
    n=len(x)+4800
    f=np.fft.rfftfreq(n,1/R)
    g=1/np.sqrt((1+(lo/(f+.01))**6)*(1+(f/hi)**6))
    return np.fft.irfft(np.fft.rfft(x,n)*g,n)[:len(x)]

def fade(x,a,b):
    for side,d in [(x,a),(x[::-1],b)]:
        n=min(len(x),round(R*d))
        side[:n]*=np.sin(np.linspace(0,np.pi/2,n))**2
    return x

@lru_cache(384)
def cut(k,start,stop,speed,low,high):
    y=raw(k)[round(start*R):round(stop*R)]
    y=np.interp(np.arange(0,len(y),speed),np.arange(len(y)),y)
    return unit(fade(band(y,low,high),.00036,min(.065,len(y)/R*.25)))

def place(x,y,when,gain,decay=0):
    a=round(when*R)
    n=min(len(y),len(x)-a)
    if n>0:
        x[a:a+n]+=gain*y[:n]*np.exp(-np.arange(n)*(decay/R))

def export(key,x,reserve=False):
    path=studio/('reserve' if reserve else 'masters')/(key+'.wav')
    x=fade(x.copy(),.00055,.056)
    save(path,x,'-c:a','pcm_s24le')
    if reserve: return
    out=assets/(key+'.ogg')
    save(out,x,'-c:a','libvorbis','-q:a','6')
    y=read(out)
    assert abs(len(x)-len(y))<1025 and .02<peak(y)<.90 and np.isfinite(y).all(),key
    stats.append([key,round(len(y)/R,3),db(peak(y)),db(rms(y)),db(rms(band(y,180,5200)))])
    return y

# duration, speed, crack, lower midrange, field return, frame, loudness, family
profiles={
    'vog':       (1.15,1.44,.89,.31,.026,0,.63,6),
    'vog17':     (1.43,1.30,.53,.52,.055,0,.65,1),
    'mavic_ofsp':(1.65,1.12,.61,.62,.064,0,.71,2),
    'fpv':       (1.56,1.37,1.03,.42,.046,.17,.68,0),
    'fpv_vl':    (1.83,1.23,.83,.65,.056,.15,.72,1),
    'fpv_ofsp':  (1.89,1.12,.61,.62,.064,.16,.71,2),
    'fpv_tbg':   (2.18,.92,.37,.88,.077,.12,.75,3),
    'kvn':       (2.53,1.02,.62,.83,.067,.17,.75,4),
    'lancet':    (2.82,1.11,.82,.69,.081,.20,.76,2),
    'hornet':    (3.37,.92,.59,.78,.105,.24,.77,7),
    'bulava':    (3.78,.81,.44,.91,.118,.18,.78,3),
}
# Only reference renders in build/, no invented entities, registrations or events.
reserve={
    'vector_x4_pg7':'fpv','vector_x4_ofsp':'fpv_ofsp','molniya_1':'hornet',
    'darts':'fpv_vl','darts_twin':'kvn','baba_yaga_grenade':'vog',
    'baba_yaga_mortar':'mavic_ofsp','baba_yaga_of':'fpv_ofsp','baba_yaga_tm62':'bulava',
    'yolka':'vog','p1_sun':'fpv_vl','geran_2':'bulava','fp_1':'hornet',
    'an_196':'bulava','geran_4':'lancet','geran_5':'bulava','fp_5_flamingo':'bulava'
}

def mix(params,i):
    duration,speed,crack,weight,room,frame,volume,family=params
    duration*= [1,.96,1.026][i]
    rate=speed*[1,1.046,.965][i]
    x=np.zeros(round(duration*R))
    # Align the first edge, not the loudest reflection. Avoid the second
    # report in KVV Audio's recording and the collapse after the chimney blast.
    hits=[(768370,5.188,7.9),(160797,0,2.93),(251401,.057,2.65)]
    k,a,b=hits[(i+family)%3]
    core=cut(k,a,b,rate,44,9100)
    body=cut(768370,5.189,7.65,rate*.89,39,280 if family!=2 else 430)
    air=cut(883653,.091,.655,rate,52,2750)
    place(x,core,.0003,.76,3.55/duration)
    place(x,body,.002,weight,3.25/duration)
    place(x,air,.001,[.19,.26,.15][i],3.3)
    # A fraction of the direct transient from the Sounds of Changes video.
    # Cut before the mechanical sound resumes.
    place(x,cut('video',2.961,3.25,rate,260,5800),.001,.27 if family in (2,5) else .13,13)
    if family==1:
        place(x,cut(160797,.002,.36,rate*.91,190,490),.006,.37,6)
    if family==3:
        place(x,cut(251401,.071,1.56,rate*.87,42,145),.004,.40,1.75)
    if family==4:
        place(x,cut(160797,.001,.43,.98,104,390),.005,.55,4)
    if family==6:
        x=band(x,145,9600)*np.exp(-np.arange(len(x))*4.6/R)
    if family==7:
        place(x,cut(251401,.059,1.27,.78,110,1450),.003,.55,4)
    tail=cut(251401,.26,5.45,rate,46,920 if family in (3,5) else 1420)
    place(x,fade(tail.copy(),.11,.34),[.048,.082,.066][i],room,2.7/duration)
    far=band(x,42,[745,866,705][i])
    place(far,cut(613669,2.95,5.60,.91*rate,49,1310),.003,.48,2.45/duration)
    place(far,fade(tail.copy(),.085,.31),.052+.033*i,room*1.62,2.4/duration)
    # Close-only frame and edge. The far version shares the same impulse and clock.
    place(x,cut([336006,336005,336011][i],0,.29,rate,235,12300),.001,crack,10)
    if frame:
        place(x,cut(825839,.232,.397,[1.02,.89,1.14][i],340,12700),.0006,frame,8)
    for y,v in ((x,volume),(far,volume*.89)):
        fade(y,.00065 if y is x else .004,duration*.21)
        # Gentle peak control with headroom for the separate surface layer.
        y[:]=unit(np.tanh(unit(y)*1.47))*v
    return x,far

def fpv_mix(params,i):
    # Keep each recording's first arrival and its natural returns together.
    # The old field bed carries the decay past the end of short phone clips.
    near,far=mix(params,i)
    _,_,_,_,_,_,volume,family=params
    take=(i+[1,2,0,1,0][family])%3
    file,a,b=impacts[take]
    rate=[1.09,1.04,.98,.91,1.0][family]
    hit=cut(file,a,b,rate,46,10400)
    # Tame the phone mic's handling bump without normalising it into a second hit.
    time=np.arange(len(hit))/R
    hit=hit*np.interp(time,[0,.15,.36,.73,1.75,4],[1,1,.63,.55,.49,.24])
    core=np.zeros_like(near)
    place(core,hit,0,0.38/len(near)*R)
    if take==2:
        place(core,cut(impacts[0][0],26.913,26.993,rate,950,9600),0,.26,10)
    # Same clock and sign for both perspectives, no second Doppler shift.
    result=[]
    for body,bed,level in [(core,near,volume),(band(core,48,860),far,volume*.89)]:
        y=unit(body)+.25*unit(bed)
        fade(y,.00065,.19*len(y)/R)
        result.append(unit(np.tanh(y*1.12))*level)
    return result

def motor_load():
    # Brief changes in load, never looped. Let the running bands carry pitch.
    for family,speed in [('kvn',.84),('fpv',1.)]:
        for name,a,b,attack,release in [('up',25.81,26.88,.32,.38),('cut',11.14,12.32,.23,.52)]:
            x=cut(impacts[0][0],a,b,speed,245,6600).copy()
            fade(x,attack,release)
            x*=min(.28/peak(x),.056/rms(x))
            key=family+'_'+name
            save(studio/'motors'/(key+'.wav'),x,'-c:a','pcm_s24le')
            save(assets/(key+'.ogg'),x,'-c:a','libvorbis','-q:a','6')

def surface(kind,i):
    if kind=='echo':
        # A common clock with the direct sound: keep the initial silence,
        # then let the actual mountain reflections carry the late decay.
        x=np.zeros(round((3.28+.13*i)*R))
        first=cut(251401,.206+.036*i,3.98,[1.02,.955,.90][i],65,1890)
        place(x,fade(first.copy(),.095,.24),.093+.023*i,1)
        # Lower, more diffuse returns, without replaying the detonation.
        late=cut(251401,.47+.077*i,3.54,.83+.043*i,54,910)
        place(x,fade(late.copy(),.21,.34),.52+.048*i,.46)
        return fade(unit(x)*.56,.004,.68)
    x=np.zeros(round((1.16+i*.11)*R))
    if kind=='soil':
        for j,t in enumerate([.095,.283+.068*i,.68+.09*i]):
            a=[.14,1.83,3.0][(i+j)%3]
            place(x,cut(569743,a,a+[.36,.17,.20][j],.98+.081*i,154,7900),t,[.54,.28,.18][j])
    if kind=='stone':
        for j,t in enumerate([.115,.32+.049*i,.58+.102*i]):
            a=[1.94,.39,3.08][(i+j)%3]
            place(x,cut(569743,a,a+.145,1.23+.07*j,570,9600),t,[.56,.31,.19][j])
    if kind=='metal':
        place(x,cut(272065,.03,.81,.67+.08*i,287,7800),.102+.018*i,.52,3.8)
    return fade(unit(x)*.51,.004,.18)

def comparison():
    # Render the in-game open-air balance from the shipped first takes.
    demo=[]
    for name in ('vog','fpv','kvn','lancet','hornet','bulava'):
        for far in ([False,True] if name=='kvn' else [False]):
            key=name+'_blast'+('_far' if far else '')
            x=read(assets/(key+'.ogg'))
            echo=read(assets/'blast_echo.ogg')
            scene=np.zeros(max(len(x),len(echo)))
            place(scene,x,0,1)
            place(scene,echo,0,(.52 if far else .43)*(.66 if name=='vog' else 1))
            if not far and name in ('vog','fpv','kvn'):
                place(scene,read(assets/'blast_soil.ogg'),0,.13 if name=='fpv' else .23)
            demo.append(scene)
    levels=[rms(band(y[:R//2],95,8000)) for y in demo]
    target=min(.74*l/peak(y) for y,l in zip(demo,levels))
    seq=np.concatenate([np.r_[y*target/l,np.zeros(R//3)] for y,l in zip(demo,levels)])
    save(studio/'Comparison.wav',seq,'-c:a','pcm_s16le')
    save(studio/'Comparison.mp3',seq,'-c:a','libmp3lame','-b:a','192k')

def main():
    motor_load()
    for name,args in profiles.items():
        for i in range(3):
            key=name+'_blast'+('' if not i else str(i+1))
            near,far=(fpv_mix if name.startswith('fpv') or name=='kvn' else mix)(args,i)
            export(key,near)
            export(key+'_far',far)
    for kind in ('soil','stone','metal','echo'):
        for i in range(3):
            export('blast_'+kind+('' if not i else str(i+1)),surface(kind,i))
    for j,(name,ref) in enumerate(reserve.items()):
        d,r,c,w,t,f,v,k=profiles[ref]
        if name.startswith(('geran','an_','fp_')): d=3.65+(j%5)*.28
        x,_=mix((d,r*(.94+.022*(j%6)),c,w,t,f,v,k),j%3)
        export(name,x,True)
    for i,name in enumerate(('supercam_s350','bramor_c4eye')):
        x=surface('stone',i)
        place(x,cut(825839,.23,.54,.79+.13*i,220,11800),.002,.44)
        place(x,cut(569743,.9,1.54,.73,235,5700),.14,.11)
        export(name,x,True)
    with (studio/'decoded.csv').open('w',newline='') as f:
        w=csv.writer(f)
        w.writerow(['file','seconds','peak dBFS','RMS dBFS','180-5200 Hz RMS dBFS'])
        w.writerows(stats)
    comparison()
    print(len(stats),'decoded. Peak',max(row[2] for row in stats),'dBFS')
if __name__=='__main__': main()
