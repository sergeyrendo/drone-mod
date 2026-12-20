//! Off-centre net impacts, motion with a damaged rotor, and ground contact.
use super::{attitude, length, product, Quaternion, GRAVITY, MASS};
use crate::arrays::{read, write};
use jni_sys::{jclass, jdoubleArray, JNIEnv};

fn limited([x, y, z]: [f64; 3], limit: f64) -> [f64; 3] {
    let factor = limit / length(x, y, z).max(limit);
    [x * factor, y * factor, z * factor]
}

fn catch_net([vx, vy, vz, ix, iy, iz, ax, ay, az]: [f64; 9]) -> [f64; 6] {
    // The trailing mesh pulls slightly above the centre of mass.
    let ay = ay + 0.18;
    let (x, y, z) = (ix - vx, iy - vy, iz - vz);
    let [sx, sy, sz] = limited([ay * z - az * y, az * x - ax * z, ax * y - ay * x], 0.32);
    let [dx, dy, dz] = limited(
        [
            vx * 0.24 + ix * 0.18,
            vy * 0.24 + iy * 0.18,
            vz * 0.24 + iz * 0.18,
        ],
        0.42,
    );
    [dx, dy, dz, sx, sy, sz]
}

fn tumble([vx, vy, vz, sx, sy, sz, ground, blocked]: [f64; 8]) -> [f64; 6] {
    let spin = if sx * sx + sy * sy + sz * sz <= 1e-6 {
        1.0
    } else if blocked != 0.0 {
        -0.32
    } else if ground != 0.0 {
        0.48
    } else {
        0.965
    };
    let friction = if ground != 0.0 { 0.48 } else { 0.88 };
    let [dx, dy, dz] = if ground != 0.0 && vx * vx + vz * vz < 0.0001 {
        [0.0; 3]
    } else {
        [vx * friction, vy * 0.955, vz * friction]
    };
    [dx, dy - 0.065, dz, sx * spin, sy * spin, sz * spin]
}

fn rebound([vx, vy, vz, sx, sy, sz, ground, hit_x, hit_z]: [f64; 9]) -> [f64; 6] {
    let spin = if hit_x != 0.0 || hit_z != 0.0 {
        -0.45
    } else {
        1.0
    };
    if ground == 0.0 || vy > -0.24 {
        return [0.0, 0.0, 0.0, sx * spin, sy * spin, sz * spin];
    }
    let dx = if hit_x != 0.0 { 0.0 } else { vx * 0.55 };
    let dz = if hit_z != 0.0 { 0.0 } else { vz * 0.55 };
    let spin = spin * -0.42;
    [
        dx,
        -vy * 0.25,
        dz,
        sx * spin - vz * 0.3,
        sy * spin,
        sz * spin + vx * 0.3,
    ]
}

fn slerp(a: Quaternion, b: Quaternion, t: f64) -> Quaternion {
    let dot = a.iter().zip(b).map(|(x, y)| x * y).sum::<f64>();
    let (left, right) = if dot.abs() < 0.999999 {
        let theta = dot.abs().acos();
        (
            ((1.0 - t) * theta).sin() / theta.sin(),
            (t * theta).sin() / theta.sin(),
        )
    } else {
        (1.0 - t, t)
    };
    let right = if dot < 0.0 { -right } else { right };
    let q: Quaternion = std::array::from_fn(|i| a[i] * left + b[i] * right);
    let norm = q.iter().map(|x| x * x).sum::<f64>().sqrt();
    if norm > 0.0 {
        q.map(|x| x / norm)
    } else {
        a
    }
}

fn damaged(input: [f64; 14]) -> [f64; 8] {
    let [vx, vy, vz, x, y, z, w, heading, rate, side_x, side_z, spin, mavic, ground] = input;
    let identity = [0.0, 0.0, 0.0, 1.0];
    if ground != 0.0 && vy <= 0.0 {
        let [x, y, z, w] = attitude(identity, heading, 0.0, 0.0);
        return [0.0, -GRAVITY, 0.0, x, y, z, w, 0.0];
    }
    let mavic = mavic != 0.0;
    let rate = if mavic {
        rate + 0.13 * (12.0 * spin.clamp(-1.0, 1.0) - rate)
    } else {
        0.0
    };
    let heading = heading + rate;
    let norm = side_x.hypot(side_z);
    let sx = side_x / norm.max(1.0);
    let sz = side_z / norm.max(1.0);
    let mut bank = attitude(identity, heading, 0.0, 0.0);
    if norm > 0.0 {
        let angle: f64 = if mavic { 0.76 } else { 1.12 };
        let (s, c) = (angle * 0.5).sin_cos();
        bank = product(bank, [sz * s, 0.0, -sx * s, c]);
    }
    let [x, y, z, w] = slerp(attitude([x, y, z, w], rate, 0.0, 0.0), bank, 0.18);
    let (s, c) = (-heading.to_radians()).sin_cos();
    let drift = if mavic { 0.053 } else { 0.029 };
    let gravity = if mavic { GRAVITY } else { GRAVITY * MASS };
    [
        (vx + (c * sx + s * sz) * drift) * 0.965,
        (vy - gravity) * 0.956,
        (vz + (c * sz - s * sx) * drift) * 0.965,
        x,
        y,
        z,
        w,
        rate,
    ]
}

step!(Java_dev_kvn_FlightPhysics_catchNet, catch_net);
step!(Java_dev_kvn_FlightPhysics_tumble, tumble);
step!(Java_dev_kvn_FlightPhysics_rebound, rebound);
step!(Java_dev_kvn_FlightPhysics_damaged, damaged);

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn net_limits_and_ground_bounce() {
        let v = catch_net([0., 0., 0., 0., 0., 5., 1., 0., 0.]);
        assert!((length(v[0], v[1], v[2]) - 0.42).abs() < 1e-10);
        assert!((length(v[3], v[4], v[5]) - 0.32).abs() < 1e-10);
        let b = rebound([1., -0.4, 1., 0., 0., 0., 1., 1., 0.]);
        assert_eq!(b, [0., 0.1, 0.55, -0.3, 0., 0.3]);
        assert_eq!(tumble([0., -0.1, 0., 0., 0., 0., 1., 0.])[1], -0.065);
    }

    #[test]
    fn opposite_rotors_balance_bank() {
        let d = damaged([0., 0., 0., 0., 0., 0., 1., 0., 0., 0., 0., 2., 1., 0.]);
        assert_eq!([d[0], d[2], d[3], d[5]], [0.; 4]);
        assert!(d[1] < 0. && d[7] > 0.);
    }
}
