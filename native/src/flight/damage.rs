//! An inelastic net capture. The retained mesh is a distributed mass,
//! approximated by a thin shell around the aircraft's principal axes.
use super::profile::{Frame, PROFILES};
use crate::arrays::{read, write};
use glam::{DQuat, DVec3};
use jni_sys::{jclass, jdoubleArray, JNIEnv};

const MESH_KG: f64 = 0.12;
pub fn attach_net(frame: &mut Frame) {
    // Equivalent spherical radius, in metres; intentionally approximate.
    let radius = if frame.spec.wing.is_some() {
        0.85
    } else {
        0.29
    };
    frame.mass += MESH_KG;
    frame.inertia += DVec3::splat(2. * MESH_KG * radius * radius / 3.);
}

fn catch_net(v: [f64; 19]) -> [f64; 6] {
    if !v.iter().all(|n| n.is_finite()) {
        return [0.; 6];
    }
    let mut frame = Frame::new(
        (v[9] as usize).min(PROFILES.len() - 1),
        v[10].clamp(0., 5.),
        v[11] as i32,
    );
    let q = DQuat::from_slice(&v[12..16]);
    if !(0.5..=2.).contains(&q.length_squared()) {
        return [0.; 6];
    }
    let inv = q.normalize().conjugate();
    let speed = DVec3::from_slice(&v) * 20.;
    let incoming = DVec3::from_slice(&v[3..]) * 20.;
    let arm = inv * DVec3::from_slice(&v[6..]) - frame.com;
    let omega = DVec3::from_slice(&v[16..]);
    let reduced = frame.mass * MESH_KG / (frame.mass + MESH_KG);
    let momentum = frame.inertia * omega;
    attach_net(&mut frame);
    let linear = speed + (incoming - speed) * (MESH_KG / frame.mass);
    // Only the component captured off-centre transfers angular momentum.
    // The remaining momentum is carried by the deforming net.
    let transfer = arm.cross(inv * (incoming - speed)) * reduced;
    let angular = momentum / frame.inertia
        + transfer / (frame.inertia + DVec3::splat(reduced * arm.length_squared()));
    [
        linear.x / 20.,
        linear.y / 20.,
        linear.z / 20.,
        angular.x,
        angular.y,
        angular.z,
    ]
}

step!(Java_dev_kvn_FlightPhysics_catchNet, catch_net);
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn inelastic_capture_conserves_linear_momentum_and_respects_contact_side() {
        let mut v = [0.; 19];
        v[15] = 1.;
        v[11] = -1.;
        v[2] = 0.7;
        v[5] = 1.8;
        let center = catch_net(v);
        assert_eq!(&center[3..], &[0.; 3]);
        assert!(((1.65 + MESH_KG) * center[2] - 1.65 * v[2] - MESH_KG * v[5]).abs() < 1e-10);
        v[6] = 0.3;
        let left = catch_net(v);
        v[6] = -0.3;
        let right = catch_net(v);
        assert!(left[4] < 0. && right[4] == -left[4]);
    }
}
