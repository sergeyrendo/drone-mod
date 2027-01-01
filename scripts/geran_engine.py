"""Clean up the Geran-2 flight loops taken from the supplied videos.

python scripts/geran_engine.py <directory with the --prop-videos loops> [output directory] [ffmpeg]

Reads geran_2_fly, geran_2_frame and geran_2_fly_far as geran_audio.py
--prop-videos leaves them (commit 3772a38) and writes the finished loops and
geran_2_stop. Never feed it its own output. Run GeranStart.java afterwards,
it is cut from the finished loops.

Only the recorded motor remains. An octave below the blades used to be added,
a constant tone near 100 Hz that hums like a transformer box. Do not bring a
steady low tone back. Sharp or random strokes crackle like a Geiger counter
when the aircraft is close, so nothing of the kind is added either.
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 48000
BLADES = 210.
DEST = Path(__file__).resolve().parents[1] / "src/main/resources/assets/kvn/sounds/flight"


def decode(path):
    buf = subprocess.check_output([FF, "-v", "error", "-i", str(path), "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-"])
    return np.frombuffer(buf, dtype="<f4").astype(float)


def unit(x):
    return x / np.sqrt(np.mean(x*x))


def shape(x, points):
    # Every operation here is circular, so that the loops stay seamless.
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    return np.fft.irfft(np.fft.rfft(x) * 10**(np.interp(hz, *zip(*points))/20), len(x))


def smooth(x, seconds):
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    return np.fft.irfft(np.fft.rfft(x) * np.exp(-.5*(hz*2*np.pi*seconds)**2), len(x))


def noise(rng, n, seconds):
    x = smooth(rng.standard_normal(n), seconds)
    return (x-x.mean()) / x.std()


def resample(x, positions):
    return np.interp(positions, np.arange(len(x)), x, period=len(x))


def tune(x, rng):
    """Bring the blade tone of every loop to 210 Hz, with a slight hunting of the revs."""
    hz = np.fft.fftfreq(len(x), 1/RATE)
    note = np.fft.ifft(np.fft.fft(x) * ((hz > 190) & (hz < 230)) * 2)
    turns = np.angle(np.sum(note[1:]*np.conj(note[:-1]))) / (2*np.pi) * len(x)
    n = round(round(turns/2)*2*RATE/BLADES)
    hunting = .0016*noise(rng, n, .16) + .0011*noise(rng, n, .5)
    rate = 1 + hunting - hunting.mean()
    return resample(x, (np.cumsum(rate)-rate[0]) * len(x)/n)


def flutter(x, rng):
    """Quick unevenness of the revs, so that no tone stands still."""
    n = len(x)
    drift = .0012*noise(rng, n, .045) + .0018*noise(rng, n, .22)
    positions = np.cumsum(1 + drift - drift.mean())
    positions -= positions[0]
    return resample(x, positions * n/(positions[-1]+1))


def steady(x, seconds, amount):
    level = np.sqrt(np.maximum(1e-9, smooth(x*x, seconds)))
    return x / (level/level.mean())**amount


def calm(x):
    # The phone microphone crackles on a close pass. Level each band by itself
    # over a few milliseconds, the blade tones are far longer than that.
    rest = shape(x, [(0,0), (600,0), (700,-90), (24000,-90)])
    parts = [rest]
    for low, high in [(600,1200), (1200,2400), (2400,4800), (4800,9600)]:
        # Neighbouring slopes add up to one, so nothing is lost at the joins.
        hz = np.fft.rfftfreq(len(x), 1/RATE)
        gain = np.clip((hz-low)/100+1, 0, 1) - np.clip((hz-high)/100+1, 0, 1)
        band = np.fft.irfft(np.fft.rfft(x)*gain, len(x))
        parts.append(steady(band, .004, .7))
    return sum(parts)


def clean(name, seed):
    rng = np.random.default_rng(seed)
    x = flutter(tune(unit(decode(SOURCE / f"geran_2_{name}.ogg")), rng), rng)
    # Everything below the blades is the former added octave, not the recording.
    x = unit(shape(x, [(0,-90), (140,-90), (185,0), (24000,0)]))
    return unit(calm(steady(x, .25, .7))), rng


def ruffle(x, rng):
    """Let each group of harmonics swell by itself. A real exhaust never holds a chord."""
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    spectrum = np.fft.rfft(x)
    edges = [0, 300, 520, 730, 940, 1150, 1360, 1570, 1900, 2600, RATE/2+1]
    return unit(sum(np.fft.irfft(spectrum*((hz >= low) & (hz < high)), len(x)) * np.exp(.22*noise(rng, len(x), .09))
                    for low, high in zip(edges, edges[1:])))


def finish(x, rng, tint):
    x = ruffle(x, rng)
    wash = shape(rng.standard_normal(len(x)), [(0,-60), (78,-40), (130,0), (700,0), (1400,-18), (24000,-70)])
    x = shape(unit(x + .16*unit(wash)), tint)
    return shape(x, [(0,-90), (45,-90), (85,0), (24000,0)])


def write(name, x, level, envelope=None):
    if envelope is not None:
        x = x * np.interp(np.linspace(0, 1, len(x)), *zip(*envelope))
    y = .86 * np.tanh(unit(x)*level/.86)
    subprocess.run([FF, "-y", "-v", "error", "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-",
                    "-c:a", "libvorbis", "-q:a", "6", str(OUT / f"{name}.ogg")],
                   input=y.astype("<f4").tobytes(), check=True)


def coast(x):
    n = int(1.36*RATE)
    t = np.linspace(0, 1, n)
    return resample(x, np.cumsum(.99 - .45*t*t*(3-2*t)))


if __name__ == "__main__":
    SOURCE = Path(sys.argv[1])
    OUT = Path(sys.argv[2]) if len(sys.argv) > 2 else DEST
    FF = sys.argv[3] if len(sys.argv) > 3 else "ffmpeg"
    near, rng = clean("fly", 40)
    near = finish(near, rng, [(0,0), (1000,0), (2000,-3), (4000,-8), (9000,-16), (24000,-40)])
    # The middle recording alone is nearly pure tone. Roughen it with the near one.
    middle, rng = clean("frame", 41)
    rough, _ = clean("fly", 31)
    rough = resample(rough, np.arange(len(middle)) * len(rough)/len(middle))
    middle = finish(unit(middle + .75*rough), rng, [(0,0), (1400,0), (2600,-3), (5000,-12), (24000,-50)])
    far, rng = clean("fly_far", 42)
    far = finish(far, rng, [(0,0), (900,0), (1800,-3), (4000,-28), (24000,-70)])
    for name, source, level in [("fly", near, .100), ("frame", middle, .088), ("fly_far", far, .072)]:
        write("geran_2_"+name, source, level)
    for suffix, source in [("", near), ("_far", far)]:
        write("geran_2_stop"+suffix, coast(source), .055, [(0,0),(.07,.94),(.38,.66),(.78,.19),(1,0)])
