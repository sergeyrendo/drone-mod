//! The gimbal pivots are supplied by the renderer in model coordinates.
//! Simulation and display use the same yaw and lens origin.
use super::{attitude, product, Quaternion};
use crate::arrays::{read, write};
use jni_sys::{jclass, jdoubleArray, jfloat, JNIEnv};

fn body([vx, vz, yaw]: [f64; 3]) -> Quaternion {
    let (s, c) = yaw.to_radians().sin_cos();
    let forward = vz * c - vx * s;
    let left = vx * c + vz * s;
    attitude([0., 0., 0., 1.], yaw, 22. * forward, -22. * left)
}

fn pan([x, y, z, w]: Quaternion) -> f64 {
    // Use the rotated right axis, which stays horizontal even looking vertically down.
    (2. * (w * y - x * z)).atan2(w * w + x * x - y * y - z * z)
}

fn rotate(q: Quaternion, y: f64, z: f64) -> [f64; 3] {
    let [a, b, c, d] = q;
    let [x, y, z, _] = product(product(q, [0., y, z, 0.]), [-a, -b, -c, d]);
    let norm = a * a + b * b + c * c + d * d;
    if norm > 0.0 {
        [x / norm, y / norm, z / norm]
    } else {
        [0.; 3]
    }
}

fn lens(input: [f64; 14]) -> [f64; 3] {
    let [x, y, z, w, qx, qy, qz, qw, pan_y, pan_z, tilt_y, tilt_z, tip, height] = input;
    let camera = [qx, qy, qz, qw];
    let (s, c) = (pan(camera) * 0.5).sin_cos();
    let pivot = rotate([x, y, z, w], pan_y, pan_z);
    let joint = rotate([0., s, 0., c], tilt_y - pan_y, tilt_z - pan_z);
    let end = rotate(camera, 0., tip);
    let mut point = std::array::from_fn(|i| pivot[i] + joint[i] + end[i]);
    point[1] += height;
    point
}

step!(Java_dev_kvn_FlightPhysics_body, body);
step!(Java_dev_kvn_FlightPhysics_lens, lens);

#[no_mangle]
extern "system" fn Java_dev_kvn_FlightPhysics_pan(
    _: *mut JNIEnv,
    _: jclass,
    x: jfloat,
    y: jfloat,
    z: jfloat,
    w: jfloat,
) -> jfloat {
    pan([x as f64, y as f64, z as f64, w as f64]) as f32
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn pan_survives_vertical_view() {
        let q = attitude([0., 0., 0., 1.], 71., 90., 0.);
        assert!((pan(q).to_degrees() + 71.).abs() < 1e-8);
        let point = lens([0., 0., 0., 1., 0., 0., 0., 1., 0.1, 0.2, 0.3, 0.4, 0.5, 0.6]);
        assert!((point[2] - 0.9).abs() < 1e-8 && (point[1] - 0.9).abs() < 1e-8);
    }
}
