//! The gimbal pivots are supplied by the renderer in model coordinates.
//! Simulation and display use the same yaw and lens origin.
use super::{attitude, product, Quaternion};
use crate::arrays::{read, write};
use jni_sys::{jclass, jdoubleArray, JNIEnv};

const IDENTITY: Quaternion = [0., 0., 0., 1.];

fn relative([x, y, z, w]: Quaternion, camera: Quaternion) -> Quaternion {
    product([-x, -y, -z, w], camera)
}

fn tilt([x, y, z, w]: Quaternion) -> f64 {
    (2. * (w * x - y * z)).atan2(w * w - x * x + y * y - z * z)
}

// Joint order is yaw / roll / tilt (YZX). Its singularity is at ±90° roll,
// outside the ±45° mechanical stops, even when looking straight down.
// Limits are from the DJI Mavic 3T spec, with positive Minecraft pitch down.
fn gimbal([x, y, z, w, yaw, pitch]: [f64; 6]) -> Quaternion {
    let body = attitude([x, y, z, w], 0., 0., 0.);
    let desired = attitude(IDENTITY, yaw, pitch.clamp(-35., 90.), 0.);
    let local @ [x, y, z, w] = relative(body, desired);
    let pan = (2. * (w * y - x * z)).atan2(w * w + x * x - y * y - z * z);
    let roll = (2. * (x * y + w * z)).clamp(-1., 1.).asin();
    let axes = attitude(
        IDENTITY,
        -pan.to_degrees().clamp(-27., 27.),
        0.,
        roll.to_degrees().clamp(-45., 45.),
    );
    attitude(
        product(body, axes),
        0.,
        tilt(local).to_degrees().clamp(-45., 135.),
        0.,
    )
}

// Recover the intermediate joint from the interpolated world poses. The
// housing and the eye position must use exactly the same transformed pivot.
fn joint([x, y, z, w, a, b, c, d]: [f64; 8]) -> Quaternion {
    let camera = [a, b, c, d];
    let angle = tilt(relative([x, y, z, w], camera));
    attitude(camera, 0., -angle.to_degrees(), 0.)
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
    let mount = joint([x, y, z, w, qx, qy, qz, qw]);
    let pivot = rotate([x, y, z, w], pan_y, pan_z);
    let joint = rotate(mount, tilt_y - pan_y, tilt_z - pan_z);
    let end = rotate(camera, 0., tip);
    let mut point = std::array::from_fn(|i| pivot[i] + joint[i] + end[i]);
    point[1] += height;
    point
}

step!(Java_dev_kvn_FlightPhysics_gimbal, gimbal);
step!(Java_dev_kvn_FlightPhysics_joint, joint);
step!(Java_dev_kvn_FlightPhysics_lens, lens);

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn gimbal_survives_vertical_view_and_heading_wrap() {
        // Keep the relative upward command within the -45° hard stop.
        let [x, y, z, w] = attitude(IDENTITY, 179., 6., -20.);
        for pitch in [-35., 0., 45., 89.99, 90.] {
            let view = gimbal([x, y, z, w, -179., pitch]);
            let expected = attitude(IDENTITY, -179., pitch, 0.);
            assert!(relative(expected, view)[3].abs() > 0.999999);
        }
        let point = lens([0., 0., 0., 1., 0., 0., 0., 1., 0.1, 0.2, 0.3, 0.4, 0.5, 0.6]);
        assert!((point[2] - 0.9).abs() < 1e-8 && (point[1] - 0.9).abs() < 1e-8);
    }

    #[test]
    fn mechanical_stops_follow_airframe() {
        let [x, y, z, w] = attitude(IDENTITY, 0., 0., 60.);
        let camera = gimbal([x, y, z, w, 0., 0.]);
        let expected = attitude(IDENTITY, 0., 0., 15.);
        assert!(relative(expected, camera)[3].abs() > 0.999999);
        let [a, b, c, d] = gimbal([0., 0., 0., 1., 100., 120.]);
        let mount = joint([0., 0., 0., 1., a, b, c, d]);
        assert!(relative(attitude(IDENTITY, 27., 0., 0.), mount)[3].abs() > 0.999999);
        assert!((tilt([a, b, c, d]).to_degrees() - 90.).abs() < 1e-8);
    }
}
