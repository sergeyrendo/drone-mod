"""Build the Geran booster launch and the Geran-4 engine start.

python scripts/geran_launch.py [flight directory] [ffmpeg]

The booster used to be a clip from a video. It is now assembled from layers:
an ignition clap, a steady rocket roar that follows Hornet.boostPower, the
burnout and an echo from the terrain. Sources in the mod, all of them CC0
recordings by qubodup and craigsmith: igla_fire.ogg (clap) and igla_motor.ogg
(roar). The Geran-4 start is cut from its own finished geran_4_fly loop.

There are no steady low tones and no separate sharp clicks in the roar: the
first hums like a transformer, the second crackles like a Geiger counter.
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 48000
ROOT = Path(__file__).resolve().parents[1] / "src/main/resources/assets/kvn/sounds"
DEST = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "flight"
FF = sys.argv[2] if len(sys.argv) > 2 else "ffmpeg"
# Seconds after release, from Hornet.BOOST_FADE and BOOST_DROP.
FADE, DROP = 39/20, 49/20


def decode(path):
    buf = subprocess.check_output([FF, "-v", "error", "-i", str(path), "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-"])
    return np.frombuffer(buf, dtype="<f4").astype(float)


def encode(path, x):
    subprocess.run([FF, "-y", "-v", "error", "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-",
                    "-map_metadata", "-1", "-c:a", "libvorbis", "-q:a", "6", str(path)],
                   input=x.astype("<f4").tobytes(), check=True)


def unit(x):
    return x / np.sqrt(np.mean(x*x))


def shape(x, points):
    """Zero-phase equaliser, points are (Hz, dB) joined on a logarithmic scale."""
    n = len(x) + RATE//2
    hz = np.maximum(1, np.fft.rfftfreq(n, 1/RATE))
    f, db = zip(*points)
    return np.fft.irfft(np.fft.rfft(x, n) * 10**(np.interp(np.log(hz), np.log(f), db)/20), n)[:len(x)]


def drift(rng, n, hz):
    """Slow random curve with unit deviation and nothing above hz."""
    f = np.fft.rfftfreq(n, 1/RATE)
    x = np.fft.irfft(np.fft.rfft(rng.standard_normal(n)) * np.exp(-.5*(f/hz)**2), n)
    return (x-x.mean()) / x.std()


def curve(t, *points):
    x, y = zip(*points)
    return np.interp(t, x, y)


def smoothstep(t, a, b):
    u = np.clip((t-a)/(b-a), 0, 1)
    return u*u*(3-2*u)


def stretch(x, n, speed, start=0):
    """Play a loop from a given place, speed may change from sample to sample."""
    at = start + np.cumsum(np.broadcast_to(speed, n))
    return np.interp(at, np.arange(len(x)), x, period=len(x))


def add(x, layer, seconds):
    i = round(seconds*RATE)
    n = min(len(layer), len(x)-i)
    x[i:i+n] += layer[:n]


def echo(x, rng, seconds, high):
    """Open ground: a few late reflections that merge into a dark tail."""
    n = round(seconds*RATE)
    t = np.arange(n)/RATE
    tail = rng.standard_normal(n) * np.exp(-t*6.9/seconds) * smoothstep(t, .04, .22)
    tail *= .035
    for at, level in [(.131, .6), (.217, .5), (.342, .38), (.51, .25)]:
        add(tail, level*np.hanning(97)/48, at)
    tail = shape(tail, [(20,-30), (70,-4), (160,0), (high,-3), (high*3,-26), (24000,-70)])
    size = len(x)+n
    return np.fft.irfft(np.fft.rfft(x, size)*np.fft.rfft(tail, size), size)[:len(x)]


def master(x, level, peak):
    """Raise the average level without flattening the first clap to a click."""
    loud = np.sqrt(np.convolve(x*x, np.hanning(4801)/2400, "same"))
    top = np.percentile(loud, 90)
    x = x/top * (top/np.maximum(loud, .25*top))**.10
    x = np.tanh(x*level/peak)*peak
    fade = round(.25*RATE)
    x[-fade:] *= np.cos(np.linspace(0, np.pi/2, fade))**2
    return x


def booster():
    rng = np.random.default_rng(4)
    fire, motor = unit(decode(ROOT/"igla_fire.ogg")[round(.3*RATE):round(.72*RATE)]), unit(decode(ROOT/"igla_motor.ogg"))
    n = round(3.9*RATE)
    t = np.arange(n)/RATE

    # Thrust as it is drawn: full power, then half a second of burnout.
    left = np.clip((DROP-t)/(DROP-FADE), 0, 1)
    power = left*left*(3-2*left)
    thrust = (.35*smoothstep(t, .01, .05)+.65*smoothstep(t, .06, .30))*power
    # The charge burns out in uneven gulps instead of a plain fade.
    gulps = 1 - .55*smoothstep(t, FADE, DROP)*(.5+.5*np.cos(2*np.pi*(t-FADE)*(7+3*(t-FADE))))
    gust = np.exp(.10*drift(rng, n, 4) + .13*drift(rng, n, 17))

    # Two reads of the recording at different speeds, never in step.
    body = stretch(motor, n, .58+.05*power, 9000) + .8*stretch(motor, n, .92+.05*power, 151000)
    body = shape(body, [(20,-40), (90,-4), (220,3), (500,1), (1100,3), (2600,4), (6000,-2), (14000,-20), (24000,-60)])
    rumble = shape(rng.standard_normal(n), [(20,-40), (38,-8), (62,0), (110,-1), (190,-7), (420,-22), (1200,-50), (24000,-90)])
    rumble = unit(rumble)*np.exp(.24*drift(rng, n, 9))
    hiss = unit(shape(rng.standard_normal(n), [(20,-90), (900,-30), (2400,-4), (4200,0), (7500,-6), (14000,-20), (24000,-50)]))
    # The aircraft flies away from the launcher, so the top goes first.
    away = smoothstep(t, .35, 2.3)
    dull = unit(shape(body, [(20,0), (500,0), (1400,-3), (4000,-14), (24000,-60)]))
    roar = (unit(body)*(1-.75*away) + .85*dull*away)*(1-.30*away)
    roar = (roar + .80*rumble*(1-.2*away) + .30*hiss*(1-away)**1.5)*thrust*gust*gulps
    roar *= .9 + .35*np.exp(-t/.5)

    # Ignition: the recorded clap, a soft pressure wave and a breath of flame.
    clap = np.zeros(n)
    add(clap, 1.9*stretch(fire, len(fire), .83)[:round(.4*RATE)]*np.exp(-np.arange(round(.4*RATE))/RATE/.13), .004)
    wave = 46*t + 62*.055*(1-np.exp(-t/.055))
    clap += 3.2*np.sin(2*np.pi*wave)*np.exp(-t/.105)*smoothstep(t, 0, .006)
    clap += .9*hiss*np.exp(-t/.045)*smoothstep(t, 0, .003)
    # The empty booster lets go with a dull pop.
    pop = np.zeros(n)
    late = np.maximum(0, t-DROP+.06)
    pop += (t > DROP-.06)*(.62*np.sin(2*np.pi*(64*late+1.5*(1-np.exp(-late/.03))))+.3*dull)*np.exp(-late/.075)*smoothstep(late, 0, .006)
    dry = roar+clap+pop

    near = dry + .85*echo(dry, rng, 1.5, 900)
    encode(DEST/"geran_booster.ogg", master(near, .42, .93))
    far = shape(dry, [(20,-30), (55,-3), (120,0), (420,0), (900,-4), (2200,-20), (6000,-50), (24000,-90)])
    far = .75*far + 1.5*echo(far, rng, 1.5, 620)
    encode(DEST/"geran_booster_far.ogg", master(far, .29, .9))


def engine():
    """Turbine run-up, light-up of the fuel, then the roar that the flight loop takes over."""
    rng = np.random.default_rng(11)
    loop = unit(decode(DEST/"geran_4_fly.ogg"))
    n = round(1.9*RATE)
    t = np.arange(n)/RATE
    revs = .30 + .70*smoothstep(t, -.1, 1.2)
    lit = smoothstep(t, .50, .86)

    # A band of air noise that climbs with the revs. Plain sines would be a siren.
    phase = 2*np.pi*np.cumsum(620+2050*revs**1.5)/RATE
    whine = np.zeros(n)
    for ratio, width, level in [(1, 70, 1), (1.503, 110, .5), (2.01, 150, .30)]:
        real, imag = drift(rng, n, width), drift(rng, n, width)
        whine += level*(real*np.cos(ratio*phase)+imag*np.sin(ratio*phase))
    whine = unit(whine)*curve(t, (0,0), (.08,.3), (.55,.8), (.95,.62), (1.35,.28), (1.9,0))
    breath = unit(stretch(loop, n, revs, 30000))*(.25+.35*smoothstep(t, 0, .6))
    roar = unit(stretch(loop, n, .62+.38*smoothstep(t, .5, 1.25), 150000))*lit
    gust = np.exp(.10*drift(rng, n, 7))
    low = unit(shape(rng.standard_normal(n), [(20,-40), (50,-5), (85,0), (150,-4), (300,-18), (900,-50), (24000,-90)]))
    after = np.maximum(0, t-.5)
    whoomp = low*smoothstep(after, 0, .07)*np.exp(-after/.17)
    x = (.50*whine + breath + 1.0*roar + .35*low*lit + 1.25*whoomp)*gust
    x *= smoothstep(t, 0, .07)*(1-smoothstep(t, 1.15, 1.9))
    near = x + .35*echo(x, rng, .8, 1300)
    encode(DEST/"geran_4_start.ogg", master(near, .30, .9))
    far = shape(x, [(20,-30), (70,-2), (160,0), (700,-1), (1500,-8), (3500,-26), (8000,-60), (24000,-90)])
    encode(DEST/"geran_4_start_far.ogg", master(.8*far+echo(far, rng, .9, 700), .22, .9))


booster()
engine()
