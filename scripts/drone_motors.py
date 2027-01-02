"""Rebuild the motor loops and transitions of every drone except the Geran-2.

python scripts/drone_motors.py <former recordings> <new recordings> [output directory] [ffmpeg]

The former recordings are the flight/*.ogg files of commit e91acdd, the last
one before this script. Never feed it its own output. The new ones are the
Freesound previews named in RECORDINGS, saved as <number>.mp3. Nothing but
recordings is used: see SOUND_CREDITS.md for where they come from.

What was wrong with them, and what is done here:

* Every tone stood still for the whole loop, which hums like a transformer.
  Each motor now hunts for its revs by itself, and a quadcopter has four.
* The middle loop of the KVN and of the Swift was a seventh sharp of the value
  DroneAudio tuned it to, so that two aircraft were heard at part throttle. The
  low, middle and high loops now share one blade tone.
* The blades were not audible as blades. The wash is now cut by each of them.
* No racing quadcopter was in them. Real flights are laid under the Swift and
  the KVN, and a real turbine under the Geran-4.
* The distant loops were a muffled hum. Air takes the treble away with
  distance, but ground and obstacles take the bass first.
"""
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np

RATE = 48000
FRAME, HOP = 4096, 1024
DEST = Path(__file__).resolve().parents[1] / "src/main/resources/assets/kvn/sounds/flight"


# Number on Freesound -> lowest and highest turns per second of the propeller.
RECORDINGS = {854464: (176, 262), 854465: (172, 262), 854466: (236, 348), 387984: None, 205581: None}


def decode(name):
    path = RECORDED / f"{name}.mp3" if name in RECORDINGS else SOURCE / f"{name}.ogg"
    buf = subprocess.check_output([FF, "-v", "error", "-i", str(path),
                                   "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-"])
    return np.frombuffer(buf, dtype="<f4").astype(float)


def unit(x):
    return x / np.sqrt(np.mean(x*x))


def shape(x, points):
    """Equalise. Circular, as is everything else that touches a loop."""
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    return np.fft.irfft(np.fft.rfft(x) * 10**(np.interp(hz, *zip(*points))/20), len(x))


def noise(rng, n, seconds):
    """Smooth circular wander of unit deviation."""
    hz = np.fft.rfftfreq(n, 1/RATE)
    x = np.fft.irfft(np.fft.rfft(rng.standard_normal(n)) * np.exp(-.5*(hz*2*np.pi*seconds)**2), n)
    return (x-x.mean()) / x.std()


def resample(x, positions):
    return np.interp(positions, np.arange(len(x)), x, period=len(x))


def spectrum(x):
    n = len(x)//HOP
    x = resample(x, np.arange(n*HOP) * len(x)/(n*HOP))
    index = (np.arange(n)[:,None]*HOP + np.arange(FRAME)) % len(x)
    return np.fft.rfft(x[index] * np.hanning(FRAME+1)[:-1], axis=1)


def signal(frames):
    n = len(frames)*HOP
    out = np.zeros(n)
    window = np.hanning(FRAME+1)[:-1]
    index = (np.arange(len(frames))[:,None]*HOP + np.arange(FRAME)) % n
    np.add.at(out, index, np.fft.irfft(frames, FRAME, axis=1)*window)
    return out / 1.5


def median(x, width, axis):
    half = width//2
    pad = [(half, half) if i == axis else (0, 0) for i in range(2)]
    x = np.pad(x, pad, mode="wrap" if axis == 0 else "reflect")
    return np.median(np.lib.stride_tricks.sliding_window_view(x, width, axis=axis), axis=-1)


def steady(x, amount):
    """Even out slow surges. Repeated every eight seconds they would be noticed,
    so DroneAudio adds its own, which never repeat."""
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    level = np.fft.irfft(np.fft.rfft(x*x) * np.exp(-.5*(hz*2*np.pi*.2)**2), len(x))
    return x / np.maximum(1e-9, level/level.mean())**(amount/2)


def split(x):
    """Separate the tones of the motors from the noise of the air."""
    s = spectrum(x)
    level = np.abs(s)
    held, broad = median(level, 15, 0), median(level, 41, 1)
    mask = held**2 / (held**2 + (1.6*broad)**2 + 1e-20)
    return signal(s*mask), signal(s*(1-mask))


def toneless(x):
    """Press every tone down to the noise around it."""
    pad = np.r_[np.zeros(FRAME), x, np.zeros(FRAME)]
    s = spectrum(pad)
    level = np.abs(s)
    y = signal(s * np.minimum(1, 1.3*median(level, 61, 1)/(level+1e-12)))
    return resample(y, FRAME*len(y)/len(pad) + np.arange(len(x))*len(y)/len(pad))


def join(x, n):
    """Turn n + overlap samples into a seamless loop of n."""
    k = len(x)-n
    a = np.linspace(0, np.pi/2, k)
    return np.r_[x[:k]*np.sin(a) + x[n:]*np.cos(a), x[k:n]]


def turns(x, low, high, step=960, size=8192):
    """Follow the revs of a three-bladed propeller through a whole flight."""
    pad = np.pad(x, size//2)
    index = np.arange(0, len(x), step)[:,None] + np.arange(size)
    level = np.log(np.abs(np.fft.rfft(pad[index]*np.hanning(size), axis=1)) + 1e-6)
    level = np.maximum(0, level - median(level, 101, 1))
    notes = np.geomspace(low, high, 160)
    score = sum(weight*np.array([np.interp(notes*k*size/RATE, np.arange(row.size), row) for row in level])
                for k, weight in [(1,.7), (2,.6), (3,1), (4,.4), (6,.8), (9,.5)])
    jump = .3*np.abs(np.arange(160)[:,None] - np.arange(160))
    best, back = score[0], []
    for row in score[1:]:
        reach = best - jump
        back.append(reach.argmax(1))
        best = row + reach.max(1)
    path = [int(best.argmax())]
    for row in back[::-1]:
        path.append(int(row[path[-1]]))
    track = np.convolve(np.pad(notes[path[::-1]], 4, mode="edge"), np.hanning(11)[1:-1]/5, mode="valid")
    return np.interp(np.arange(len(x)), np.arange(len(track))*step, track)


def flight(number, turn, first, last):
    """A real flight, brought to constant revs and made into a loop. Seconds are
    counted on that loop and may run over its end: the calm parts are wanted,
    hard turns would sound like a nervous thumb on the throttle."""
    x = decode(number)[int(.15*RATE):-int(.35*RATE)]
    x = shape(x, [(0,-70), (110,-40), (150,-8), (200,0), (24000,0)])
    revs = turns(x, *RECORDINGS[number])
    place = np.interp(np.arange(0, np.sum(revs)/turn), np.cumsum(revs)/turn, np.arange(len(x)))
    y = np.interp(place, np.arange(len(x)), x)
    y = join(y, len(y) - int(OVERLAP*RATE))
    y = y[np.arange(int(first*RATE), int(last*RATE)) % len(y)]
    return unit(steady(join(y, len(y) - int(OVERLAP*RATE)), .9))


SECONDS, OVERLAP = 8.0, .5


class Craft:
    """A set of motors. Each has its own revs, and every layer follows them."""

    def __init__(self, seed, offsets, slow, quick, tone, chop, sharp):
        self.rng = np.random.default_rng(seed)
        self.n = int(SECONDS*RATE)
        self.total = self.n + int(OVERLAP*RATE)
        self.tone, self.chop, self.sharp = tone, chop, sharp
        common = .6*noise(self.rng, self.total, slow[1])
        self.rates = [1 + o + slow[0]*(common + .8*noise(self.rng, self.total, slow[1]))
                      + quick[0]*noise(self.rng, self.total, quick[1]) for o in offsets]

    def voices(self, tones, recorded, motors=4):
        """Play the recorded tones on each motor."""
        out = 0
        for rate in self.rates[:motors]:
            place = np.cumsum(rate)*self.tone/recorded + self.rng.uniform(0, len(tones))
            out = out + resample(tones, place) * np.exp(.16*noise(self.rng, self.total, .11))
        return unit(join(out, self.n))

    def air(self, wash):
        """Let the blades cut the wash. Smooth strokes, sharp ones crackle."""
        out = 0
        for rate in self.rates:
            phase = 2*np.pi*self.tone*np.cumsum(rate)/RATE + self.rng.uniform(0, 7)
            stroke = np.exp(self.sharp*(np.cos(phase)-1))
            stroke = stroke/stroke.mean()
            part = resample(wash, np.arange(self.total) + self.rng.uniform(0, len(wash)))
            out = out + part*(1-self.chop + self.chop*stroke)
        return unit(join(out, self.n))


def swell(x, rng, amount, edges=(0, 260, 420, 620, 900, 1300, 1900, 2900, 4500, 7000, 30000)):
    """Each part of the spectrum comes and goes by itself."""
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    s = np.fft.rfft(x)
    return sum(np.fft.irfft(s*((hz >= a) & (hz < b)), len(x)) * np.exp(amount*noise(rng, len(x), .13))
               for a, b in zip(edges, edges[1:]))


def loudness(x):
    """Level as heard: bass counts for little, 1-5 kHz for most (A-weighting)."""
    hz = np.fft.rfftfreq(len(x), 1/RATE)[1:]
    a = 1.2589*12194**2*hz**4 / ((hz**2+20.6**2)*(hz**2+12194**2)
                                 * np.sqrt((hz**2+107.7**2)*(hz**2+737.9**2)))
    return np.sqrt(np.sum(np.abs(np.fft.rfft(x)[1:]*a)**2)*2) / len(x)


def write(name, x, like, gain=0., envelope=None):
    """Save at the loudness of the former file of this name."""
    if envelope is None:
        # Join a loop where the wave is quiet and flat.
        x = np.roll(x, -int(np.argmin(np.abs(x) + np.abs(np.diff(x, prepend=x[-1])))))
    else:
        x = x * np.interp(np.linspace(0, 1, len(x)), *zip(*envelope))
    y = x * loudness(like)/loudness(x) * 10**(gain/20)
    y = .86*np.tanh(y/.86)
    subprocess.run([FF, "-y", "-v", "error", "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-",
                    "-c:a", "libvorbis", "-q:a", "6", str(OUT / f"{name}.ogg")],
                   input=y.astype("<f4").tobytes(), check=True)


# What one and a half hundred metres of open air leave of a small motor.
DISTANCE = [(0,-60), (90,-30), (170,-9), (260,-2), (400,0), (1000,0), (1600,-4),
            (2600,-13), (4000,-25), (7000,-45), (24000,-80)]


def transitions(name, near, tint_far, spool, coast, chop):
    """Start, stop and pass, cut from the new loop so that they match it."""
    def run(x, seconds, first, last, power):
        t = np.linspace(0, 1, int(seconds*RATE))
        return resample(x, np.cumsum(first + (last-first)*t**power))

    # Starting: the recorded first turns, then the motor picks up.
    former = decode(name+"_start")
    up = run(near, spool, .34, .92, .8)
    k = min(len(former), len(up))
    up = unit(up) * np.linspace(0, 1, len(up))**1.4
    up[:k] += .8*unit(former)[:k]*np.linspace(1, .2, k)
    rise = [(0,0), (.05,.5), (.45,.9), (.72,1), (1,0)]
    # Stopping: as the revs fall, the strokes come apart and can be counted.
    down = run(near, coast, 1., .22, .75)
    t = np.linspace(0, 1, len(down))
    phase = np.cumsum(2*np.pi*chop*(1-.78*t**.75))/RATE
    down = unit(down)*(1 - t*.55*(1-np.exp(1.5*(np.cos(phase)-1))))
    fall = [(0,0), (.03,1), (.3,.72), (.65,.3), (1,0)]
    for suffix, tint in [("", [(0,0), (24000,0)]), ("_far", tint_far)]:
        write(name+"_start"+suffix, shape(up, tint), decode(name+"_start"+suffix), envelope=rise)
        write(name+"_stop"+suffix, shape(down, tint), decode(name+"_stop"+suffix), envelope=fall)


def passing(name, craft, wash, tint, real=False):
    """A rush of cut air, started just as the aircraft is abeam. The falling tone
    comes from the loops themselves, any tone in here would be a second aircraft."""
    former = decode(name+"_flyby")
    n = int(1.15*RATE)
    t = np.linspace(-.25, 1.75, n)
    rush = shape(craft.air(wash)[:n], tint)
    rush = resample(rush, np.cumsum(1.14-.15*(1+np.tanh(4*t))))
    body = np.zeros(n)
    # A Phantom passing the microphone, with the echo of the ground.
    near = decode(387984)[int(12.15*RATE):int(13.5*RATE)] if real else former
    k = min(n, len(near))
    body[:k] = unit(toneless(shape(near, [(0,-60), (200,-20), (500,0), (24000,0)])))[:k]
    write(name+"_flyby", unit(rush)+(.9 if real else .55)*body, former, envelope=[(0,0), (.04,.55), (.13,1), (.27,.78), (.5,.34), (.75,.1), (1,0)])


def quad(name, craft, bands, colours, air, hum, flights=()):
    """bands: loop name -> (recordings with their blade tone, tint, share of air).
    flights: number, seconds and share of the real flights laid under every loop."""
    wash = unit(toneless_loop(decode(name+"_air")))
    # Blades of the real one at twice the tone: its turns fall in with ours.
    real = sum(share*craft.voices(flight(number, 2*craft.tone/3, first, last), craft.tone, 1)
               for number, first, last, share in flights)
    for suffix, (sources, tint, share) in bands.items():
        tones = airs = 0
        for source, recorded, weight in sources:
            held, rest = split(decode(source))
            tones = tones + weight*craft.voices(unit(shape(held, hum)), recorded)
            airs = airs + weight*craft.air(unit(rest))
        motor = unit(swell(unit(tones), craft.rng, .17)) + real
        rush = craft.air(shape(wash, [(0,-60), (500,-14), (1400,0), (24000,0)]))
        x = unit(motor) + share*unit(unit(airs)+.8*rush)
        near = steady(shape(unit(x), tint), .8)
        write(name+suffix, near, decode(name+suffix))
        if suffix == "_fly":
            whole = near
            write(name+"_fly_far", steady(shape(unit(motor)+.45*share*unit(airs), DISTANCE), .8), decode(name+"_fly_far"))
    gusts(name, craft, wash, air)
    transitions(name, whole, DISTANCE, .95, 1.5, craft.tone)
    passing(name, craft, wash, colours, True)
    for suffix in ("_up", "_cut"):
        # Recorded bursts of throttle. Their fixed note clashed with the motor's.
        if (SOURCE / f"{name}{suffix}.ogg").exists():
            former = decode(name+suffix)
            write(name+suffix, toneless(former), former, envelope=[(0,1), (1,1)])


def toneless_loop(x):
    s = spectrum(x)
    level = np.abs(s)
    return signal(s * np.minimum(1, 1.3*median(level, 61, 1)/(level+1e-12)))


def gusts(name, craft, wash, tint):
    x = steady(swell(shape(wash, tint), craft.rng, .22), .6)
    write(name+"_air", x, decode(name+"_air"))


def wing(name, craft, sources, hum, tint, share, air, colours, lift=0):
    """One pushing propeller and a wing."""
    wash = unit(toneless_loop(decode(name+"_air")))
    tones = airs = 0
    for source, recorded, weight in sources:
        held, rest = split(decode(source))
        tones = tones + weight*craft.voices(unit(shape(held, hum)), recorded)
        airs = airs + weight*craft.air(unit(rest))
    motor = unit(swell(unit(tones), craft.rng, .2))
    rush = craft.air(shape(wash, [(0,-60), (400,-14), (1200,0), (24000,0)]))
    near = steady(shape(unit(motor + share*unit(unit(airs)+.8*rush)), tint), .8)
    write(name+"_fly", near, decode(name+"_fly"), lift)
    write(name+"_fly_far", steady(shape(motor+.5*share*unit(airs), DISTANCE), .8), decode(name+"_fly_far"), 1.7*lift)
    gusts(name, craft, wash, air)
    transitions(name, near, DISTANCE, 1.2, 1.9, craft.tone)
    passing(name, craft, wash, colours)


def jet():
    """The Geran-4 keeps its recorded roar. It gets its treble and its weight from
    a turbine on a test stand, loses a steady rumble and starts to billow."""
    rng = np.random.default_rng(404)
    stand = toneless_loop(steady(join(decode(205581)[14*RATE:int(26.5*RATE)], 12*RATE), .9))
    for suffix, share, tint in [
            ("_fly", .55, [(0,-40), (35,-18), (60,-7), (110,-4), (200,0), (900,1), (24000,0)]),
            ("_frame", .4, [(0,-40), (35,-18), (60,-6), (110,-3), (200,0), (3000,0), (24000,-6)]),
            ("_fly_far", .2, [(0,-40), (35,-14), (60,-5), (110,-2), (200,0), (1500,2), (24000,0)])]:
        former = decode("geran_4"+suffix)
        x = shape(former, tint)
        part = join(resample(stand, rng.uniform(0, len(stand)) + np.arange(len(x)+RATE//2)), len(x))
        x = unit(x) + share*unit(shape(part, [(0,-60), (200,-18), (500,-4), (1500,0)]
                                            + ([(2600,-12), (4000,-28), (24000,-80)] if suffix == "_fly_far"
                                               else [(5000,0), (9000,-4), (24000,-30)])))
        x = swell(x, rng, .2, (0, 90, 150, 260, 450, 800, 1400, 2400, 4200, 30000))
        x = x*np.exp(.09*noise(rng, len(x), .05))
        write("geran_4"+suffix, steady(x, .7), former)


FLAT = [(0,-70), (90,-40), (150,-8), (210,0), (24000,0)]


def kvn():
    quad("kvn", Craft(11, (-.017,-.006,.007,.016), (.0140,.28), (.0045,.07), 240, .62, 1.9), {
        "_low": ([("kvn_low",190.,1)], [(0,-20), (80,-4), (150,0), (230,1), (900,0), (2500,1), (6000,3), (24000,3)], .42),
        "_fly": ([("kvn_low",190.,.55), ("kvn_high",297.5,.75)], [(0,-20), (80,-4), (150,0), (230,1), (900,1), (2500,2), (6000,3), (24000,3)], .50),
        "_high": ([("kvn_high",297.5,1)], [(0,-20), (80,-6), (150,-2), (230,0), (900,2), (2500,4), (6000,4), (24000,3)], .62)},
        [(0,-40), (350,-6), (800,0), (3000,0), (9000,-9), (24000,-30)],
        [(0,-12), (120,-4), (300,0), (1200,0), (3000,-1), (24000,-8)],
        [(0,-70), (60,-30), (95,-7), (120,-4), (210,0), (24000,0)],
        [(854464,.6,6.6,.55), (854465,.1,4.6,.4)])


def swift():
    quad("fpv", Craft(12, (-.010,-.004,.004,.010), (.0115,.15), (.0050,.045), 385, .55, 1.7), {
        "_low": ([("fpv_low",321.,1)], [(0,-30), (250,-6), (380,0), (1200,1), (3500,5), (7000,6), (24000,4)], .36),
        "_fly": ([("fpv_low",321.,.55), ("fpv_high",499.,.75)], [(0,-30), (250,-6), (380,0), (1200,2), (3500,6), (7000,7), (24000,5)], .42),
        "_high": ([("fpv_high",499.,1)], [(0,-30), (250,-8), (380,-1), (1200,2), (3500,7), (7000,8), (24000,6)], .50)},
        [(0,-60), (600,-10), (1500,0), (5000,1), (10000,-6), (24000,-30)],
        [(0,-30), (200,-10), (600,-2), (1500,1), (4000,3), (24000,-3)],
        [(0,-70), (150,-40), (280,-8), (360,0), (24000,0)],
        [(854466,10.2,16.2,.85)])


def mavic():
    quad("mavic", Craft(13, (-.006,-.002,.003,.006), (.0080,.40), (.0034,.09), 318, .5, 1.5), {
        "_fly": ([("mavic_fly",318.,1)], [(0,-30), (150,-8), (300,-3), (640,0), (1200,1), (3000,3), (6000,2), (24000,0)], .40)},
        [(0,-60), (500,-8), (1200,0), (4000,-2), (9000,-12), (24000,-30)],
        [(0,-30), (200,-8), (500,0), (1500,0), (4000,-1), (24000,-8)], FLAT)


def lancet():
    wing("lancet", Craft(14, (0,), (.0062,.30), (.0026,.06), 282, .6, 1.5), [("lancet_fly",282.,1)],
        [(0,-70), (100,-24), (141,-9), (200,-4), (282,0), (24000,0)],
        [(0,-30), (120,-8), (280,0), (900,1), (2200,3), (3200,6), (4600,5), (8000,1), (24000,-3)], .62,
        [(0,-30), (250,-8), (900,0), (3000,3), (7000,0), (24000,-10)],
        [(0,-60), (700,-10), (1800,0), (5000,2), (10000,-6), (24000,-30)])


def bulava():
    # Three blades: the same shaft gives half as many strokes again.
    wing("bulava", Craft(15, (0,), (.0058,.35), (.0022,.08), 375, .6, 1.2), [("bulava_fly",304.,1)],
        [(0,-70), (120,-30), (200,-9), (300,0), (24000,0)],
        [(0,-30), (160,-8), (360,1), (800,2), (1600,1), (3200,1), (6000,2), (24000,-2)], .46,
        [(0,-30), (200,-6), (700,1), (1800,1), (5000,-3), (24000,-12)],
        [(0,-60), (400,-8), (1000,0), (3000,0), (8000,-10), (24000,-30)])


def hornet():
    wing("hornet", Craft(16, (0,), (.0050,.40), (.0020,.07), 328, .58, 1.5), [("hornet_fly",328.,1)],
        [(0,-70), (82,-34), (164,-17), (240,-8), (328,0), (492,5), (656,5), (24000,7)],
        [(0,-30), (140,-9), (320,0), (900,2), (2000,2), (4500,4), (8000,4), (24000,0)], .52,
        [(0,-30), (300,-10), (1200,0), (3500,4), (7000,3), (24000,-6)],
        [(0,-60), (800,-10), (2000,0), (6000,2), (11000,-6), (24000,-30)], 2)


if __name__ == "__main__":
    SOURCE, RECORDED = Path(sys.argv[1]), Path(sys.argv[2])
    OUT = Path(sys.argv[3]) if len(sys.argv) > 3 else DEST
    FF = sys.argv[4] if len(sys.argv) > 4 else "ffmpeg"
    OUT.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor() as pool:
        for job in [pool.submit(build) for build in (kvn, swift, mavic, lancet, bulava, hornet, jet)]:
            job.result()
