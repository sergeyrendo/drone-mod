//! Two tracks, nine contact stations per side. Positive pitch raises the nose,
//! positive roll raises the driver's side (+X in the Blockbench model).
use jni_sys::*;

const HALF_GAUGE: f64 = 21.8 / 16.;
const SPACING: f64 = 12.4 / 16.;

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
