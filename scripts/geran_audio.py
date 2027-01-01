"""Build mono Geran motor sounds from the takes in SOUND_CREDITS.md.

python scripts/geran_audio.py <directory with ID.source files> [ffmpeg]
python scripts/geran_audio.py --starter <starter.mp4> [ffmpeg]
python scripts/geran_audio.py --prop-videos <directory with five videos> [ffmpeg]
python scripts/geran_audio.py --jet-videos <directory with five videos> [ffmpeg]
python scripts/geran_audio.py --jet <supplied flyover.mp4> [ffmpeg]
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 48000
DEST = Path(__file__).resolve().parents[1] / "src/main/resources/assets/kvn/sounds/flight"


def take(number, start, seconds):
    if isinstance(number, Path):
        path = number
    elif number is None:
        path = Path(sys.argv[2])
    else:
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


def level_bed(x):
    # Follow slow changes in the recording level, preserving short transients.
    rms = np.sqrt(np.mean(x[:len(x)//2400*2400].reshape(-1, 2400)**2, axis=1))
    levels = np.convolve(np.pad(rms, 4, mode="edge"), np.hanning(9)/4, mode="valid")
    gain = np.interp(np.arange(len(x)), 1200+2400*np.arange(len(rms)), levels)
    return x / np.maximum(.15, gain)**.84


def tone(x, points):
    hz = np.fft.rfftfreq(len(x), 1/RATE)
    gain = 10**(np.interp(hz, *zip(*points))/20)
    return unit(np.fft.irfft(np.fft.rfft(x)*gain, len(x)))


def open_air(x, bass):
    # Ease the phone-mic resonance, restore low-end weight from the
    # same take an octave down. Keep whole periods for seamless looping.
    wide = tone(x, [(0,-24), (58,-1), (120,0), (210,-7), (420,-8),
                    (650,-4), (930,1), (1640,3), (4400,2), (8300,-6)])
    low = band(x, 125, 245)
    half = np.interp(np.arange(len(x))*.5, np.arange(len(x)), low)
    half = repeat_to_fit(loop(half, 1, .37), len(x))
    return unit(wide + bass*band(half, 49, 128))


def starter(path):
    # Preserve the ignition transient and mix the air and body of the same recording.
    x = take(path, 11.597, 2.17)
    core = ramp(band(x, 60, 12000), 2.42, .95, .83)
    rumble = ramp(band(x, 91, 360), 2.42, .57, .46)
    full = tone(core, [(0,-20), (82,4), (146,2), (330,-5), (650,-2),
                       (1200,0), (3500,4), (8800,0)]) + .71*rumble
    shape = [(0,0),(.006,1),(.25,.98),(.67,.78),(.91,.37),(1,0)]
    output("geran_booster", full, .187, shape)
    output("geran_booster_far", band(full, 58, 1720), .105, shape)


def prop_videos(directory):
    files = ["7613865381895228680", "7564121377893043476", "7639748981895384341",
             "7678831863980461332", "7652777154819689749"]

    def clip(index, start, end, low, high):
        path = directory / (files[index] + "@uasaverbot.mp4")
        return band(take(path, start, end-start), low, high)

    def sustain(x, tones, overlap):
        # Undo the recorded pass on sustained sounds only. Roughly align
        # the blade harmonics before the game applies its own Doppler shift.
        hz = np.interp(np.linspace(0, 1, len(x)), np.linspace(0, 1, len(tones)), tones)
        pos = np.cumsum(hz/210)
        y = np.interp(np.arange(1, pos[-1]), pos, x)
        return loop(level_bed(y), 1, overlap)

    far = sustain(clip(1, 41.32, 51.74, 93, 1700), [181, 180, 178, 175, 175, 173], .74)
    middle = sustain(clip(3, .11, 6.92, 95, 3900), [264, 259, 253, 248, 242, 237], .62)
    near = sustain(clip(4, .36, 5.60, 125, 5200), [232, 232, 230, 228, 226, 218], .58)
    air = sustain(clip(0, 1.61, 4.12, 1620, 7900), [250, 245, 232, 221, 200], .26)
    # The client checks six to twelve seconds per loop. Stagger the
    # second take to vary the air texture without changing blade pitch.
    near = np.tile(near, 2) + .12*repeat_to_fit(air, 2*len(near))
    air = np.tile(air, 3) + .28*repeat_to_fit(band(near, 2350, 6600), 3*len(air))
    near, middle, far = (open_air(x, .61) for x in (near, middle, far))
    for name, source, level in [("fly", near, .111), ("frame", middle, .093),
                                ("fly_far", far, .075), ("air", air, .053)]:
        output("geran_2_"+name, source, level)
    approach = clip(2, .14, 2.12, 144, 2250)
    for suffix, source, coast in [("", approach, near), ("_far", band(approach, 140, 780), far)]:
        output("geran_2_start"+suffix, ramp(source, 1.48, .74, 1.17), .072,
               [(0,0),(.12,.3),(.47,1),(.74,.53),(1,0)])
        output("geran_2_stop"+suffix, ramp(coast, 1.36, .99, .54), .055,
               [(0,0),(.07,.94),(.38,.66),(.78,.19),(1,0)])
    # A held descending note, with no recorded pass or repeated attacks.
    edge = sustain(clip(4, 2.68, 5.41, 855, 5950), [230, 228, 227, 221], .32)
    dive = np.tile(edge, 3)
    dive = tone(dive, [(0,-24), (1100,-9), (1500,1), (1670,9), (1800,2),
                       (2250,-2), (2530,5), (3300,0)]) + .36*repeat_to_fit(air, len(dive))
    output("geran_2_dive", dive, .100)
    output("geran_2_flyby", clip(0, 3.72, 6.95, 98, 890), .062,
           [(0,0),(.08,.85),(.17,1),(.43,.64),(.71,.29),(1,0)])


def jet_pass(path):
    # One moving pass only. Leave the ignition transient with the booster.
    # Use the rising motor tone under the rush, then let the rough exhaust decay.
    roar = take(path, 12.34, 1.65)
    body = ramp(band(roar, 74, 6200), 1.96, 1.06, .60)
    growl = ramp(band(take(path, 8.85, 2.67), 64, 1300), 1.96, 1.18, .78)
    low = ramp(band(roar, 68, 215), 1.96, .94, .58)
    body = tone(body, [(0,-22), (88,1), (260,-3), (580,2), (960,1), (1850,-1), (4400,2), (8100,-6)])
    shape = [(0,0),(.035,.40),(.10,.87),(.26,1),(.46,.93),(.64,.67),(.85,.35),(1,0)]
    output("geran_4_flyby", body + .61*growl + .38*low, .153, shape)


def jet_videos(directory):
    files = ["7663539461355048213@uasaverbot", "7624083909206084884@uasaverbot",
             "7674589902012517648@uasaverbot", "Download (5)"]

    def clip(index, start, end, low, high):
        path = directory / (files[index] + ".mp4")
        x = band(take(path, start, end-start), low, high)
        # Suppress passing knocks and regular low motor pulses. Retain the
        # recorded phases and the moving higher-frequency whistle.
        size = 4096
        hop = size//4
        window = np.hanning(size)
        frames = np.lib.stride_tricks.sliding_window_view(np.pad(x, size, mode="reflect"), size)[::hop]
        bins = np.fft.rfft(frames*window)
        hz = np.fft.rfftfreq(size, 1/RATE)
        magnitude = np.abs(bins)
        reference = np.median(magnitude, axis=0)
        bins *= (1 - np.exp(-(hz/175)**8)) / np.sqrt(1+(magnitude/(1.6*reference+1e-8))**2)
        result = np.zeros(len(x)+2*size)
        for i, frame in enumerate(np.fft.irfft(bins)):
            result[i*hop:i*hop+size] += frame*window
        return unit(result[size:-size])

    def bed(*args):
        x = clip(*args)
        return unit(loop(level_bed(x), 1, .32))

    def pair(a, b, amount, repeats):
        base = np.tile(a, repeats)
        return base + amount*repeat_to_fit(b, len(base))

    far = pair(bed(1, .14, 3.22, 142, 1450), bed(2, .83, 2.36, 185, 690), .57, 3)
    middle = pair(bed(1, 3.28, 7.93, 165, 3100), bed(2, .83, 2.36, 204, 1080), .43, 2)
    close = pair(bed(3, 4.53, 8.39, 295, 5300), bed(1, 1.32, 4.36, 215, 1160), .62, 2)
    # Use only the upper air noise of the first recording.
    wind = pair(bed(1, 5.09, 9.59, 1550, 7200), bed(0, 5.28, 7.76, 2600, 7500), .23, 2)
    # Remove the descending whistle from level flight. Extract its moving
    # spectral ridge from the overhead pass, not a fixed generated sine.
    close = tone(close, [(0,0), (2470,0), (2720,-24), (3040,-24), (3270,0)])
    close, middle, far = (open_air(x, .81) for x in (close, middle, far))
    rush = clip(3, 1.09, 2.34, 980, 8200)
    trail = take(directory / "Download (5).mp4", 4.78, 3.54)
    hz = np.interp(np.linspace(0,1,len(trail)), [0,.22,.6,1], [2980,2920,2830,2755])
    pos = np.cumsum(hz/2770)
    stable = np.interp(np.arange(1,pos[-1]), pos, trail)
    ridge = tone(stable, [(0,-65), (2690,-34), (2750,1), (2770,9), (2790,1), (2850,-32), (8000,-43)])
    note = unit(np.tile(loop(level_bed(ridge), 1.09, .33), 3))
    rush = repeat_to_fit(loop(rush, 1, .29), len(note))
    output("geran_4_dive", .87*note + .65*rush + .43*repeat_to_fit(wind, len(note)), .081)
    for name, source, level in [("fly", close, .111), ("frame", middle, .096),
                                ("fly_far", far, .082), ("air", wind, .071)]:
        output("geran_4_"+name, source, level)
    for suffix, source in [("", close), ("_far", far)]:
        output("geran_4_start"+suffix, ramp(source, 1.25, .81, 1), .053,
               [(0,0),(.13,.3),(.45,1),(.7,.56),(1,0)])
        output("geran_4_stop"+suffix, ramp(source, 1.42, 1, .71), .044,
               [(0,0),(.08,.9),(.3,.8),(.74,.22),(1,0)])
    jet_pass(directory / "Download (4).mp4")


if __name__ == "__main__" and sys.argv[1] == "--starter":
    FF = sys.argv[3] if len(sys.argv)>3 else "ffmpeg"
    starter(Path(sys.argv[2]))
elif __name__ == "__main__" and sys.argv[1] == "--prop-videos":
    FF = sys.argv[3] if len(sys.argv)>3 else "ffmpeg"
    prop_videos(Path(sys.argv[2]))
elif __name__ == "__main__" and sys.argv[1] == "--jet-videos":
    FF = sys.argv[3] if len(sys.argv)>3 else "ffmpeg"
    jet_videos(Path(sys.argv[2]))
elif __name__ == "__main__" and sys.argv[1] == "--jet":
    FF = sys.argv[3] if len(sys.argv)>3 else "ffmpeg"
    flyover()
elif __name__ == "__main__":
    FF = sys.argv[2] if len(sys.argv)>2 else "ffmpeg"
    # Keep the sustained part of the flyover, clear of the impacts.
    field = band(loop(take(785113, 180, 8.8), 1), 103, 2100)
    prop = band(loop(take(176969, 8.15, 4.05), .56), 63, 4200)
    air = band(loop(take(176972, 13, 7), .85), 460, 4600)
    motor("geran_2", prop + .45*repeat_to_fit(field, len(prop)), air, field)
