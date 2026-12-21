//! Two tracks, nine contact stations per side. Positive pitch raises the nose,
//! positive roll raises the driver's side (+X in the Blockbench model).
use crate::arrays::{read, write};
use jni_sys::*;

const STATIONS: usize = 9;
const WHEELS: usize = 2 * STATIONS;
const HALF_GAUGE: f64 = 21.8 / 16.;
const SPACING: f64 = 12.4 / 16.;
const TRAVEL: f64 = 0.29;
const BELT_DROP: f64 = 0.215;
const MAX_PITCH: f64 = 0.84;

fn forward(wheel: i32) -> f64 {
    match wheel {
        0 => 50.6 / 16.,
        8 => -50.6 / 16.,
        _ => (4. - wheel as f64) * SPACING,
    }
}

fn lateral(side: i32) -> f64 {
    if side == 0 {
        HALF_GAUGE
    } else {
        -HALF_GAUGE
    }
}

fn lift(side: i32, wheel: i32, pitch: f64, roll: f64) -> f64 {
    forward(wheel) * pitch.sin() + lateral(side) * roll.sin() * pitch.cos()
}

// Distance to the nearest point of the block within the tread width. Test
// X, Z, longitudinal and lateral axes, including diagonal and reverse approaches.
fn gap(dx: f64, dz: f64, half_x: f64, half_z: f64, fx: f64, fz: f64) -> f64 {
    let width = 0.23;
    let (x, z) = (fx.abs(), fz.abs());
    if (dx * fz - dz * fx).abs() > width + half_x * z + half_z * x {
        return f64::INFINITY;
    }
    let mut distance = (dx * fx + dz * fz).abs() - half_x * x - half_z * z;
    if x > 1e-6 {
        distance = distance.max((dx.abs() - half_x - width * z) / x);
    }
    if z > 1e-6 {
        distance = distance.max((dz.abs() - half_z - width * x) / z);
    }
    distance.max(0.)
}

fn step(
    state: &mut [f64; 10],
    floor: &[f64; WHEELS],
    compression: &mut [f64; WHEELS],
    y: f64,
    acceleration: f64,
    lateral_acceleration: f64,
) -> f64 {
    let [mut pitch, mut roll, mut vertical, mut pitch_rate, mut roll_rate, _, water, water_y, trim, heel] =
        *state;
    let (mut sum, mut fore, mut across, mut inertia) = (0., 0., 0., 0.);
    let mut highest = f64::MIN;
    let support = |index: usize| {
        // Sprocket and idler are raised and exert force only on a step.
        floor[index]
            - if matches!(index % STATIONS, 0 | 8) {
                0.40
            } else {
                0.
            }
    };
    for index in 0..WHEELS {
        let side = (index / STATIONS) as i32;
        let wheel = (index % STATIONS) as i32;
        let z = forward(wheel);
        let height = lift(side, wheel, pitch, roll);
        highest = highest.max(support(index) - height);
        let stroke = if matches!(wheel, 0 | 8) { 0. } else { 0.48 };
        // Water can carry the hull between banks. Only solid contacts
        // compress the wheels or provide ground traction.
        let mut bearing = support(index).max(y + height - stroke);
        if water > 0. {
            bearing += (water_y - bearing).max(0.) * water;
        }
        let delta = bearing - y;
        sum += delta;
        fore += delta * z;
        across += delta * lateral(side);
        inertia += z * z;
    }
    let mut grounded = highest >= y - TRAVEL && vertical <= 0.24;
    if grounded {
        // The station spacing is measured on the chassis, not the horizontal
        // projection. A 1:1 staircase therefore gives sin(pitch) = 1/sqrt(2).
        let angle = ((fore / inertia).clamp(-0.745, 0.745).asin() + acceleration * 3.6)
            .clamp(-MAX_PITCH, MAX_PITCH);
        let bank = ((across / (WHEELS as f64 * HALF_GAUGE * HALF_GAUGE)).atan()
            + lateral_acceleration * 3.1)
            .clamp(-0.40, 0.40);
        pitch_rate += (angle - pitch) * 0.082 - 0.37 * pitch_rate;
        roll_rate += (bank - roll) * 0.095 - 0.39 * roll_rate;
    } else if water > 0. {
        let angle = trim + acceleration * 1.6;
        let bank = heel + lateral_acceleration * 5.;
        pitch_rate += ((angle - pitch) * 0.060 - pitch_rate * 0.32) * water;
        roll_rate += ((bank - roll) * 0.074 - roll_rate * 0.33) * water;
    } else {
        // Keep short gaps compliant. In a sustained fall, pitch the nose
        // down progressively instead of carrying the ramp angle indefinitely.
        let falling = ((-vertical - 0.32) / 1.5).clamp(0., 1.);
        pitch_rate = pitch_rate * 0.84 - (pitch + 0.16) * 0.030 * falling;
        // Without a supporting track there is no restoring roll torque.
        // Preserve momentum until contact or handoff to the free chassis.
        roll_rate *= 0.995;
    }
    pitch = (pitch + pitch_rate).clamp(-MAX_PITCH, MAX_PITCH);
    roll = (roll + roll_rate).clamp(-0.40, 0.40);

    highest = f64::MIN;
    for index in 0..WHEELS {
        let height = lift(
            (index / STATIONS) as i32,
            (index % STATIONS) as i32,
            pitch,
            roll,
        );
        highest = highest.max(support(index) - height);
    }
    if grounded {
        let target = (y + sum / WHEELS as f64).max(highest - TRAVEL * 0.68);
        vertical += (target - y) * 0.135 - vertical * 0.44;
    } else if water > 0. {
        // Damped heave. Absorb a fast water entry while the deck still
        // clears the surface, then settle to the equilibrium draft.
        let lift = ((water_y - y) * 0.105).clamp(-0.08, 0.095);
        vertical += (lift - 0.36 * vertical) * water - 0.08 * (1. - water);
        vertical = vertical.clamp(-2.5 + 2.28 * (water * 1.8).min(1.), 0.24);
    } else {
        // Stay within the 3.2-block ground sweep even on a long drop.
        vertical = (vertical.min(0.24) - 0.135).max(-3.05);
    }
    let mut next = y + vertical;
    if next < highest - TRAVEL {
        next = highest - TRAVEL;
        vertical = if vertical < -0.55 {
            // A short, damped rebound at the compression stop.
            (-vertical * 0.038).min(0.095)
        } else {
            vertical.clamp(0., 0.15)
        };
        grounded = true;
    }

    for side in 0..2 {
        let first = side * STATIONS + 1;
        for wheel in 1..=7 {
            let i = side * STATIONS + wheel;
            let height = lift(side as i32, wheel as i32, pitch, roll);
            let target = (floor[i] - next - height).clamp(-TRAVEL, TRAVEL);
            compression[i] = target.max(compression[i] - 0.075);
        }
        // Bridge narrow gaps and release springs gradually.
        for j in first + 1..=first + 6 {
            compression[j] = compression[j].max(compression[j - 1] - BELT_DROP);
        }
        for j in (first..=first + 5).rev() {
            compression[j] = compression[j].max(compression[j + 1] - BELT_DROP);
        }
        // Tension prevents a free wheel pulling the belt down into a narrow
        // slot between two supported wheels. Keep a little sag over long spans.
        for a in first..first + 5 {
            for b in a + 2..=first + 6 {
                for j in a + 1..b {
                    let f = (j - a) as f64 / (b - a) as f64;
                    let line = compression[a] + (compression[b] - compression[a]) * f;
                    let sag = 0.012 * ((b - j) * (j - a)) as f64;
                    compression[j] = compression[j].max(line - sag);
                }
            }
        }
    }
    *state = [
        pitch,
        roll,
        vertical,
        pitch_rate,
        roll_rate,
        grounded as i32 as f64,
        water,
        water_y,
        trim,
        heel,
    ];
    next
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_forward(
    _: *mut JNIEnv,
    _: jclass,
    wheel: jint,
) -> jdouble {
    forward(wheel)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_lateral(
    _: *mut JNIEnv,
    _: jclass,
    side: jint,
) -> jdouble {
    lateral(side)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_gap(
    _: *mut JNIEnv,
    _: jclass,
    dx: f64,
    dz: f64,
    hx: f64,
    hz: f64,
    fx: f64,
    fz: f64,
) -> jdouble {
    gap(dx, dz, hx, hz, fx, fz)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_edgeHeight(
    _: *mut JNIEnv,
    _: jclass,
    top: f64,
    gap: f64,
) -> jdouble {
    top - 1.28 * gap * gap
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_lift(
    _: *mut JNIEnv,
    _: jclass,
    side: jint,
    wheel: jint,
    pitch: f64,
    roll: f64,
) -> jdouble {
    lift(side, wheel, pitch, roll)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_travel(
    _: *mut JNIEnv,
    _: jclass,
    distance: f64,
    turn: f64,
    side: jint,
) -> jdouble {
    distance - lateral(side) * turn
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_suspension(
    env: *mut JNIEnv,
    _: jclass,
    state: jdoubleArray,
    floor: jdoubleArray,
    springs: jdoubleArray,
    y: f64,
    acceleration: f64,
    lateral_acceleration: f64,
) -> jdouble {
    let Some(mut chassis) = read(env, state) else {
        return y;
    };
    let Some(floor) = read(env, floor) else {
        return y;
    };
    let Some(mut compression) = read(env, springs) else {
        return y;
    };
    let next = step(
        &mut chassis,
        &floor,
        &mut compression,
        y,
        acceleration,
        lateral_acceleration,
    );
    write(env, state, &chassis);
    write(env, springs, &compression);
    next
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slope_and_fall() {
        let mut state = [0.; 10];
        let mut compression = [0.; WHEELS];
        let mut y = 0.;
        let mut floor = std::array::from_fn(|i| 0.2 * forward((i % STATIONS) as i32));
        for _ in 0..90 {
            y = step(&mut state, &floor, &mut compression, y, 0., 0.);
        }
        assert!((state[0].sin() - 0.2).abs() < 0.01);
        assert!(state[1].abs() < 0.001);
        assert_eq!(state[5], 1.);
        floor.fill(f64::NEG_INFINITY);
        let next = step(&mut state, &floor, &mut compression, y, 0., 0.);
        assert!(next < y);
        assert_eq!(state[5], 0.);
    }

    #[test]
    fn long_drop_lands_on_the_first_solid_surface() {
        let mut state = [0.; 10];
        let mut compression = [0.; WHEELS];
        let mut y = 60.;
        for tick in 0..100 {
            let ground = if y <= 3.2 { 0. } else { f64::NEG_INFINITY };
            y = step(&mut state, &[ground; WHEELS], &mut compression, y, 0., 0.);
            assert!(y >= -TRAVEL - 0.001);
            if tick == 20 {
                assert!(y < 30. && state[0] < -0.05);
            }
            if tick == 34 {
                assert_eq!(state[5], 1.);
            }
        }
        assert!(y.abs() < 0.001 && state[0].abs() < 0.001);
    }

    #[test]
    fn floating_hull_settles_and_recovers_from_submersion() {
        let floor = [f64::NEG_INFINITY; WHEELS];
        for (mut y, speed) in [(1., -1.5), (-4., 0.)] {
            let mut state = [0.; 10];
            state[0] = -0.14;
            state[1] = 0.09;
            state[2] = speed;
            let mut compression = [0.; WHEELS];
            for _ in 0..100 {
                state[6] = ((1.34_f64 - y) / 0.90).clamp(0., 1.);
                y = step(&mut state, &floor, &mut compression, y, 0., 0.);
                if speed < 0. {
                    assert!(y > -0.64);
                }
            }
            assert!(y.abs() < 0.001 && state[0].abs() + state[1].abs() < 0.001);
            assert_eq!(state[5], 0.);
            assert!(compression[1] < 0.);
        }
    }
}
