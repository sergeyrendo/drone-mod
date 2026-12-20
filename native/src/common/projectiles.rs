//! Per-tick projectile math. Minecraft still performs line-of-sight checks,
//! owns the target entity and sweeps the entire displacement for collisions.
use crate::arrays::{read, write};
use jni_sys::*;

type Point = [f64; 3];

fn dot(a: Point, b: Point) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn normalized(v: Point, length: f64) -> Point {
    if length < 1e-4 {
        [0.; 3]
    } else {
        v.map(|c| c / length)
    }
}

fn lock_score(delta: Point, look: Point, range: f64, tracking: bool) -> f64 {
    let squared = dot(delta, delta);
    if squared > range * range {
        return -1.;
    }
    let score = dot(look, normalized(delta, squared.sqrt()));
    // Acquisition uses a narrower cone than an established lock.
    let valid = if tracking {
        score >= 6.0_f64.to_radians().cos()
    } else {
        score > 4.0_f64.to_radians().cos()
    };
    if valid {
        score
    } else {
        -1.
    }
}

fn missile_step(destination: &mut Point, position: Point) -> bool {
    const SPEED: f64 = 1.65;
    let delta = std::array::from_fn(|i| destination[i] - position[i]);
    let squared = dot(delta, delta);
    if squared <= SPEED * SPEED {
        return true;
    }
    let direction = normalized(delta, squared.sqrt());
    *destination = std::array::from_fn(|i| position[i] + direction[i] * SPEED);
    false
}

fn grenade_velocity(v: Point, drag: f64, guided: bool) -> Point {
    let length = dot(v, v).sqrt();
    if guided {
        normalized(v, length).map(|c| c * 0.85)
    } else {
        let scale = 1. / (1. + drag * length);
        v.map(|c| c * scale)
    }
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_lockScore(
    _: *mut JNIEnv,
    _: jclass,
    dx: jdouble,
    dy: jdouble,
    dz: jdouble,
    lx: jdouble,
    ly: jdouble,
    lz: jdouble,
    range: jdouble,
    tracking: jboolean,
) -> jdouble {
    lock_score([dx, dy, dz], [lx, ly, lz], range, tracking != JNI_FALSE)
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_missileStep(
    env: *mut JNIEnv,
    _: jclass,
    destination: jdoubleArray,
    x: jdouble,
    y: jdouble,
    z: jdouble,
) -> jboolean {
    let Some(mut next) = read(env, destination) else {
        return JNI_FALSE;
    };
    let reaches = missile_step(&mut next, [x, y, z]);
    write(env, destination, &next);
    reaches as jboolean
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_grenadeVelocity(
    env: *mut JNIEnv,
    _: jclass,
    output: jdoubleArray,
    vx: jdouble,
    vy: jdouble,
    vz: jdouble,
    drag: jdouble,
    guided: jboolean,
) {
    write(
        env,
        output,
        &grenade_velocity([vx, vy, vz], drag, guided != JNI_FALSE),
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracking_has_a_wider_cone_but_the_same_range_limit() {
        let look = [0., 0., 1.];
        let outside = [5.0_f64.to_radians().tan(), 0., 1.];
        assert_eq!(lock_score(outside, look, 128., false), -1.);
        assert!(lock_score(outside, look, 128., true) > 0.);
        assert_eq!(lock_score([0., 0., 128.], look, 128., false), 1.);
        assert_eq!(lock_score([0., 0., 129.], look, 128., true), -1.);
        assert_eq!(lock_score([0.; 3], look, 128., true), -1.);
    }

    #[test]
    fn projectile_stops_at_target_without_overshoot() {
        let mut next = [3., 4., 0.];
        assert!(!missile_step(&mut next, [0.; 3]));
        assert!((next[0] - 0.99).abs() < 1e-12 && (next[1] - 1.32).abs() < 1e-12);
        let mut next = [1., 2., 3.];
        assert!(missile_step(&mut next, [1., 2., 2.]));
        assert_eq!(next, [1., 2., 3.]);
    }

    #[test]
    fn drag_and_speed_hold() {
        let falling = grenade_velocity([0., -2., 0.], 0.125, false);
        assert_eq!(falling, [0., -1.6, 0.]);
        let directed = grenade_velocity([3., 4., 0.], 0.125, true);
        assert!((dot(directed, directed).sqrt() - 0.85).abs() < 1e-12);
        assert_eq!(grenade_velocity([0.; 3], 0.125, true), [0.; 3]);
    }
}
