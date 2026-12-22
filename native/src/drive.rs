//! Turret servos and the reference speed for track audio.
use crate::arrays::{read, write};
use jni_sys::*;

const DT: f64 = 1. / 20.;
pub(crate) const TOP_SPEED: f64 = 62. / 3.6 * DT;

fn approach(value: f64, target: f64, change: f64) -> f64 {
    value + (target - value).min(change).max(-change)
}

// Use IEEE remainder, including the signed half-turn tie.
fn wrap(angle: f64) -> f64 {
    angle - (angle / 360.).round_ties_even() * 360.
}

fn follow(state: &mut [f64; 7], locked: bool, yaw: f32, pitch: f32) {
    let [_, _, yaw_feed, pitch_feed, last_yaw, last_pitch, following] = state;
    *yaw_feed = 0.;
    *pitch_feed = 0.;
    if locked && *following != 0. {
        let dy = wrap((yaw - *last_yaw as f32) as f64);
        let dp = (pitch - *last_pitch as f32) as f64;
        if dy.abs() <= 2.5 && dp.abs() <= 2.5 {
            *yaw_feed = dy;
            *pitch_feed = dp;
        }
    }
    *last_yaw = yaw as f64;
    *last_pitch = pitch as f64;
    *following = locked as i32 as f64;
}

// Discrete braking distance includes the current tick. Ease through small
// changes to avoid jitter when making fine corrections with the mouse.
fn servo(rate: f64, error: f64, max: f64, acceleration: f64) -> f64 {
    let remaining = error.abs();
    if remaining < 0.006 && rate.abs() < acceleration {
        return error;
    }
    let braking = (2. * acceleration * remaining + acceleration * acceleration / 4.).sqrt()
        - acceleration / 2.;
    let target = max
        .min(braking * 0.96)
        .min(remaining * 0.36)
        .copysign(error);
    approach(rate, target, acceleration)
}

fn track(state: &mut [f64; 7], yaw: bool, current: f32, target: f32, min: f32, max: f32) -> f32 {
    let delta = (target - current) as f64;
    let (index, error, limit, acceleration) = if yaw {
        (0, wrap(delta), 1.8, 0.14)
    } else {
        (1, delta, 1.3, 0.115)
    };
    let feed = state[index + 2];
    let rate = feed + servo(state[index] - feed, error - feed, limit, acceleration);
    state[index] = rate.clamp(-limit, limit);
    let next = current as f64 + state[index];
    if yaw {
        wrap(next) as f32
    } else {
        (next as f32).max(min).min(max)
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_follow(
    env: *mut JNIEnv,
    _: jclass,
    state: jdoubleArray,
    locked: jboolean,
    yaw: jfloat,
    pitch: jfloat,
) {
    let Some(mut turret) = read(env, state) else {
        return;
    };
    follow(&mut turret, locked != JNI_FALSE, yaw, pitch);
    write(env, state, &turret);
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_track(
    env: *mut JNIEnv,
    _: jclass,
    state: jdoubleArray,
    yaw: jboolean,
    current: jfloat,
    target: jfloat,
    min: jfloat,
    max: jfloat,
) -> jfloat {
    let Some(mut turret) = read(env, state) else {
        return current;
    };
    let next = track(&mut turret, yaw != JNI_FALSE, current, target, min, max);
    write(env, state, &turret);
    next
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracking_across_half_turn() {
        let mut state = [0.; 7];
        let mut yaw = 170.;
        for tick in 1..100 {
            let target = wrap(170. + tick as f64 * 0.65) as f32;
            follow(&mut state, true, target, 0.);
            yaw = track(&mut state, true, yaw, target, -180., 180.);
            if tick > 45 {
                assert!(wrap((target - yaw) as f64).abs() < 0.02);
            }
        }
    }
}
