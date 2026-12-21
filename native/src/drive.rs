//! Fixed 20 Hz drive and turret response, in blocks per tick and degrees.
use crate::arrays::{read, write};
use jni_sys::*;

const MASS: f64 = 36_000.;
const DT: f64 = 1. / 20.;
pub(crate) const TOP_SPEED: f64 = 62. / 3.6 * DT;
const INERTIA: f64 = MASS * (7.8 * 7.8 + 3.6 * 3.6) / 12.;

fn approach(value: f64, target: f64, change: f64) -> f64 {
    value + (target - value).min(change).max(-change)
}

fn step(state: &mut [f64; 3], throttle: i32, steer: i32, slope: f64, grounded: bool) {
    let [speed, turn, traction] = state;
    if !grounded {
        *traction = 0.;
        *turn *= 0.985;
        return;
    }
    let mut velocity = *speed / DT;
    let brake = throttle as f64 * velocity < 0.;
    let grade = MASS * 9.81 * slope.sin();
    // Low gear restores tractive effort on a climb, tapering out with
    // speed. Level-road acceleration and the governor remain unchanged.
    let low = (1. - velocity.abs() / 8.).clamp(0., 1.);
    let uphill = (grade * throttle as f64).max(0.);
    let force = if brake {
        0.
    } else {
        let base = if throttle > 0 { 116000. } else { 89000. };
        throttle as f64 * (base + low * uphill * 0.92).min(315000.)
    };
    *traction = approach(
        *traction,
        force,
        if throttle == 0 || brake {
            36000.
        } else {
            16000.
        },
    );
    if brake {
        velocity = approach(velocity, 0., DT * 215000. / MASS);
        *traction = 0.;
    } else {
        let drag = 17500. + 88. * velocity * velocity + turn.abs() * 7500.;
        // The parking brake must also hold the vehicle on a 1:1 staircase.
        let resistance = if throttle == 0 {
            93000_f64.max(grade.abs() + 20000.)
        } else {
            drag
        };
        let force = *traction - grade;
        velocity = approach(velocity + force * DT / MASS, 0., resistance * DT / MASS);
        if uphill > 0. && velocity * (throttle as f64) < 0. {
            velocity = 0.;
        }
    }
    *speed = (velocity * DT).clamp(-0.29, TOP_SPEED);

    // Taper steering as the target rate approaches.
    let wanted = steer as f64 * (1.55 - 0.98 * speed.abs() / TOP_SPEED);
    let torque = if steer == 0 { 185000. } else { 135000. };
    let torque_step = (torque / INERTIA).to_degrees() * DT * DT;
    *turn = approach(
        *turn,
        wanted,
        torque_step.min((wanted - *turn).abs() * 0.22),
    );
    if steer == 0 && turn.abs() < 0.004 {
        *turn = 0.;
    }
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
unsafe extern "system" fn Java_dev_kvn_NativeCore_drive(
    env: *mut JNIEnv,
    _: jclass,
    state: jdoubleArray,
    throttle: jint,
    steer: jint,
    slope: jdouble,
    grounded: jboolean,
) {
    let Some(mut chassis) = read(env, state) else {
        return;
    };
    step(&mut chassis, throttle, steer, slope, grounded != JNI_FALSE);
    write(env, state, &chassis);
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
    fn top_speed_and_steering() {
        let mut state = [0.; 3];
        for _ in 0..420 {
            step(&mut state, 1, 0, 0., true);
            assert!(state[0] <= TOP_SPEED);
        }
        assert!((state[0] * 72. - 62.).abs() < 1e-6);
        step(&mut state, 1, 1, 0., true);
        assert!(state[1] > 0.);
    }

    #[test]
    fn brake_before_reversing() {
        let mut drive = [0.; 3];
        for _ in 0..20 {
            step(&mut drive, 1, 1, 0., true);
        }
        let speed = drive[0];
        step(&mut drive, -1, 0, 0., true);
        assert!(drive[0] > 0. && drive[0] < speed);
        for _ in 0..35 {
            step(&mut drive, -1, 0, 0., true);
        }
        assert!(drive[0] < 0.);
        assert_eq!(drive[1], 0.);
    }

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
