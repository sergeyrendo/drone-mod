//! Five-tick fire simulation. One world-owned direct buffer, no retained pointers.
//! Face order is Minecraft's DOWN UP NORTH SOUTH WEST EAST, then plume and ember.
//! Every contact indexes a shared material row, so several flames heat a block
//! together and it can only break, melt or catch fire once per batch.
use jni_sys::{jboolean, jclass, jfloat, jint, jobject, JNIEnv};

const BATCH: usize = 128;
const CELL: usize = 20;
const MAT: usize = 8;
const FACES: usize = 8;
const BASE: usize = BATCH * CELL;
const SIZE: usize = BASE + BATCH * FACES * MAT;
const BURN_OUT: i32 = 1;
const EXTINGUISH: i32 = 2;
const CONTACT: i32 = 4;
const SMOKE: i32 = 8;

struct Weather {
    x: f32,
    z: f32,
    spread: f32,
    glass: bool,
}

fn chance(seed: &mut u32) -> f32 {
    *seed ^= *seed << 13;
    *seed ^= *seed >> 17;
    *seed ^= *seed << 5;
    (*seed >> 8) as f32 / 16777216.0
}

fn advance(c: &mut [f32], materials: &mut [f32], weather: &Weather, wind: f32) {
    // Power, peak, age, fuel, capacity, flags, air, flammability, neighbours,
    // scorch stage, outcome flags, salt and eight material indices.
    let flags = c[5] as i32;
    if flags & 4 != 0 {
        c[10] = EXTINGUISH as f32;
        return;
    }
    let surface = flags & 1 != 0;
    let rain = flags & 2 != 0;
    let air = if surface { 6.0 } else { c[6] };
    let fan = if air >= 2.0 { wind } else { 0.0 };
    let oxygen = if air == 0.0 {
        0.22
    } else {
        (0.55 + air * 0.2).min(1.0)
    };
    let develop = if surface {
        400.0
    } else if c[7] >= 30.0 {
        60.0
    } else {
        160.0
    };
    c[2] += 5.0;
    let growth = (c[2] / develop).min(1.0);
    let fuel = (c[3] / c[4].max(1.0)).clamp(0.0, 1.0);
    let supply = oxygen * (fuel / 0.30).min(1.0) * (1.0 + 0.30 * fan);
    let mut desired =
        (supply.min(1.0) * (0.12 + 0.88 * growth * growth) * (1.0 + 0.06 * c[8])).min(1.0);
    if growth < 1.0 {
        desired = desired.max(c[0]);
    }
    if rain {
        desired *= 0.45;
    }
    let power = c[0] + (desired - c[0]) * if desired > c[0] { 0.06 } else { 0.05 };
    c[0] = power;
    c[1] = c[1].max(power);
    c[3] -= (5.0 * (0.35 + 0.9 * power) * (1.0 + 0.25 * fan) * if rain { 1.8 } else { 1.0 }).ceil();
    c[9] = if fuel < 0.70 || power > 0.72 {
        3.0
    } else {
        2.0
    };
    if rain && power < 0.06 && c[2] > 60.0 {
        c[10] = EXTINGUISH as f32;
        return;
    }
    if c[3] <= 0.0 {
        c[10] = BURN_OUT as f32;
        return;
    }
    let mut rng = (c[11] as u32).wrapping_add(1).wrapping_mul(0x9e3779b9);
    let mut actions = 0;
    if power > 0.3 {
        actions |= CONTACT;
    }
    if power > 0.2 {
        actions |= SMOKE;
    }
    // Preserve the spread sequence after moving crackle to the audio mixer.
    let _ = chance(&mut rng);
    c[10] = actions as f32;
    let dryness = if rain { 0.25 } else { 1.0 };
    let spread = weather.spread * power * dryness;
    let along = [
        0.0, 0.0, -weather.z, weather.z, -weather.x, weather.x, 0.0, wind,
    ];
    for (side, &index) in c[12..].iter().enumerate() {
        if index < 0.0 || index >= (materials.len() / MAT) as f32 {
            continue;
        }
        let offset = index as usize * MAT;
        // Kind, flammability, scorch, residual heat, action, ignition power,
        // minimum stain, surface source (batch index + 1).
        let m = &mut materials[offset..offset + MAT];
        if m[4] != 0.0 {
            continue;
        }
        let kind = m[0] as i32;
        if kind == 3 {
            if surface && power > 0.4 && chance(&mut rng) < 0.07 * weather.spread * dryness {
                m[4] = 5.0;
                m[5] = 1000.0 + (1200.0 * chance(&mut rng)).floor();
            }
            continue;
        }
        if side == 0 {
            m[6] = m[6].max(c[9]);
        }
        let plume = side == 6;
        let ember = side == 7;
        if m[1] > 0.0 && spread > 0.0 {
            let base = match side {
                0 => 0.004,
                1 => 0.060,
                6 => 0.024,
                7 => 0.012,
                _ => 0.019,
            };
            let rate = base * (1.0 + 1.8 * along[side]).max(0.15) * ((m[1] + 5.0) / 30.0).min(2.0);
            if chance(&mut rng) < spread * rate {
                m[4] = 1.0;
                m[5] = if ember { power * 0.5 } else { power };
                continue;
            }
        }
        if ember {
            continue;
        }
        m[3] += power
            * if plume {
                0.16
            } else if side == 1 {
                0.075
            } else {
                0.045
            };
        if kind == 1 && weather.glass && m[3] >= 0.55 {
            m[4] = 2.0;
        } else if kind == 2 && m[3] >= 0.30 {
            m[4] = 3.0;
        } else if m[3] >= if m[2] >= 4.0 { 3.0 } else { 1.0 } {
            // A smoke column only deposits soot. It cannot demolish a distant roof.
            if !plume || m[2] < 3.0 {
                m[4] = 4.0;
            }
            m[3] = 0.0;
        }
    }
}

/// # Safety
/// NativeFire supplies a private aligned direct byte buffer, exclusively
/// borrowed for this synchronous server-thread call. No JNI calls while borrowed.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_kvn_NativeFire_solve(
    env: *mut JNIEnv,
    _: jclass,
    buffer: jobject,
    count: jint,
    targets: jint,
    x: jfloat,
    z: jfloat,
    spread: jfloat,
    glass: jboolean,
) -> jboolean {
    if buffer.is_null() || count as usize > BATCH || targets as usize > BATCH * FACES {
        return 0;
    }
    let jni = &**env;
    if jni.GetDirectBufferCapacity.unwrap()(env, buffer) != (SIZE * size_of::<f32>()) as i64 {
        return 0;
    }
    let ptr = jni.GetDirectBufferAddress.unwrap()(env, buffer).cast::<f32>();
    if ptr.is_null() || !ptr.is_aligned() {
        return 0;
    }
    let data = std::slice::from_raw_parts_mut(ptr, BASE + targets as usize * MAT);
    let (cells, materials) = data.split_at_mut(BASE);
    let weather = Weather {
        x,
        z,
        spread,
        glass: glass != 0,
    };
    let wind = x.hypot(z);
    for c in cells.chunks_exact_mut(CELL).take(count as usize) {
        advance(c, materials, &weather, wind);
    }
    1
}

// Positive float distance in the upper half, original index in the lower.
// Ties keep the original order. No allocations or O(n log n) full sort.
fn nearest(keys: &mut [u64], keep: usize) {
    if keep < keys.len() {
        keys.select_nth_unstable(keep);
    }
    keys[..keep].sort_unstable();
}

/// # Safety
/// FireOrder exclusively owns this native-order direct ByteBuffer on the client thread.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_kvn_client_FireOrder_select(
    env: *mut JNIEnv,
    _: jclass,
    buffer: jobject,
    count: jint,
    keep: jint,
) -> jboolean {
    if buffer.is_null() || keep < 0 || keep > count {
        return 0;
    }
    let jni = &**env;
    if jni.GetDirectBufferCapacity.unwrap()(env, buffer) < i64::from(count) * 8 {
        return 0;
    }
    let ptr = jni.GetDirectBufferAddress.unwrap()(env, buffer).cast::<u64>();
    if ptr.is_null() || !ptr.is_aligned() {
        return 0;
    }
    nearest(
        std::slice::from_raw_parts_mut(ptr, count as usize),
        keep as usize,
    );
    1
}

#[cfg(test)]
mod tests {
    use super::*;
    const STILL: Weather = Weather {
        x: 0.0,
        z: 0.0,
        spread: 0.0,
        glass: true,
    };
    fn flame() -> [f32; CELL] {
        let mut c = [0.0; CELL];
        c[0] = 0.5;
        c[3] = 1000.0;
        c[4] = 1000.0;
        c[6] = 5.0;
        c[12..].fill(-1.0);
        c
    }

    #[test]
    fn nearest_only_sorts_display_budget() {
        let mut keys: Vec<_> = (0..3000_u64)
            .map(|id| ((id * 31 % 123) << 32) | id)
            .collect();
        let mut reference = keys.clone();
        reference.sort_unstable();
        nearest(&mut keys, 240);
        assert_eq!(&keys[..240], &reference[..240]);
    }

    #[test]
    fn water_and_exhaustion_are_distinct() {
        let mut c = flame();
        c[5] = 4.0;
        advance(&mut c, &mut [], &STILL, 0.0);
        assert_eq!(c[10], EXTINGUISH as f32);
        assert_eq!(c[3], 1000.0);
        c[5] = 0.0;
        c[3] = 1.0;
        advance(&mut c, &mut [], &STILL, 0.0);
        assert_eq!(c[10], BURN_OUT as f32);
    }

    #[test]
    fn shared_heat_and_ground() {
        let mut c = flame();
        c[12] = 0.0;
        let mut m = [0.0; MAT];
        m[0] = 1.0;
        m[3] = 0.51;
        advance(&mut c, &mut m, &STILL, 0.0);
        assert_eq!(m[6], 2.0);
        assert_eq!(m[4], 0.0);
        advance(&mut c, &mut m, &STILL, 0.0);
        assert_eq!(m[4], 2.0);
    }

    #[test]
    fn oxygen_rain_and_spread_switch() {
        let mut c = flame();
        c[13] = 0.0;
        let mut wet = c;
        wet[5] = 2.0;
        let mut sealed = c;
        sealed[6] = 0.0;
        let mut m = [0.0; MAT];
        m[1] = 50.0;
        for _ in 0..50 {
            advance(&mut c, &mut m, &STILL, 0.0);
            advance(&mut wet, &mut [], &STILL, 0.0);
            advance(&mut sealed, &mut [], &STILL, 0.0);
        }
        assert!(c[0] > wet[0] && c[0] > sealed[0]);
        assert_ne!(m[4], 1.0);
        m[4] = 0.0;
        advance(
            &mut c,
            &mut m,
            &Weather {
                spread: 100.0,
                ..STILL
            },
            0.0,
        );
        assert_eq!(m[4], 1.0);
    }
}
