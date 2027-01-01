"""Build mono Geran motor sounds from the Freesound takes in SOUND_CREDITS.md.

python scripts/geran_audio.py <directory with ID.source files> [ffmpeg]
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 48000
DEST = Path(__file__).resolve().parents[1] / "src/main/resources/assets/kvn/sounds/flight"


def take(number, start, seconds):
    path = Path(sys.argv[1]) / f"{number}.source"
    buf = subprocess.check_output([FF, "-v", "error", "-ss", str(start), "-i", str(path),
                                   "-t", str(seconds), "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-"])
    return np.frombuffer(buf, dtype="<f4").astype(float)


def unit(x):
    return x / np.sqrt(np.mean(x*x))


def band(x, low, high):
    hz = np.fft.rfftfreq(len(x), 1 / RATE)
    gain = (1 - np.exp(-(hz / low)**4)) / (1 + (hz / high)**4)
    return unit(np.fft.irfft(np.fft.rfft(x) * gain, len(x)))


def loop(x, speed, overlap=.48):
    # Join inside the recording so the last and first samples remain neighbours.
    y = np.interp(np.arange(0, len(x)-1, speed), np.arange(len(x)), x)
    n = int(overlap*RATE)
    a = np.linspace(0, np.pi/2, n)
    return np.r_[y[n:-n], y[-n:]*np.cos(a) + y[:n]*np.sin(a)]


def repeat_to_fit(x, n):
    repeats = max(1, round(n / len(x)))
    return np.interp(np.arange(n) * (len(x)*repeats/n), np.arange(len(x)), x, period=len(x))


def ramp(x, seconds, first, last):
    t = np.linspace(0, 1, int(seconds*RATE))
    pos = np.cumsum(first + (last-first)*t*t*(3-2*t))
    return np.interp(pos, np.arange(len(x)), x, period=len(x))


def output(name, x, level, envelope=None):
    if envelope is not None:
        x = x * np.interp(np.linspace(0, 1, len(x)), *zip(*envelope))
    y = .86 * np.tanh(unit(x)*level/.86)
    # Guard against decoder padding between OpenAL loop iterations.
    if envelope is None:
        edge = np.sin(np.linspace(0, np.pi/2, RATE//250))**2
        y[:len(edge)] *= edge
        y[-len(edge):] *= edge[::-1]
    subprocess.run([FF, "-y", "-v", "error", "-f", "f32le", "-ar", str(RATE), "-ac", "1",
                    "-i", "-", "-c:a", "libvorbis", "-q:a", "6", str(DEST / f"{name}.ogg")],
                   input=y.astype("<f4").tobytes(), check=True)


def motor(prefix, main, air, distant):
    wind = repeat_to_fit(air, len(main))
    near = unit(main) + .19 * wind
    far = .76*band(near, 75, 1300) + .40*repeat_to_fit(distant, len(main))
    output(prefix+"_fly", near, .095)
    output(prefix+"_fly_far", far, .074)
    output(prefix+"_air", air, .057)
    output(prefix+"_frame", band(near, 70, 550) + .35*wind, .066)
    for suffix, source in [("",near), ("_far",far)]:
        start = ramp(source, 1.25, .43, .96)
        stop = ramp(source, 1.22, 1, .36)
        output(prefix+"_start"+suffix, start, .065, [(0,0),(.13,.3),(.55,1),(.8,.67),(1,0)])
        output(prefix+"_stop"+suffix, stop, .055, [(0,0),(.08,.9),(.3,.8),(.74,.22),(1,0)])
    output(prefix+"_flyby", ramp(near+.85*wind, 1.13, 1.17, .81), .068,
           [(0,0),(.23,.14),(.45,1),(.65,.66),(1,0)])


if __name__ == "__main__":
    FF = sys.argv[2] if len(sys.argv)>2 else "ffmpeg"
    # Keep the sustained part of the flyover, clear of the impacts.
    field = band(loop(take(785113, 180, 8.8), 1), 103, 2100)
    prop = band(loop(take(176969, 8.15, 4.05), .56), 63, 4200)
    air = band(loop(take(176972, 13, 7), .85), 460, 4600)
    motor("geran_2", prop + .45*repeat_to_fit(field, len(prop)), air, field)
    turbine = band(loop(take(534856, .43, 8.6), 1.12), 64, 3800)
    exhaust = band(loop(take("jet", 15, 8.7), .89), 270, 4800)
    whine = band(loop(take(128614, .04, 4.88), 1.19), 390, 3300)
    motor("geran_4", turbine + .57*repeat_to_fit(exhaust, len(turbine))
          + .56*repeat_to_fit(whine, len(turbine)), exhaust, whine)
