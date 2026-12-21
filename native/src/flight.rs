//! Pure game-tick calculations. State lives on the calling Minecraft entity.
//! The fixed-size arrays below match the input/output layouts in FlightPhysics.
use crate::arrays::{read, write};
use jni_sys::{jclass, jdoubleArray, JNIEnv};

const MASS: f64 = 1.5;
const GRAVITY: f64 = 0.075;

fn wrap(angle: f64) -> f64 {
    (angle + 180.0).rem_euclid(360.0) - 180.0
}

fn length(x: f64, y: f64, z: f64) -> f64 {
    (x * x + y * y + z * z).sqrt()
}

fn damped(x: f64, y: f64, z: f64, mass: f64) -> [f64; 3] {
    let drag = 1.0 + (0.025 + 0.065 * length(x, y, z)) / mass;
    [x / drag, y / drag, z / drag]
}

fn unpowered([x, y, z, landed, mass]: [f64; 5]) -> [f64; 3] {
    let friction = if landed != 0.0 { 0.65 } else { 1.0 };
    damped(x * friction, y - GRAVITY, z * friction, mass)
}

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

fn fpv(input: [f64; 18]) -> [f64; 16] {
    let [vx, vy, vz, qx, qy, qz, qw, power, change, motor, yaw_rate, turn, pitch, roll, cable_yaw, cable_pitch, cable_roll, mass] =
        input;
    let power = (power + change).clamp(0.0, 100.0);
    let motor = motor + (power - motor) * 0.18 / mass;
    let yaw = yaw_rate + (turn * 3.0 - yaw_rate) * 0.20 / mass;
    let step = |v: f64| (v * 0.28).clamp(-14.0, 14.0) / mass;
    let (dp, dr) = (step(pitch), step(roll));
    let [x, y, z, w] = attitude([qx, qy, qz, qw], yaw, dp, dr);
    let force = GRAVITY
        * if motor <= 50.0 {
            motor / 50.0
        } else {
            1.0 + (motor - 50.0) / (85.0 * mass)
        };
    // Rotate the unit up vector by the current normalized quaternion.
    let [vx, vy, vz] = damped(
        vx + 2.0 * (x * y - z * w) * force / mass,
        vy + (1.0 - 2.0 * (x * x + z * z)) * force - GRAVITY,
        vz + 2.0 * (y * z + x * w) * force / mass,
        mass,
    );
    let (cy, cp, cr) = (cable_yaw + yaw, cable_pitch + dp, cable_roll + dr);
    let mut twist = if cy.abs() > cp.abs() { cy } else { cp };
    if cr.abs() > twist.abs() {
        twist = cr
    }
    // Preserve full rotations locally and replicate only five-degree increments.
    let winding = (twist / 5.0).trunc() * 5.0;
    [
        vx,
        vy,
        vz,
        x,
        y,
        z,
        w,
        power,
        motor,
        yaw,
        pitch - dp,
        roll - dr,
        cy,
        cp,
        cr,
        winding,
    ]
}

fn mavic(input: [f64; 17]) -> [f64; 8] {
    let [vx, vy, vz, forward, right, lift, loaded, powered, hovering, ready, mut yaw, mut pitch, mut target_yaw, target_pitch, mut camera_yaw, lean_x, lean_z] =
        input;
    if ready != 0.0 {
        if powered != 0.0 {
            yaw += 0.21 * wrap(target_yaw - yaw);
        }
        let pan = wrap(target_yaw - yaw).clamp(-45.0, 45.0);
        if powered == 0.0 {
            target_yaw = yaw + pan;
        }
        camera_yaw += 0.50 * wrap(yaw + pan - camera_yaw);
        pitch += 0.45 * (target_pitch - pitch);
    }
    let lean = lean_x.hypot(lean_z).min(1.0);
    let (velocity, power) = if powered == 0.0 && !(hovering != 0.0 && lean > 0.0) {
        let v = if hovering != 0.0 {
            [0.0; 3]
        } else {
            [vx * 0.8 * 0.91, (vy - 0.045) * 0.91, vz * 0.8 * 0.91]
        };
        (v, -1.0)
    } else {
        let speed = if loaded != 0.0 { 0.38 } else { 0.46 };
        let magnitude = right.hypot(forward);
        let control = 1.0 - 0.42 * lean;
        let factor = control * speed / magnitude.max(1.0);
        let (s, c) = (-camera_yaw.to_radians()).sin_cos();
        // Stick input follows the camera. Drift follows the airframe, including during free look.
        let (sy, cy) = (-yaw.to_radians()).sin_cos();
        let dx = (-right * c + forward * s) * factor + 0.145 * (lean_x * cy + lean_z * sy);
        let dz = (forward * c + right * s) * factor + 0.145 * (lean_z * cy - lean_x * sy);
        let v = [
            vx + 0.24 * (dx - vx),
            vy + 0.24 * (0.24 * lift * control - 0.04 * lean - vy),
            vz + 0.24 * (dz - vz),
        ];
        let power = 48.0 + lift * 14.0 + if magnitude > 0.0 { 8.0 } else { 0.0 };
        (
            if length(v[0], v[1], v[2]) < 0.001 {
                [0.0; 3]
            } else {
                v
            },
            power,
        )
    };
    [
        velocity[0],
        velocity[1],
        velocity[2],
        yaw,
        pitch,
        target_yaw,
        camera_yaw,
        power,
    ]
}

fn slew(current: f64, error: f64, limit: f64) -> f64 {
    let desired = (error * 0.11).clamp(-limit, limit);
    current + (desired - current).clamp(-0.09, 0.09)
}

// Minecraft units: blocks per tick, positive pitch points down. Only the
// component of gravity along the path changes airspeed. Steering sets the
// direction separately, so a nearby click cannot act like an air brake.
fn hornet_speed(speed: f64, throttle: f64, pitch: f64, bank: f64) -> f64 {
    const LEVEL: f64 = 2.2;
    const GRAVITY: f64 = 9.81 / (20.0 * 20.0);
    const DRAG: f64 = 0.0048;
    let thrust = DRAG * LEVEL * LEVEL * throttle.powf(1.6);
    let gravity = GRAVITY * pitch.to_radians().sin();
    let bank_load = bank.to_radians().tan().powi(2);
    // Extra resistance above level cruise keeps long dives bounded without
    // clipping the speed on pull-out. All coefficients are game tuning.
    let drag = DRAG * speed * speed * (1.0 + bank_load)
        + 0.032 * (speed - LEVEL).max(0.0).powi(2);
    // At very low speed the nose drops instead of parking mid-air in a climb.
    (speed + thrust + gravity - drag).max(speed.min(0.28))
}

fn hornet(input: [f64; 14]) -> [f64; 7] {
    let [speed, age, power, mut yaw, mut pitch, mut bank, mut turn, mut tilt, has_point, x, y, z, ahead, ceiling] =
        input;
    let throttle = (power / 100.0).clamp(0.0, 1.0);
    let mut release = 0.0;
    if age >= 7.0 {
        let (mut yaw_error, mut target_pitch) = (0.0, 0.0);
        if has_point != 0.0 {
            if length(x, y, z) < 0.5 || ahead <= 0.0 {
                release = 1.0;
            } else {
                let horizontal = x.hypot(z);
                // Heading is undefined directly below the plane.
                if horizontal > 0.5 {
                    yaw_error = wrap((-x).atan2(z).to_degrees() - yaw);
                }
                target_pitch = (-y).atan2(horizontal).to_degrees();
            }
        }
        // Ease into a shallow glide as the motor winds down. At low airspeed
        // the wing can no longer sustain a climb, so let the nose fall.
        let powered = (throttle / 0.20).min(1.0);
        target_pitch = 4.0 + powered * (target_pitch - 4.0);
        let slow = ((0.59 - speed) / 0.31).clamp(0.0, 1.0);
        target_pitch += slow * (target_pitch.max(18.0) - target_pitch);
        let authority = (speed / 0.75).clamp(0.35, 1.0) / (speed / 1.7).max(1.0);
        turn = slew(turn, yaw_error, 0.9 * authority);
        tilt = slew(
            tilt,
            target_pitch - pitch,
            if has_point == 0.0 || release != 0.0 {
                0.65
            } else {
                0.8
            },
        );
        if pitch < 0.0 && slow > 0.0 {
            tilt = tilt.max(slow * (1.0 - pitch * 0.06));
        }
        yaw += turn;
        pitch = (pitch + tilt).clamp(-89.0, 89.0);
        let target_bank = (turn * speed * 13.0).clamp(-22.0, 22.0);
        bank += 0.1 * (target_bank - bank);
    }
    if ceiling != 0.0 && pitch < 0.0 {
        pitch = 0.0;
        tilt = 0.0;
    }
    let next = if age < 7.0 {
        speed + 0.17 * (1.05 - speed)
    } else {
        hornet_speed(speed, throttle, pitch, bank)
    };
    [next, yaw, pitch, bank, turn, tilt, release]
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
                write(env, output, &$tick(state));
            }
        }
    };
}

step!(Java_dev_kvn_FlightPhysics_fpv, fpv);
step!(Java_dev_kvn_FlightPhysics_unpowered, unpowered);
step!(Java_dev_kvn_FlightPhysics_mavic, mavic);
step!(Java_dev_kvn_FlightPhysics_hornet, hornet);

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn level_at_half_power() {
        let mut state = [0.0; 18];
        state[17] = MASS;
        state[6] = 1.0;
        state[7] = 50.0;
        state[9] = 50.0;
        let result = fpv(state);
        assert_eq!(&result[..3], &[0.0; 3]);
        assert_eq!(result[6], 1.0);
    }

    #[test]
    fn fpv_saturates_and_tracks_roll_past_one_revolution() {
        let mut state = [0.0; 18];
        state[17] = MASS;
        state[6] = 1.0;
        state[7] = 100.0;
        state[8] = 1.0;
        state[13] = 300.0;
        state[16] = 712.0;
        let next = fpv(state);
        assert_eq!(next[7], 100.0);
        assert_eq!(next[15], 720.0);
        assert!((next[11] - (300.0 - 14.0 / MASS)).abs() < 1e-8);
        assert!((next[3..7].iter().map(|x| x * x).sum::<f64>() - 1.0).abs() < 1e-10);
    }

    #[test]
    fn mavic_gimbal_uses_short_path_and_loaded_speed() {
        let result = mavic([
            0., 0., 0., 1., 1., 0., 1., 1., 0., 1., 179., 0., -179., 0., 179., 0., 0.,
        ]);
        assert!((result[3] - 179.42).abs() < 1e-8);
        assert!((result[0].hypot(result[2]) - 0.24 * 0.38).abs() < 1e-8);
        assert_eq!(result[7], 56.0);
    }

    #[test]
    fn mavic_drift_follows_the_frame_and_can_be_countered() {
        let mut state = [0.; 17];
        state[7] = 1.;
        state[10] = 90.;
        state[15] = 1.;
        let coast = mavic(state);
        assert!(coast[0].abs() < 1e-8 && coast[2] > 0. && coast[1] < 0.);
        state[3] = -1.;
        state[5] = 1.;
        let recover = mavic(state);
        assert!(recover[2] < 0. && recover[1] > 0.);
        state[7] = 0.;
        state[8] = 1.;
        state[3] = 0.;
        state[5] = 0.;
        assert_eq!(mavic(state)[2], coast[2]);
    }

    #[test]
    fn hornet_near_and_distant_clicks_have_the_same_airspeed() {
        let mut state = [2.2, 60., 100., 0., 0., 0., 0., 0., 1., 0., -10., 1., 1., 0.];
        let near = hornet(state);
        state[10] *= 100.;
        state[11] *= 100.;
        state[12] *= 100.;
        let far = hornet(state);
        assert_eq!(near[0], far[0]);
        assert!(near[0] > 2.2);
        assert!(near[2] > 0. && near[2] < 0.1);
        state[4] = 65.;
        state[11] = 0.;
        state[3] = 78.;
        let vertical = hornet(state);
        assert_eq!(vertical[1], 78.);
        assert!(vertical[0] > near[0]);
    }

    #[test]
    fn hornet_conserves_momentum_and_settles_after_diving() {
        let mut speed = 2.2;
        for _ in 0..400 {
            let next = hornet_speed(speed, 1., 80., 0.);
            assert!(next >= speed && next < 2.9);
            speed = next;
        }
        assert!(speed > 2.6);
        let exit = hornet_speed(speed, 1., 0., 0.);
        assert!(exit > 2.5 && exit < speed);
        for _ in 0..400 {
            speed = hornet_speed(speed, 1., 0., 0.);
        }
        assert!((speed - 2.2).abs() < 0.001);
        assert!(hornet_speed(2.2, 1., -30., 0.) < 2.2);
        assert!(hornet_speed(2.2, 1., 0., 20.) < 2.2);
    }

    #[test]
    fn hornet_glides_and_recovers_from_a_slow_climb() {
        let mut state = [0.7, 60., 0., 0., -55., 0., 0., 0., 0., 0., 0., 0., 0., 0.];
        for _ in 0..1200 {
            let step = hornet(state);
            assert!(step[0] > 0. && step[0] < 1.);
            state[0] = step[0];
            state[3..8].copy_from_slice(&step[1..6]);
        }
        assert!((state[4] - 4.).abs() < 0.01);
        assert!((0.59..0.61).contains(&state[0]));
    }

    #[test]
    fn hornet_releases_passed_point_and_limits_altitude() {
        let result = hornet([1., 10., 65., 0., -10., 0., 0., 0., 1., 0., 0., -1., -1., 1.]);
        assert_eq!(result[6], 1.0);
        assert_eq!(result[2], 0.0);
        assert_eq!(result[5], 0.0);
    }
}

mod camera;
mod damage;
mod view;
