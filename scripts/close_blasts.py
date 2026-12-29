"""Build the contact perspective from the existing drone recordings. Run from repo root."""
import csv
import json
import numpy as np
from mix_blasts import R, assets, band, db, fade, peak, profiles, read, rms, save, studio


def pressure(x):
    # Reinforce the original low end and prolong its decay with diffuse returns.
    low = band(x, 36, 135)
    y = band(x, 28, 15500) + 1.2 * low
    for delay, weight in ((.047, .42), (.119, -.34), (.202, .29), (.318, .18)):
        n = round(delay * R)
        y[n:] += low[:-n] * weight
    # Let quiet body and reflections carry much of the extra energy. A smooth
    # gain envelope preserves leading edges without hard clipping loud peaks.
    step = R // 50
    blocks = np.pad(y, (0, -len(y) % step)).reshape(-1, step)
    level = np.sqrt(np.mean(blocks**2, axis=1))
    env = np.convolve(np.pad(level, 2, mode='edge'), [.1, .2, .4, .2, .1], 'valid')
    y /= np.interp(np.arange(len(x)), (np.arange(len(env))+.5)*step, env+.018)**.67
    fade(y, .0005, .065)
    target = 3 * rms(x)
    lo, hi = 0, 16
    for _ in range(20):
        g = (lo+hi)/2
        out = .82*np.tanh(g*y)
        if rms(out) < target:
            lo = g
        else:
            hi = g
    return out


def main():
    catalog = json.loads((assets.parent.parent/'sounds.json').read_text('utf8'))
    rows = []
    for name in profiles:
        key = 'flight_'+name+'_blast'
        originals = catalog[key]['sounds']
        close = catalog[key+'_close']['sounds']
        assert len(originals) == len(close) == 3
        for src, dst in zip(originals, close):
            assert dst['name'] == src['name']+'_close'
            stem = src['name'].split('/')[-1]
            x = read(assets/(stem+'.ogg'))
            path = assets/(stem+'_close.ogg')
            save(path, pressure(x), '-c:a', 'libvorbis', '-q:a', '8')
            y = read(path)
            ratio = rms(y)/rms(x)
            bass = rms(band(y, 36, 135))/rms(band(x, 36, 135))
            assert abs(len(x)-len(y)) < 1025 and 2.9 < ratio < 3.1 and peak(y) < .98, stem
            rows.append((stem, round(ratio, 3), db(bass), db(peak(y))))
    studio.mkdir(exist_ok=True, parents=True)
    with (studio/'close.csv').open('w', newline='') as f:
        writer = csv.writer(f)
        writer.writerow(['file', 'RMS ratio', '36-135 Hz change dB', 'peak dBFS'])
        writer.writerows(rows)
    print(len(rows), 'decoded. RMS, bass boost and peak ranges:', np.min([r[1:] for r in rows], axis=0),
          np.max([r[1:] for r in rows], axis=0))


if __name__ == '__main__':
    main()
