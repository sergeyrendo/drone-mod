use crate::arrays::{read_float, with_floats, write_float};
use jni_sys::*;

// Blockbench channels are sorted (seconds, X, Y, Z) tuples. Locate both
// neighbouring keys once for all three axes and hold either endpoint.
fn sample(keys: &[f32], time: f32) -> [f32; 3] {
    let count = keys.len() / 4;
    if count == 0 {
        return [0.; 3];
    }
    let frame = |i: usize| [keys[i * 4 + 1], keys[i * 4 + 2], keys[i * 4 + 3]];
    let (mut lo, mut hi) = (0, count - 1);
    if time <= keys[0] || hi == 0 {
        return frame(0);
    }
    if time >= keys[hi * 4] {
        return frame(hi);
    }
    while hi - lo > 1 {
        let mid = (lo + hi) / 2;
        if keys[mid * 4] <= time {
            lo = mid;
        } else {
            hi = mid;
        }
    }
    let t = (time - keys[lo * 4]) / (keys[hi * 4] - keys[lo * 4]);
    let (a, b) = (frame(lo), frame(hi));
    std::array::from_fn(|i| a[i] + t * (b[i] - a[i]))
}

fn whip(state: &mut [f32; 4], side: i32, impulse: [f32; 3]) {
    let [x, z, dx, dz] = state;
    let [ix, iy, iz] = impulse;
    // Slightly different rates prevent both springs moving in unison.
    let k = if side == 0 { 0.205 } else { 0.235 };
    let kick = iy.clamp(-0.12, 0.12);
    *dx = 0.82 * *dx - k * *x - (iz * 1.6 + kick * 0.38).clamp(-0.12, 0.12);
    *dz = 0.82 * *dz - k * *z
        + (ix * 1.6 + if side == 0 { kick } else { -kick } * 0.2).clamp(-0.12, 0.12);
    *x = (*x + *dx).clamp(-0.27, 0.27);
    *z = (*z + *dz).clamp(-0.27, 0.27);
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_sample(
    env: *mut JNIEnv,
    _: jclass,
    keys: jfloatArray,
    time: jfloat,
    result: jfloatArray,
) {
    if let Some(value) = with_floats(env, keys, |keys| sample(keys, time)) {
        write_float(env, result, &value);
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_whip(
    env: *mut JNIEnv,
    _: jclass,
    state: jfloatArray,
    side: jint,
    x: jfloat,
    y: jfloat,
    z: jfloat,
) {
    let Some(mut spring) = read_float(env, state) else {
        return;
    };
    whip(&mut spring, side, [x, y, z]);
    write_float(env, state, &spring);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sample_endpoints_and_nonuniform_intervals() {
        let keys = [0., 1., 2., 3., 1., 2., 3., 4., 3., 4., 5., 6.];
        assert_eq!(sample(&keys, -1.), [1., 2., 3.]);
        assert_eq!(sample(&keys, 2.), [3., 4., 5.]);
        assert_eq!(sample(&keys, 5.), [4., 5., 6.]);
    }

    #[test]
    fn whip_damps_to_rest() {
        let mut state = [0.; 4];
        whip(&mut state, 0, [0., 0., 0.08]);
        assert!(state[0] < 0.);
        for _ in 0..120 {
            whip(&mut state, 0, [0.; 3]);
        }
        assert!(state[0].abs() < 0.0001);
    }
}
