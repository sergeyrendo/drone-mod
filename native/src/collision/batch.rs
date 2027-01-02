//! Batched airframe queries. One JNI call for all parts and all nearby blocks.
use super::*;
use crate::airframe::{MAX_PARTS, SOCKET, STRIDE};

type Parts = [f64; STRIDE * MAX_PARTS];

fn body(part: &[f64]) -> Obb {
    // All callers iterate exactly STRIDE values: header, OBB, planes of a taper.
    Obb::unpack(part[9..24].try_into().unwrap())
}

fn planes(part: &[f64]) -> Option<&[f64]> {
    (part[24..27] != [0.; 3]).then(|| &part[24..])
}

fn pick(parts: &Parts, count: usize, sockets: bool, start: V, end: V) -> (i32, f64) {
    let line = sub(end, start);
    let length = dot(line, line).sqrt();
    let direction = if length < 1e-4 {
        [0.; 3]
    } else {
        line.map(|n| n / length)
    };
    let mut best = (-1, 0.);
    let mut closest = f64::INFINITY;
    for (i, part) in parts.chunks_exact(STRIDE).take(count).enumerate() {
        if (part[0] == SOCKET) != sockets {
            continue;
        }
        let center = xyz(&part[2..]);
        let t = body(part).pick(sub(start, center), sub(end, center), planes(part));
        if t < 0. {
            continue;
        }
        // During servicing prefer the port nearest to the sight line even
        // when neighbouring sockets overlap at a steep viewing angle.
        let distance = if sockets {
            let offset = cross(sub(center, start), direction);
            dot(offset, offset)
        } else {
            t
        };
        if distance < closest {
            best = (i as i32, t);
            closest = distance;
        }
    }
    best
}

fn clip(parts: &Parts, count: usize, blocks: &[f64], offset: V, step: V) -> f64 {
    let mut fraction = 1_f64;
    for block in blocks.chunks_exact(6) {
        let min = xyz(block);
        let max = xyz(&block[3..]);
        let half = sub(max, min).map(|d| d / 2.);
        let middle = std::array::from_fn(|i| min[i] + half[i]);
        let obstacle = Obb { half, axes: WORLD };
        for part in parts.chunks_exact(STRIDE).take(count) {
            if part[0] == SOCKET {
                continue;
            }
            let center = xyz(&part[2..]);
            let extent = xyz(&part[21..]);
            if (0..3).any(|i| {
                center[i] - extent[i] + offset[i] + step[i].min(0.) - 1e-6 >= max[i]
                    || center[i] + extent[i] + offset[i] + step[i].max(0.) + 1e-6 <= min[i]
            }) {
                continue;
            }
            let gap = sub(sub(middle, center), offset);
            fraction = fraction.min(match planes(part) {
                Some(planes) => body(part).sweep_taper(planes, &obstacle, gap, step),
                None => body(part).sweep(&obstacle, gap, step),
            });
            if fraction == 0. {
                return 0.;
            }
        }
    }
    fraction
}

fn movement(parts: &Parts, count: usize, blocks: &[f64], delta: V) -> V {
    let mut offset = [0.; 3];
    for axis in [1, 0, 2] {
        if delta[axis] == 0. {
            continue;
        }
        let mut step = [0.; 3];
        step[axis] = delta[axis];
        offset[axis] = delta[axis] * clip(parts, count, blocks, offset, step);
    }
    offset
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_pickAirframe(
    env: *mut JNIEnv,
    _: jclass,
    parts: jdoubleArray,
    count: jint,
    sockets: jboolean,
    x: f64,
    y: f64,
    z: f64,
    ex: f64,
    ey: f64,
    ez: f64,
    fraction: jdoubleArray,
) -> jint {
    let Some(parts) = read(env, parts) else {
        return -1;
    };
    let (index, t) = pick(
        &parts,
        count as usize,
        sockets != JNI_FALSE,
        [x, y, z],
        [ex, ey, ez],
    );
    write(env, fraction, &[t]);
    index
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_moveAirframe(
    env: *mut JNIEnv,
    _: jclass,
    parts: jdoubleArray,
    count: jint,
    blocks: jdoubleArray,
    travel: jdoubleArray,
) {
    let Some(parts) = read(env, parts) else {
        return;
    };
    let Some(delta) = read(env, travel) else {
        return;
    };
    if let Some(result) = with_doubles(env, blocks, |b| movement(&parts, count as usize, b, delta))
    {
        write(env, travel, &result);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn boxes() -> Parts {
        let mut parts = [0.; STRIDE * MAX_PARTS];
        for i in 0..3 {
            let part = &mut parts[i * STRIDE..(i + 1) * STRIDE];
            part[0] = if i == 0 { 0. } else { SOCKET };
            part[2] = [0., 2., 1.][i];
            part[3] = [0., 0.3, 0.][i];
            part[9..12].fill(0.5);
            part[12] = 1.;
            part[16] = 1.;
            part[20] = 1.;
            part[21..24].fill(0.5);
        }
        parts
    }

    #[test]
    fn socket_priority_is_based_on_alignment() {
        let frame = boxes();
        let start = [4., 0., 0.];
        assert_eq!(pick(&frame, 3, false, start, [0.; 3]), (0, 0.875));
        assert_eq!(pick(&frame, 3, true, start, [0.; 3]), (2, 0.625));
    }

    #[test]
    fn slide_along_wall_ignores_sockets() {
        let frame = boxes();
        let blocks = [1., -2., -2., 2., 2., 2.];
        assert_eq!(
            movement(&frame, 3, &blocks, [2., 0.1, 0.2]),
            [0.5, 0.1, 0.2]
        );
    }
}
