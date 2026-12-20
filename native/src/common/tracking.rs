//! SkyRanger's six-tick velocity filter and sight status. Coordinates are
//! blocks and velocity is measured in blocks per Minecraft tick.
use crate::arrays::{read, write};
use jni_sys::*;

type Point = [f64; 3];
const REQUIRED: i32 = 6;

fn dot(a: Point, b: Point) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn track(state: &mut [f64; 6], samples: i32, center: Point, motion: Point) -> i32 {
    let delta = std::array::from_fn(|i| center[i] - state[i]);
    state[..3].copy_from_slice(&center);
    if samples <= 0 || dot(delta, delta) > 25. {
        // A new contact or a discontinuity invalidates the previous estimate.
        state[3..].copy_from_slice(&motion);
        return 1;
    }
    let weight = if samples == 1 { 1. } else { 0.68 };
    for (velocity, measured) in state[3..].iter_mut().zip(delta) {
        *velocity += weight * (measured - *velocity);
    }
    samples.min(REQUIRED - 1) + 1
}

// Keep the values synchronized with SkyRanger's client-visible state IDs.
#[derive(Debug, PartialEq)]
#[repr(i32)]
enum Sight {
    Acquiring = 0,
    Tracking = 1,
    Ready = 2,
    Limit = 3,
    Blocked = 4,
}

fn sight(samples: i32, in_range: bool, obstructed: bool, ray: Point, barrel: Point) -> Sight {
    if samples < REQUIRED {
        return Sight::Acquiring;
    }
    if !in_range {
        return Sight::Limit;
    }
    if obstructed {
        return Sight::Blocked;
    }
    let [x, y, z] = ray;
    let [a, b, c] = barrel;
    let miss = [y * c - z * b, z * a - x * c, x * b - y * a];
    if dot(miss, miss).sqrt() > 0.115 || dot(ray, barrel) <= 0. {
        Sight::Tracking
    } else {
        Sight::Ready
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_trackContact(
    env: *mut JNIEnv,
    _: jclass,
    state: jdoubleArray,
    samples: jint,
    x: jdouble,
    y: jdouble,
    z: jdouble,
    vx: jdouble,
    vy: jdouble,
    vz: jdouble,
) -> jint {
    let Some(mut history) = read(env, state) else {
        return 0;
    };
    let count = track(&mut history, samples, [x, y, z], [vx, vy, vz]);
    write(env, state, &history);
    count
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_sightState(
    _: *mut JNIEnv,
    _: jclass,
    samples: jint,
    in_range: jboolean,
    obstructed: jboolean,
    x: jdouble,
    y: jdouble,
    z: jdouble,
    bx: jdouble,
    by: jdouble,
    bz: jdouble,
) -> jint {
    sight(
        samples,
        in_range != JNI_FALSE,
        obstructed != JNI_FALSE,
        [x, y, z],
        [bx, by, bz],
    ) as jint
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn track_uses_measured_velocity_then_smooths_and_resets() {
        let mut history = [0.; 6];
        let initial = [0., 1., 0.];
        assert_eq!(track(&mut history, 0, [0.; 3], initial), 1);
        assert_eq!(&history[3..], &initial);
        assert_eq!(track(&mut history, 1, [1., 0., 0.], initial), 2);
        assert_eq!(&history[3..], &[1., 0., 0.]);
        assert_eq!(track(&mut history, 2, [1., 0., 1.], initial), 3);
        assert!((history[3] - 0.32).abs() < 1e-12 && history[5] == 0.68);
        assert_eq!(track(&mut history, 6, [1., 0., 6.], initial), 6);
        assert_eq!(track(&mut history, 6, [1., 0., 12.], initial), 1);
        assert_eq!(&history[3..], &initial);
    }

    #[test]
    fn sight_requires_acquisition_clearance_and_forward_alignment() {
        let barrel = [0., 0., 1.];
        let ray = [0., 0., 12.];
        assert_eq!(sight(5, true, false, ray, barrel), Sight::Acquiring);
        assert_eq!(sight(6, false, false, ray, barrel), Sight::Limit);
        assert_eq!(sight(6, true, true, ray, barrel), Sight::Blocked);
        assert_eq!(
            sight(6, true, false, [0., 0., -12.], barrel),
            Sight::Tracking
        );
        assert_eq!(
            sight(6, true, false, [0.12, 0., 12.], barrel),
            Sight::Tracking
        );
        assert_eq!(sight(6, true, false, ray, barrel), Sight::Ready);
    }
}
