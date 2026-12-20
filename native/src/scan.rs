//! Channel selection for the three in-game receiver bands.
use crate::arrays::{read_int, write_int};
use jni_sys::*;

const BANDS: i32 = 3;
const PER_BAND: i32 = 9;
const CHANNELS: usize = (BANDS * PER_BAND) as usize;
const RANGE: f64 = 256.;
const MHZ: [i32; CHANNELS] = [
    900, 1050, 1160, 1200, 1280, 1350, 1500, 1650, 1800, 2870, 3000, 3150, 3300, 3450, 3600, 3750,
    3900, 4080, 4860, 5000, 5200, 5400, 5600, 5700, 5800, 5900, 6060,
];

const MANUAL: usize = 0;
const TUNED: usize = 1;
const PREVIOUS_MASK: usize = 2;
const LEVELS: usize = 3;
const IDS: usize = LEVELS + CHANNELS;
type Scan = [i32; IDS + CHANNELS];

fn begin(scan: &mut Scan) {
    scan[LEVELS..IDS].fill(0);
    scan[IDS..].fill(-1);
}

fn add(scan: &mut Scan, channel: usize, id: i32, distance_squared: f64) {
    if channel >= CHANNELS || distance_squared > RANGE * RANGE {
        return;
    }
    let strength = ((100. * (1. - distance_squared.sqrt() / RANGE)).round() as i32).max(1);
    let current = scan[LEVELS + channel];
    if strength > current || (strength == current && id < scan[IDS + channel]) {
        scan[LEVELS + channel] = strength;
        scan[IDS + channel] = id;
    }
}

fn finish(scan: &mut Scan) -> i32 {
    let manual = scan[MANUAL];
    let levels = &scan[LEVELS..IDS];
    let mut mask = 0;
    let mut best = None;
    for (i, &strength) in levels.iter().enumerate() {
        if strength == 0 || (manual >= 0 && i != manual as usize) {
            continue;
        }
        mask |= 1 << i;
        if best.is_none_or(|j: usize| strength > levels[j]) {
            best = Some(i);
        }
    }

    // Keep a good signal when two nearby transmitters fluctuate.
    let tuned = scan[TUNED] as usize;
    scan[TUNED] = if (0..CHANNELS as i32).contains(&manual) {
        manual
    } else if let Some(strongest) = best {
        if tuned >= CHANNELS
            || levels[tuned] == 0
            || levels[strongest] > levels[tuned].saturating_add(3)
        {
            strongest as i32
        } else {
            tuned as i32
        }
    } else {
        -1
    };

    let acquired = mask & !scan[PREVIOUS_MASK];
    scan[PREVIOUS_MASK] = mask;
    if acquired == 0 {
        0
    } else {
        acquired.trailing_zeros() as i32 / PER_BAND + 1
    }
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_frequency(
    _: *mut JNIEnv,
    _: jclass,
    channel: jint,
) -> jint {
    MHZ.get(channel as usize).copied().unwrap_or(-1)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_channel(
    _: *mut JNIEnv,
    _: jclass,
    identity: jint,
) -> jint {
    identity.rem_euclid(CHANNELS as i32)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_sweep(_: *mut JNIEnv, _: jclass, age: jlong) -> jint {
    (age / 40 % BANDS as i64) as i32
}

unsafe fn edit(env: *mut JNIEnv, state: jintArray, f: impl FnOnce(&mut Scan) -> i32) -> i32 {
    let Some(mut scan) = read_int(env, state) else {
        return 0;
    };
    let pulses = f(&mut scan);
    write_int(env, state, &scan);
    pulses
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_toggle(
    env: *mut JNIEnv,
    _: jclass,
    state: jintArray,
    band: jint,
) {
    edit(env, state, |scan| {
        scan[MANUAL] = if scan[MANUAL] >= 0 {
            -1
        } else if scan[TUNED] >= 0 {
            scan[TUNED]
        } else {
            band.rem_euclid(BANDS) * PER_BAND
        };
        0
    });
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_tune(
    env: *mut JNIEnv,
    _: jclass,
    state: jintArray,
    direction: jint,
) {
    edit(env, state, |scan| {
        if scan[MANUAL] >= 0 {
            scan[MANUAL] = scan[MANUAL]
                .wrapping_add(direction)
                .rem_euclid(CHANNELS as i32);
        }
        0
    });
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_begin(
    env: *mut JNIEnv,
    _: jclass,
    state: jintArray,
) {
    edit(env, state, |scan| {
        begin(scan);
        0
    });
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_add(
    env: *mut JNIEnv,
    _: jclass,
    state: jintArray,
    channel: jint,
    id: jint,
    distance_squared: jdouble,
) {
    edit(env, state, |scan| {
        add(scan, channel as usize, id, distance_squared);
        0
    });
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_finish(
    env: *mut JNIEnv,
    _: jclass,
    state: jintArray,
) -> jint {
    edit(env, state, finish)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stable_lock_and_transmitter_tie_break() {
        let mut scan = [0; IDS + CHANNELS];
        scan[MANUAL] = -1;
        scan[TUNED] = -1;
        begin(&mut scan);
        add(&mut scan, 19, 3, 64. * 64.);
        add(&mut scan, 19, 2, 64. * 64.);
        assert_eq!(finish(&mut scan), 3);
        assert_eq!(scan[IDS + 19], 2);
        add(&mut scan, 0, 5, 59. * 59.);
        assert_eq!(finish(&mut scan), 1);
        assert_eq!(scan[TUNED], 19);
        assert_eq!(finish(&mut scan), 0);
        add(&mut scan, 0, 5, 0.);
        assert_eq!(finish(&mut scan), 0);
        assert_eq!(scan[TUNED], 0);
    }
}
