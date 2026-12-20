//! Shared item state, tracked vehicle animation and projectile motion.
use crate::arrays::{read, with_doubles, write};
use jni_sys::*;

mod projectiles;
mod tracking;

fn lerp(t: f32, a: f32, b: f32) -> f32 {
    a + t * (b - a)
}

// SkyRanger replicates seven signed wheel offsets per track. The idler and
// sprocket remain fixed. Rendered belts and collision boxes use the same lift.
fn pack_wheels(compression: &[f64; 18], side: i32) -> i64 {
    let start = if side == 0 { 1 } else { 10 };
    let mut packed = 0;
    for (i, &stroke) in compression[start..start + 7].iter().enumerate() {
        // Java Math.round rounds negative halfway cases toward positive infinity.
        let height = (stroke * 384.0 + 0.5).floor() as i64;
        packed |= (height & 255) << (8 * i);
    }
    packed
}

fn wheel_height(previous: i64, current: i64, index: i32, partial: f32) -> f32 {
    if !(1..=7).contains(&index) {
        return 0.;
    }
    let shift = (index - 1) * 8;
    let height = |bits: i64| (bits >> shift) as i8 as f32;
    lerp(partial, height(previous), height(current)) / 24.
}

pub(crate) fn belt_lift(previous: i64, current: i64, z: f32, partial: f32) -> f32 {
    let wheel = (4. + z / 12.4).clamp(0., 8.);
    let low = (wheel as i32).min(7);
    let at = |i| wheel_height(previous, current, i, partial);
    lerp(wheel - low as f32, at(low), at(low + 1))
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_packWheels(
    env: *mut JNIEnv,
    _: jclass,
    compression: jdoubleArray,
    side: jint,
) -> jlong {
    read(env, compression).map_or(0, |v| pack_wheels(&v, side))
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_wheelHeight(
    _: *mut JNIEnv,
    _: jclass,
    previous: jlong,
    current: jlong,
    index: jint,
    partial: jfloat,
) -> jfloat {
    wheel_height(previous, current, index, partial)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_beltLift(
    _: *mut JNIEnv,
    _: jclass,
    previous: jlong,
    current: jlong,
    z: jfloat,
    partial: jfloat,
) -> jfloat {
    belt_lift(previous, current, z, partial)
}

// Low three bytes are animation cursors, bits 24..26 hold the three targets.
// The return value also reports the number of hatches that reached an end
// stop this tick. These two transient bits are never synchronized or saved.
fn advance_hatches(mut state: i32, durations: [i32; 3]) -> i32 {
    let mut stops = 0;
    for (i, duration) in durations.into_iter().enumerate() {
        let shift = i * 8;
        let frame = (state >> shift) & 255;
        let goal = if state & (1 << (24 + i)) == 0 {
            0
        } else {
            duration.clamp(0, 255)
        };
        let direction = (goal - frame).signum();
        if direction != 0 {
            state += direction << shift;
            if frame + direction == goal {
                stops += 1;
            }
        }
    }
    (state & 0x07ff_ffff) | (stops << 27)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_advanceHatches(
    _: *mut JNIEnv,
    _: jclass,
    state: jint,
    driver: jint,
    gunner: jint,
    commander: jint,
) -> jint {
    advance_hatches(state, [driver, gunner, commander])
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_engineLoad(
    _: *mut JNIEnv,
    _: jclass,
    speed: jdouble,
    throttle: jint,
    steer: jint,
) -> jbyte {
    let demand = if speed * (throttle as f64) < 0. {
        0
    } else {
        match throttle.signum() {
            1 => 100,
            -1 => 82,
            _ => 0,
        }
    };
    if steer == 0 {
        demand
    } else {
        demand.max(62)
    }
}

// Each of five sockets occupies two bits. A negative layout means no rack.
pub(crate) fn slot_type(layout: i32, slot: i32) -> i32 {
    if layout < 0 || !(0..5).contains(&slot) {
        0
    } else {
        (layout >> (slot * 2)) & 3
    }
}

fn count(layout: i32) -> i32 {
    if layout < 0 {
        return -1;
    }
    (0..5).filter(|&i| slot_type(layout, i) != 0).count() as i32
}

fn legacy_layout(count: i32) -> i32 {
    const DEFAULTS: [i32; 5] = [1, 2, 3, 1, 2];
    DEFAULTS
        .into_iter()
        .take(count.clamp(0, 5) as usize)
        .enumerate()
        .fold(0, |layout, (slot, kind)| layout | (kind << (slot * 2)))
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_drumCount(
    _: *mut JNIEnv,
    _: jclass,
    layout: jint,
) -> jint {
    count(layout)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_slotType(
    _: *mut JNIEnv,
    _: jclass,
    layout: jint,
    slot: jint,
) -> jint {
    slot_type(layout, slot)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCommon_legacyLayout(
    _: *mut JNIEnv,
    _: jclass,
    load: jint,
) -> jint {
    legacy_layout(load)
}

// The first three doubles are the spawn offset from eye level. The last
// three hold the initial velocity corrected for the offset from the sight.
fn net_launch(side: f64, right_x: f64, right_z: f64, look: [f64; 3]) -> [f64; 6] {
    let dx = right_x * (side * 0.14);
    let dz = right_z * (side * 0.14);
    let dy = -0.10;
    [
        dx,
        dy,
        dz,
        look[0] * 1.25 - dx * 0.13,
        look[1] * 1.25 - dy * 0.13 + 0.055,
        look[2] * 1.25 - dz * 0.13,
    ]
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_launchNet(
    env: *mut JNIEnv,
    _: jclass,
    output: jdoubleArray,
    side: jdouble,
    right_x: jdouble,
    right_z: jdouble,
    x: jdouble,
    y: jdouble,
    z: jdouble,
) {
    write(env, output, &net_launch(side, right_x, right_z, [x, y, z]));
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_advanceNet(
    env: *mut JNIEnv,
    _: jclass,
    output: jdoubleArray,
    vx: jdouble,
    vy: jdouble,
    vz: jdouble,
) {
    write(env, output, &[vx * 0.96, vy * 0.96 - 0.018, vz * 0.96]);
}

// Select the most closely aligned radar contact in a nine-degree cone.
// Resolve exact ties by range. The game supplies only visible contacts.
fn select_contact(points: &[f64], look: [f64; 3]) -> i32 {
    let mut score = 9.0_f64.to_radians().cos();
    let mut distance = f64::INFINITY;
    let mut best = -1;
    for (i, p) in points.chunks_exact(3).enumerate() {
        let squared = p[0] * p[0] + p[1] * p[1] + p[2] * p[2];
        let length = squared.sqrt();
        if length < 1e-4 {
            continue;
        }
        let alignment =
            (p[0] / length) * look[0] + (p[1] / length) * look[1] + (p[2] / length) * look[2];
        if alignment > score || (best >= 0 && alignment == score && squared < distance) {
            best = i as i32;
            score = alignment;
            distance = squared;
        }
    }
    best
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCommon_selectContact(
    env: *mut JNIEnv,
    _: jclass,
    points: jdoubleArray,
    x: jdouble,
    y: jdouble,
    z: jdouble,
) -> jint {
    with_doubles(env, points, |p| select_contact(p, [x, y, z])).unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn signed_wheels_and_fixed_ends() {
        let mut springs = [0.; 18];
        springs[1] = -0.125;
        springs[4] = 0.25;
        springs[16] = 0.0625;
        let left = pack_wheels(&springs, 0);
        let right = pack_wheels(&springs, 1);
        assert_eq!(wheel_height(left, left, 1, 0.), -2.);
        assert_eq!(wheel_height(right, right, 7, 1.), 1.);
        assert_eq!(belt_lift(0, left, 0., 0.5), 2.);
        assert_eq!(belt_lift(left, left, -64., 0.), 0.);
        assert_eq!(belt_lift(right, right, 64., 0.), 0.);
    }

    #[test]
    fn hatches_move_independently_and_report_end_stops_once() {
        let state = (1 << 24) | (1 << 26) | (1 << 8) | 2;
        let next = advance_hatches(state, [3, 5, 6]);
        assert_eq!(next >> 27, 2);
        assert_eq!(next & 0xffffff, (1 << 16) | 3);
        assert_eq!(advance_hatches(next, [3, 5, 6]) >> 27, 0);
    }

    #[test]
    fn drum_layout_compatibility() {
        assert_eq!(count(-1), -1);
        assert_eq!(slot_type(-1, 3), 0);
        for n in -1..=6 {
            assert_eq!(count(legacy_layout(n)), n.clamp(0, 5));
        }
        for layout in 0..1024 {
            let slots = (0..5).map(|i| slot_type(layout, i) << (i * 2)).sum::<i32>();
            assert_eq!(slots, layout);
        }
    }

    #[test]
    fn radar_cone_and_distance_ties() {
        let look = [0., 0., 1.];
        assert_eq!(
            select_contact(&[0., 0., 0., 2., 0., 10., 0., 0., -1.], look),
            -1
        );
        assert_eq!(
            select_contact(&[0., 0., 80., 1., 0., 8., 0., 0., 10.], look),
            2
        );
    }

    #[test]
    fn launch_mirrors_with_hand() {
        let shot = |side| net_launch(side, 1., 0., [0., 0., 1.]);
        let right = shot(1.);
        let left = shot(-1.);
        assert_eq!(right[0], -left[0]);
        assert_eq!(right[3], -left[3]);
        assert_eq!(right[4], left[4]);
        assert_eq!(right[5], 1.25);
    }
}
