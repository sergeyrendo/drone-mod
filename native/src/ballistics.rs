//! Integration in Minecraft ticks and blocks using the game's fixed tuning.
use crate::arrays::{read, write};
use jni_sys::*;

type Point = [f64; 3];

fn position(start: Point, velocity: Point, age: f64, gravity: f64) -> Point {
    let mut result = std::array::from_fn(|i| start[i] + velocity[i] * age);
    result[1] -= 0.5 * gravity * age * age;
    result
}

fn solve(
    target: Point,
    pivot: Point,
    drift: Point,
    muzzle: f64,
    speed: f64,
    gravity: f64,
    lifetime: f64,
) -> (Point, f64) {
    // Only motion beyond the muzzle takes time. Recompute the duration at
    // the new aim point, preserving the original ten-iteration upper bound.
    let duration = |point: Point| {
        let length = point
            .iter()
            .zip(pivot)
            .map(|(p, q)| (p - q) * (p - q))
            .sum::<f64>()
            .sqrt();
        ((length - muzzle) / speed).max(0.)
    };
    let mut ticks = duration(target);
    for _ in 0..10 {
        let aim = position(target, drift, ticks, -gravity);
        let next = duration(aim);
        if (next - ticks).abs() < 1e-5 {
            return (aim, next);
        }
        if next > 2. * lifetime {
            break;
        }
        ticks = next;
    }
    (target, f64::INFINITY)
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_position(
    env: *mut JNIEnv,
    _: jclass,
    xyz: jdoubleArray,
    vx: f64,
    vy: f64,
    vz: f64,
    age: f64,
    gravity: f64,
) {
    let Some(start) = read(env, xyz) else { return };
    let result = position(start, [vx, vy, vz], age, gravity);
    write(env, xyz, &result);
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_solve(
    env: *mut JNIEnv,
    _: jclass,
    xyz: jdoubleArray,
    px: f64,
    py: f64,
    pz: f64,
    dx: f64,
    dy: f64,
    dz: f64,
    muzzle: f64,
    speed: f64,
    gravity: f64,
    lifetime: f64,
) -> jdouble {
    let Some(target) = read(env, xyz) else {
        return f64::INFINITY;
    };
    let (aim, ticks) = solve(
        target,
        [px, py, pz],
        [dx, dy, dz],
        muzzle,
        speed,
        gravity,
        lifetime,
    );
    write(env, xyz, &aim);
    ticks
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flight_time_begins_at_muzzle() {
        let target = [0., 0., 104.33];
        let (point, ticks) = solve(target, [0.; 3], [0.; 3], 4.33, 10., 0., 18.);
        assert_eq!(point, target);
        assert_eq!(ticks, 10.);
    }
}
