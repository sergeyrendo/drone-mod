//! Remote terrain scheduling and propeller phase on both sides of the connection.
use crate::arrays::{write_float, write_int};
use jni_sys::{jboolean, jclass, jdouble, jfloat, jfloatArray, jint, jintArray, JNIEnv};
use std::f32::consts::{PI, TAU};

const RADIUS: i32 = 8;
const SIZE: usize = ((2 * RADIUS + 1) * (2 * RADIUS + 1) * 2) as usize;

// Precompute all square rings once. A smaller view is a prefix of this table.
fn rings() -> [i32; SIZE] {
    let mut result = [0; SIZE];
    let mut index = 0;
    for r in 0..=RADIUS {
        for x in -r..=r {
            for z in -r..=r {
                if x.abs().max(z.abs()) != r {
                    continue;
                }
                result[index] = x;
                result[index + 1] = z;
                index += 2;
            }
        }
    }
    result
}

fn route(x: f64, z: f64, vx: f64, vz: f64, lookahead: i32) -> ([i32; 10], i32) {
    let chunk = |b: f64| (b.floor() as i32) >> 4;
    let (here_x, here_z) = (chunk(x), chunk(z));
    let mut columns = [0; 10];
    if lookahead == 0 {
        let lead = |v: f64| ((v * 3.0 + 0.5).floor() as i32).clamp(-3, 3);
        columns[0] = here_x + lead(vx);
        columns[1] = here_z + lead(vz);
        return (columns, 1);
    }
    let (ahead_x, ahead_z) = (
        chunk(x + vx * lookahead as f64),
        chunk(z + vz * lookahead as f64),
    );
    let (dx, dz) = (ahead_x - here_x, ahead_z - here_z);
    let span = dx.abs().max(dz.abs());
    if span == 0 {
        return (columns, 0);
    }
    // A perpendicular strip prevents the moving focus starving neighbouring meshes.
    for (i, pair) in columns.chunks_exact_mut(2).enumerate() {
        let offset = |d: i32| (((i as f32 - 2.0) * d as f32 / span as f32) + 0.5).floor() as i32;
        pair[0] = ahead_x + offset(dz);
        pair[1] = ahead_z - offset(dx);
    }
    (columns, 5)
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_FlightPhysics_viewRings(
    env: *mut JNIEnv,
    _: jclass,
    out: jintArray,
) {
    write_int(env, out, &rings());
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_FlightPhysics_route(
    env: *mut JNIEnv,
    _: jclass,
    out: jintArray,
    x: jdouble,
    z: jdouble,
    vx: jdouble,
    vz: jdouble,
    lookahead: jint,
) -> jint {
    let (columns, count) = route(x, z, vx, vz, lookahead);
    write_int(env, out, &columns);
    count
}

fn propeller(angle: f32, step: f32, server: f32) -> [f32; 2] {
    let phase = (angle + step) % TAU;
    let advance = (server - phase + TAU) % TAU;
    if advance > PI {
        [server, 0.0]
    } else {
        [phase, advance]
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_FlightPhysics_interpolateRotor(
    env: *mut JNIEnv,
    _: jclass,
    state: jfloatArray,
    server: jfloat,
) {
    if let Some([angle, step]) = crate::arrays::read_float(env, state) {
        write_float(env, state, &propeller(angle, step, server));
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_FlightPhysics_motor(
    env: *mut JNIEnv,
    _: jclass,
    state: jfloatArray,
    angle: jfloat,
    power: jint,
    mavic: jboolean,
) {
    if let Some([_, old]) = crate::arrays::read_float(env, state) {
        let thrust = old + (power as f32 - old) * 0.18;
        let rate = if mavic != 0 { 2.85 } else { 1.65 };
        let angle = if thrust > 0.05 {
            (angle + rate * (thrust / 100.0).sqrt()) % TAU
        } else {
            angle
        };
        write_float(env, state, &[angle, thrust]);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn complete_near_to_far_window() {
        let mut points = std::collections::HashSet::new();
        let mut radius = 0;
        for pair in rings().chunks_exact(2) {
            assert!(points.insert((pair[0], pair[1])));
            let next = pair[0].abs().max(pair[1].abs());
            assert!(next >= radius && next <= RADIUS);
            radius = next;
        }
        assert_eq!(points.len(), 289);
    }
    #[test]
    fn route_crosses_negative_chunk_boundary() {
        assert_eq!(
            &route(0., -0.1, -1., 0., 56).0,
            &[-4, -3, -4, -2, -4, -1, -4, 0, -4, 1]
        );
        assert_eq!(route(-0.2, 0., 0., 0., 56).1, 0);
        assert_eq!(&route(0., 0., 5., -5., 0).0[..2], &[3, -3]);
    }
    #[test]
    fn rotor_wrap_and_resync() {
        let [phase, step] = propeller(TAU - 0.1, 0.2, 0.2);
        assert!((phase - 0.1).abs() < 1e-5 && (step - 0.1).abs() < 1e-5);
        assert_eq!(propeller(1., 0., 0.), [0., 0.]);
    }
}
