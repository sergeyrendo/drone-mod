"""Build mono Geran motor sounds from the takes in SOUND_CREDITS.md.

python scripts/geran_audio.py <directory with ID.source files> [ffmpeg]
python scripts/geran_audio.py --jet <supplied flyover.mp4> [ffmpeg]
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 48000
DEST = Path(__file__).resolve().parents[1] / "src/main/resources/assets/kvn/sounds/flight"


def take(number, start, seconds):
    path = Path(sys.argv[1]) / f"{number}.source" if number is not None else Path(sys.argv[2])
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


def flyover():
    # Leave the actual pass transient out of the sustained beds. Compensate
    # the moving microphone level before joining the approach and departure.
    def bed(start, duration, rate, low, high):
        x = band(take(None, start, duration), low, high)
        rms = np.sqrt(np.mean(x[:len(x)//2400*2400].reshape(-1,2400)**2, axis=1))
        envelope = np.convolve(np.pad(rms, 3, mode="edge"), np.hanning(7)/3, mode="valid")
        gain = np.interp(np.arange(len(x)), 1200 + 2400*np.arange(len(rms)), envelope)
        return loop(x / np.maximum(.08, gain)**.88, rate, .38)

    wash = bed(4.39, 3.96, .97, 1350, 8200)
    close = bed(5.12, 3.34, .98, 67, 6600)
    close = unit(close + .32*repeat_to_fit(bed(3.52, 2.14, .94, 80, 1800), len(close)))
    medium = bed(7.21, 4.30, 1.06, 78, 3450)
    far = bed(.41, 4.06, .94, 93, 1850)
    far = unit(far + .27*repeat_to_fit(band(medium, 100, 900), len(far)))
    for name, source, level in [("fly", close, .113), ("frame", medium, .098),
                                ("fly_far", far, .081), ("air", wash, .049)]:
        output("geran_4_"+name, source, level)
    for suffix, source in [("", medium + .54*repeat_to_fit(close, len(medium))), ("_far", far)]:
        output("geran_4_start"+suffix, ramp(source, 1.24, .43, 1.), .089,
               [(0,0),(.11,.24),(.64,.88),(.83,1),(1,0)])
        output("geran_4_stop"+suffix, ramp(source, 1.51, .99, .39), .061,
               [(0,0),(.055,1),(.42,.64),(1,0)])
    output("geran_4_flyby", band(take(None, 5.18, 2.62), 85, 8300), .101,
           [(0,0),(.19,.44),(.41,1),(.63,.86),(1,0)])


if __name__ == "__main__" and sys.argv[1] == "--jet":
    FF = sys.argv[3] if len(sys.argv)>3 else "ffmpeg"
    flyover()
elif __name__ == "__main__":
    FF = sys.argv[2] if len(sys.argv)>2 else "ffmpeg"
    # Keep the sustained part of the flyover, clear of the impacts.
    field = band(loop(take(785113, 180, 8.8), 1), 103, 2100)
    prop = band(loop(take(176969, 8.15, 4.05), .56), 63, 4200)
    air = band(loop(take(176972, 13, 7), .85), 460, 4600)
    motor("geran_2", prop + .45*repeat_to_fit(field, len(prop)), air, field)
