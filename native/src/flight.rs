//! Native flight dynamics. The JNI adapter owns no Minecraft references.
mod contacts;
mod controller;
mod engine;
mod fall;
mod ffi;
mod motors;
mod profile;
mod rigid_body;
mod turbine;
mod wind;
mod wing;
pub use engine::{scenario, Aircraft};
type Quaternion = [f64; 4];

fn product([x, y, z, w]: Quaternion, [a, b, c, d]: Quaternion) -> Quaternion {
    [
        w * a + x * d + y * c - z * b,
        w * b + y * d + z * a - x * c,
        w * c + z * d + x * b - y * a,
        w * d - x * a - y * b - z * c,
    ]
}

fn attitude(q: Quaternion, yaw: f64, pitch: f64, roll: f64) -> Quaternion {
    // Heading rotates about the world Y axis. Pitch and roll are body-local.
    let (a, b) = (-0.5 * yaw.to_radians()).sin_cos();
    let (c, d) = (0.5 * pitch.to_radians()).sin_cos();
    let (e, f) = (0.5 * roll.to_radians()).sin_cos();
    let q = product(
        product(product([0.0, a, 0.0, b], q), [c, 0.0, 0.0, d]),
        [0.0, 0.0, e, f],
    );
    let norm = q.iter().map(|n| n * n).sum::<f64>().sqrt();
    if norm <= 1e-10 || !norm.is_finite() {
        return [0.0, 0.0, 0.0, 1.0];
    }
    q.map(|n| n / norm)
}

macro_rules! step {
    ($entry:ident, $tick:ident) => {
        #[no_mangle]
        unsafe extern "system" fn $entry(
            env: *mut JNIEnv,
            _: jclass,
            input: jdoubleArray,
            output: jdoubleArray,
        ) {
            if let Some(state) = read(env, input) {
                if let Ok(result) = std::panic::catch_unwind(|| $tick(state)) {
                    write(env, output, &result);
                }
            }
        }
    };
}

mod camera;
mod damage;
mod view;
