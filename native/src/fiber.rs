//! Client-side paid-out fibre. Positions are doubles to keep sub-pixel motion
//! at large world coordinates. Minecraft supplies collision heights at 20 Hz.
use crate::arrays::check;
use jni_sys::{jclass, jdouble, jdoubleArray, jint, JNIEnv};

const NODES: usize = 192;
// Each particle is [current x,y,z, previous x,y,z]. Both ends are pinned.
const STRIDE: usize = 6;
type State = [f64; STRIDE * NODES];

fn constrain(points: &mut State, i: usize, last: usize, limit: f64) -> bool {
    let a = i * STRIDE;
    let b = a + STRIDE;
    let delta: [f64; 3] = std::array::from_fn(|k| points[b + k] - points[a + k]);
    let d2 = delta.iter().map(|d| d * d).sum::<f64>();
    // A fibre pulls in tension but does not push when the aircraft turns back.
    if d2 <= limit * limit {
        return false;
    }
    let fraction = (1.0 - limit / d2.sqrt()) * if i == 0 || i + 1 == last { 1.0 } else { 0.5 };
    for k in 0..3 {
        let correction = delta[k] * fraction;
        if i != 0 {
            points[a + k] += correction;
        }
        if i + 1 != last {
            points[b + k] -= correction;
        }
    }
    true
}

fn advance(points: &mut State, ground: &[f64; NODES], count: usize, step: f64) {
    if !(3..=NODES).contains(&count) || !step.is_finite() || step <= 0.0 {
        return;
    }
    let last = count - 1;
    for (i, &floor) in ground.iter().enumerate().take(last).skip(1) {
        let p = i * STRIDE;
        let damping = if points[p + 1] <= floor + 0.001 {
            0.38
        } else {
            0.955
        };
        for axis in 0..3 {
            let at = p + axis;
            let position = points[at];
            let velocity = ((position - points[at + 3]) * damping).clamp(-0.45, 0.45);
            points[at + 3] = position;
            points[at] += velocity;
        }
        points[p + 1] -= 0.024;
    }
    // Alternate sweep direction to propagate the moving spool's impulse
    // without biasing one end. Leave a small amount of slack between samples.
    let limit = step * 1.025;
    for pass in 0..12 {
        let mut changed = false;
        for j in 0..last {
            let i = if pass % 2 == 0 { last - j - 1 } else { j };
            changed |= constrain(points, i, last, limit);
        }
        for (i, &floor) in ground.iter().enumerate().take(last).skip(1) {
            let y = i * STRIDE + 1;
            if points[y] < floor {
                changed = true;
                points[y] = floor;
                points[y + 3] = points[y + 3].max(floor);
            }
        }
        // A slack run at rest needs no further tension or contact sweeps.
        if !changed {
            break;
        }
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_fiber(
    env: *mut JNIEnv,
    _: jclass,
    state: jdoubleArray,
    floors: jdoubleArray,
    count: jint,
    step: jdouble,
) {
    if !check(env, state, STRIDE * NODES) || !check(env, floors, NODES) {
        return;
    }
    let count = count as usize;
    if !(3..=NODES).contains(&count) || !step.is_finite() || step <= 0. {
        return;
    }
    // Fixed-capacity Java arrays, variable active prefix. Do not copy the
    // unused tail or write back either of the two pins owned by Minecraft.
    let jni = &**env;
    let mut points = [0.; STRIDE * NODES];
    let mut ground = [0.; NODES];
    jni.GetDoubleArrayRegion.unwrap()(env, state, 0, (count * STRIDE) as jint, points.as_mut_ptr());
    jni.GetDoubleArrayRegion.unwrap()(env, floors, 0, count as jint, ground.as_mut_ptr());
    advance(&mut points, &ground, count, step);
    jni.SetDoubleArrayRegion.unwrap()(
        env,
        state,
        STRIDE as jint,
        ((count - 2) * STRIDE) as jint,
        points[STRIDE..].as_ptr(),
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pinned_ends_and_sag_at_world_border() {
        let mut points = [0.0; NODES * STRIDE];
        for i in 0..9 {
            let p = i * STRIDE;
            points[p] = 29_000_000.0 + i as f64 * 0.48;
            points[p + 1] = 4.0;
            points.copy_within(p..p + 3, p + 3);
        }
        let original = points;
        for _ in 0..200 {
            advance(&mut points, &[0.0; NODES], 9, 0.5);
        }
        assert_eq!(&points[..6], &original[..6]);
        assert_eq!(&points[48..], &original[48..]);
        assert!((2.5..3.95).contains(&points[25]));
        assert!(points.iter().all(|v| v.is_finite()));
    }

    #[test]
    fn lateral_impulse_settles_on_a_slab() {
        let mut points = [0.0; NODES * STRIDE];
        let mut floor = [0.0; NODES];
        floor[1] = 0.51;
        points[7] = 0.85;
        points[10] = 0.85;
        points[11] = -0.07;
        advance(&mut points, &floor, 3, 1.0);
        assert!(points[8] > 0.05);
        for _ in 0..100 {
            advance(&mut points, &floor, 3, 1.0);
        }
        assert_eq!(points[7], floor[1]);
        assert!((points[8] - points[11]).abs() < 1e-8);
    }

    #[test]
    fn coincident_nodes_and_invalid_counts() {
        let mut points = [0.0; NODES * STRIDE];
        for n in [0, 1, 2, NODES, NODES + 1, usize::MAX] {
            advance(&mut points, &[0.0; NODES], n, 0.5);
        }
        assert_eq!(points, [0.0; NODES * STRIDE]);
    }
}
