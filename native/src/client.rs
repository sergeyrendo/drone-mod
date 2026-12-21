//! SkyRanger mesh processing and position constraints for articulated item models.
use crate::arrays::{read_float, with_doubles, with_floats, write_float};
use jni_sys::{jboolean, jclass, jdoubleArray, jfloatArray, jint, jsize, JNIEnv};
use std::ptr;

type Point = [f32; 3];

fn point(values: &[f32], i: usize) -> Point {
    [values[i], values[i + 1], values[i + 2]]
}

fn difference(a: Point, b: Point) -> Point {
    std::array::from_fn(|i| a[i] - b[i])
}

fn cross([x, y, z]: Point, [u, v, w]: Point) -> Point {
    [y * w - z * v, z * u - x * w, x * v - y * u]
}

fn length([x, y, z]: Point) -> f32 {
    (x * x + y * y + z * z).sqrt()
}

// Model format is four interleaved XYZ/UV vertices per quad. A single
// flat normal is shared by the four vertices, including degenerate faces.
fn normals(vertices: &[f32]) -> Vec<f32> {
    let mut result = Vec::with_capacity(vertices.len() / 20 * 3);
    for quad in vertices.chunks_exact(20) {
        let origin = point(quad, 0);
        let normal = cross(
            difference(point(quad, 5), origin),
            difference(point(quad, 10), origin),
        );
        let size = length(normal);
        let unit = if size > 0.0 && size.is_finite() {
            normal.map(|n| n / size)
        } else {
            [0.0, 1.0, 0.0]
        };
        result.extend_from_slice(&unit);
    }
    result
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_normals(
    env: *mut JNIEnv,
    _: jclass,
    vertices: jfloatArray,
) -> jfloatArray {
    let Some(values) = with_floats(env, vertices, normals) else {
        return ptr::null_mut();
    };
    // Output length is 3/20 of a Java array length, hence always fits jsize.
    let jni = &**env;
    let size = values.len() as jsize;
    let result = jni.NewFloatArray.unwrap()(env, size);
    if !result.is_null() && size > 0 {
        jni.SetFloatArrayRegion.unwrap()(env, result, 0, size, values.as_ptr());
    }
    result
}

const LINKS: usize = 13;
const POSITIONS: usize = (LINKS + 1) * 3;

// The world-to-item transform comes from the current JOML pose. Rotate the
// previous point into that frame before adding angular inertia.
fn advance_sling(
    state: &mut [f32; POSITIONS * 2],
    rest: &[f32; POSITIONS],
    acceleration: Point,
    [x, y, z, w]: [f32; 4],
) {
    let (current, previous) = state.split_at_mut(POSITIONS);
    let axis = [x, y, z];
    for offset in (3..LINKS * 3).step_by(3) {
        let p = point(current, offset);
        let inertia = cross(axis, p);
        let spin = cross(axis, inertia);
        let velocity = std::array::from_fn(|i| {
            (p[i] - previous[offset + i]) * 0.83
                + acceleration[i]
                + 0.56 * (w * inertia[i] + spin[i])
        });
        let damping = 0.06 / length(velocity).max(0.06);
        for i in 0..3 {
            previous[offset + i] = p[i];
            let next = p[i] + velocity[i] * damping;
            current[offset + i] = next + 0.055 * (rest[offset + i] - next);
        }
    }

    // Alternate sweep direction to avoid favouring one pin. Both pins stay fixed.
    let lengths: [f32; LINKS] =
        std::array::from_fn(|i| length(difference(point(rest, i * 3), point(rest, i * 3 + 3))));
    for pass in 0..12 {
        for k in 0..LINKS {
            let i = if pass % 2 == 0 { k } else { LINKS - 1 - k };
            let start = i * 3;
            let delta = difference(point(current, start + 3), point(current, start));
            let correction = (1.0 - lengths[i] / length(delta).max(0.00001))
                * if i == 0 || i == LINKS - 1 { 1.0 } else { 0.5 };
            for component in 0..3 {
                let amount = delta[component] * correction;
                if i > 0 {
                    current[start + component] += amount;
                }
                if i + 1 < LINKS {
                    current[start + 3 + component] -= amount;
                }
            }
        }
        // Keep the webbing outside the tube.
        for i in 1..LINKS {
            current[i * 3 + 1] = current[i * 3 + 1].min(-0.075);
        }
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_sling(
    env: *mut JNIEnv,
    _: jclass,
    state: jfloatArray,
    rest: jfloatArray,
    ax: f32,
    ay: f32,
    az: f32,
    qx: f32,
    qy: f32,
    qz: f32,
    qw: f32,
) {
    let Some(mut values) = read_float(env, state) else {
        return;
    };
    let Some(reference) = read_float(env, rest) else {
        return;
    };
    advance_sling(&mut values, &reference, [ax, ay, az], [qx, qy, qz, qw]);
    write_float(env, state, &values);
}

const SHOES: usize = 84;
const SHOE_PITCH: f64 = 2.906905;

// Uniformly space the shoes along the path after suspension compression.
// Return three wheel angles followed by triples of (height, z, angle).
fn belt(
    path: &[f32],
    previous: i64,
    current: i64,
    partial: f32,
    travel: f64,
) -> [f32; SHOES * 3 + 3] {
    let mut output = [0.0; SHOES * 3 + 3];
    let cycle = -travel * (std::f64::consts::TAU / (SHOES as f64 * SHOE_PITCH));
    output[..3].copy_from_slice(&[7.0, 6.0, 15.0].map(|rev| (rev * cycle) as f32));
    let n = path.len() / 2;
    if n < 2 {
        return output;
    }
    let mut arc: Vec<[f32; 3]> = Vec::with_capacity(n + 1);
    let mut sum = 0.0;
    for sample in path.chunks_exact(2) {
        let z = sample[1];
        let y = sample[0]
            + if sample[0] < 10.0 {
                crate::common::belt_lift(previous, current, z, partial)
            } else {
                0.0
            };
        if let Some(&[last_y, last_z, _]) = arc.last() {
            sum += (y - last_y).hypot(z - last_z);
        }
        arc.push([y, z, sum]);
    }
    let [first_y, first_z, _] = arc[0];
    sum += (first_y - arc[n - 1][0]).hypot(first_z - arc[n - 1][1]);
    arc.push([first_y, first_z, sum]);
    // The return/tensioner can take up small variations in the lower run.
    // Keep all road-wheel contact coordinates fixed and distribute take-up
    // over both curved ends. Short synthetic paths don't have return wheels.
    let nominal = (SHOES as f64 * SHOE_PITCH) as f32;
    if (sum - nominal).abs() < 16.0 && (sum - nominal).abs() > 0.06 {
        for _ in 0..2 {
            let shift = ((sum - nominal) * 0.27).clamp(-0.85, 0.85);
            sum = 0.0;
            let mut previous = None::<(f32, f32)>;
            for [y, z, length] in &mut arc {
                let weight = ((z.abs() - 37.2) / 17.5).clamp(0.0, 1.0);
                *z -= shift * weight * z.signum();
                if let Some((last_y, last_z)) = previous {
                    sum += (*y - last_y).hypot(*z - last_z);
                }
                previous = Some((*y, *z));
                *length = sum;
            }
        }
    }
    let spacing = sum / SHOES as f32;
    let links = travel / SHOE_PITCH;
    let phase = (links - links.floor()) * spacing as f64;
    let mut segment = 0;
    for (i, shoe) in output[3..].chunks_exact_mut(3).enumerate() {
        let distance = (phase + (spacing * i as f32) as f64) as f32;
        while segment < n - 1 && arc[segment + 1][2] < distance {
            segment += 1;
        }
        let prev = arc[(segment + n - 1) % n];
        let a = arc[segment];
        let b = arc[segment + 1];
        let after = arc[(segment + 2) % n];
        let f = (distance - a[2]) / (b[2] - a[2]).max(f32::EPSILON);
        let lerp = |u: f32, v: f32| u + (v - u) * f;
        let dy = lerp(b[0] - prev[0], after[0] - a[0]);
        let dz = lerp(b[1] - prev[1], after[1] - a[1]);
        shoe.copy_from_slice(&[lerp(a[0], b[0]), lerp(a[1], b[1]), (-dy).atan2(dz)]);
    }
    output
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_belt(
    env: *mut JNIEnv,
    _: jclass,
    path: jfloatArray,
    previous: i64,
    current: i64,
    partial: f32,
    travel: f64,
    result: jfloatArray,
) {
    if let Some(out) = with_floats(env, path, |points| {
        belt(points, previous, current, partial, travel)
    }) {
        write_float(env, result, &out);
    }
}

// Convert the aircraft's +Z-forward quaternion to the camera's yaw, pitch
// and bank. Deriving bank from the rotated up vector also handles a vertical lens.
fn lens([x, y, z, w]: [f32; 4], zoom: f32) -> [f32; 4] {
    let k = 2.0 / (x * x + y * y + z * z + w * w).max(f32::EPSILON);
    let forward = [
        k * (x * z + w * y),
        k * (y * z - w * x),
        1.0 - k * (x * x + y * y),
    ];
    let up = [
        k * (x * y - w * z),
        1.0 - k * (x * x + z * z),
        k * (y * z + w * x),
    ];
    let horizontal = forward[0].hypot(forward[2]);
    let yaw = if horizontal < 1e-6 {
        0.0
    } else {
        (-forward[0]).atan2(forward[2])
    };
    let pitch = (-forward[1]).atan2(horizontal);
    let left = [yaw.cos(), 0.0, yaw.sin()];
    let dot_up = |v: Point| up[0] * v[0] + up[1] * v[1] + up[2] * v[2];
    let bank = (-dot_up(left)).atan2(dot_up(cross(forward, left)));
    let fov = if zoom > 0.0 {
        2.0 * (35f32.to_radians().tan() / zoom).atan()
    } else {
        64f32.to_radians()
    };
    [yaw.to_degrees(), pitch.to_degrees(), bank.to_degrees(), fov]
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_lens(
    env: *mut JNIEnv,
    _: jclass,
    x: f32,
    y: f32,
    z: f32,
    w: f32,
    zoom: f32,
    result: jfloatArray,
) {
    write_float(env, result, &lens([x, y, z, w], zoom));
}

fn route_look(
    [pitch, roll, x, y]: [f32; 4],
    yaw_change: f32,
    pitch_change: f32,
    zoom: f32,
    cursor: bool,
) -> [f32; 4] {
    if cursor {
        [
            pitch,
            roll,
            (x + yaw_change / 58.0).clamp(-0.97, 0.97),
            (y + pitch_change / 35.0).clamp(-0.95, 0.93),
        ]
    } else {
        [pitch - pitch_change / zoom, roll + yaw_change / zoom, x, y]
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_routeLook(
    env: *mut JNIEnv,
    _: jclass,
    state: jfloatArray,
    yaw: f32,
    pitch: f32,
    zoom: f32,
    cursor: jboolean,
) {
    if let Some(input) = read_float(env, state) {
        write_float(
            env,
            state,
            &route_look(input, yaw, pitch, zoom, cursor != 0),
        );
    }
}

// Input: relative XYZ, velocity XYZ, contact number, category and ally flag.
// Output: the eight sortable table columns followed by the original contact index.
const COLUMNS: usize = 9;
fn radar(
    input: &[f64],
    velocity: [f64; 3],
    filter: i32,
    column: i32,
    reverse: bool,
) -> Vec<[f64; COLUMNS]> {
    let mut tracks = Vec::with_capacity(input.len() / COLUMNS);
    for (index, data) in input.chunks_exact(COLUMNS).enumerate() {
        let friendly = data[8] != 0.0;
        if filter == 1 && friendly || filter == 2 && !friendly {
            continue;
        }
        let dot = |a: &[f64], b: &[f64]| a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        let distance = dot(data, data).sqrt();
        let motion = &data[3..6];
        let closing = if distance < 1e-4 {
            0.0
        } else {
            (dot(data, &velocity) - dot(data, motion)) * 20.0 / distance
        };
        let priority = if friendly {
            0.0
        } else {
            ((closing.max(0.0) + 8.0) * 5.0 / distance.max(1.0)).min(9.9)
        };
        let bearing = data[0].atan2(-data[2]).to_degrees();
        let round = |value: f64| (value + 0.5).floor();
        tracks.push([
            data[6],
            round(bearing).rem_euclid(360.0),
            round(distance),
            round(data[1]),
            dot(motion, motion).sqrt() * 20.0,
            priority,
            data[7],
            data[8],
            index as f64,
        ]);
    }
    let key = column.clamp(0, 7) as usize;
    tracks.sort_unstable_by(|a, b| {
        let cmp = a[key].total_cmp(&b[key]);
        let ordered = if reverse { cmp.reverse() } else { cmp };
        ordered.then_with(|| a[0].total_cmp(&b[0]))
    });
    tracks
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_radar(
    env: *mut JNIEnv,
    _: jclass,
    tracks: jdoubleArray,
    dx: f64,
    dy: f64,
    dz: f64,
    filter: jint,
    column: jint,
    reverse: jboolean,
) -> jint {
    let Some(rows) = with_doubles(env, tracks, |data| {
        radar(data, [dx, dy, dz], filter, column, reverse != 0)
    }) else {
        return 0;
    };
    // Each input row produces at most one output of the same size. Write only
    // after with_doubles has released the JVM's read-only copy.
    if !rows.is_empty() {
        let data = rows.as_flattened();
        (**env).SetDoubleArrayRegion.unwrap()(env, tracks, 0, data.len() as jsize, data.as_ptr());
    }
    rows.len() as jint
}

const ENGINE_SIZE: usize = 13;
// First seven slots are replicated over time by each client (observed, running ticks,
// gain, demand, travel, gear, RPM). The remaining slots hold three gain/pitch pairs.
fn engine(
    state: &mut [f32; ENGINE_SIZE],
    occupied: bool,
    enabled: bool,
    cabin: bool,
    load: f32,
    left: f64,
    right: f64,
) -> jint {
    let [observed, running, gain, demand, travel, gear, rpm, ..] = state;
    let start = *observed != 0. && occupied && *running == 0. && *gain < 0.01;
    *observed = 1.;
    if occupied {
        // A vehicle already occupied when its chunk loads is running.
        if *running == 0. && !start {
            *running = 50.;
        }
        *running = (*running + 1.).min(60.);
    } else {
        *running = 0.;
    }
    let wanted = ((*running - 11.) / 19.).clamp(0., 1.);
    let step = if occupied { 0.08 } else { 0.045 };
    *gain += (wanted - *gain).clamp(-step, step);
    if !enabled || !occupied && *gain == 0. {
        state[7..].fill(0.);
        return 0;
    }
    // Counter-rotation contributes to the noise. Ignore position corrections at rest.
    let mut belt = (left.abs() + right.abs()) as f32 * 0.5;
    if load == 0. && belt < 0.004 {
        belt = 0.;
    }
    // Ignore small position corrections while cruising at maximum speed.
    let rolling = (belt / crate::drive::TOP_SPEED as f32).min(1.);
    let rolling = if rolling > 0.965 { 1. } else { rolling };
    *travel += (if rolling > 0. { 0.16 } else { 0.32 }) * (rolling - *travel);
    if *travel < 0.0005 {
        *travel = 0.;
    }
    *demand += 0.12 * (load - *demand);
    // Hysteresis prevents repeated shifts when speed is near a boundary.
    if *gear < 4. && *travel > 0.19 + 0.20 * *gear {
        *gear += 1.;
    } else if *gear > 0. && *travel < 0.13 + 0.20 * (*gear - 1.) {
        *gear -= 1.;
    }
    let target = (0.39 * *demand + 1.08 * *travel - 0.155 * *gear).clamp(0., 1.);
    let diff = target - *rpm;
    if diff.abs() > 0.003 || target < 0.01 {
        *rpm += (diff * 0.13).clamp(-0.027, 0.034);
    }
    let volume = *gain * if cabin { 0.68 } else { 1. };
    let power = (*rpm * 1.35 + *demand * 0.27).clamp(0., 1.);
    let voices = [
        volume * (0.52 - 0.41 * power),
        0.94 + 0.44 * *rpm,
        volume * power * (0.45 + 0.34 * *demand),
        0.77 + 0.37 * *rpm,
        volume * 0.46 * travel.sqrt(),
        0.59 + 0.59 * travel.sqrt(),
    ];
    state[7..].copy_from_slice(&voices);
    if start {
        2
    } else {
        1
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_engine(
    env: *mut JNIEnv,
    _: jclass,
    state: jfloatArray,
    occupied: jboolean,
    enabled: jboolean,
    cabin: jboolean,
    load: f32,
    left: f64,
    right: f64,
) -> jint {
    let Some(mut values) = read_float(env, state) else {
        return 0;
    };
    let mode = engine(
        &mut values,
        occupied != 0,
        enabled != 0,
        cabin != 0,
        load,
        left,
        right,
    );
    write_float(env, state, &values);
    mode
}

// Delay in ticks, distant mix, main gain, optional impact gain.
fn cue(distance: f64, shot: bool, airburst: bool) -> [f32; 4] {
    // Leave some rolloff beyond the 1024-block burst, including chase view.
    let cutoff = if shot { 768. } else { 1152. };
    if distance >= cutoff {
        return [0.; 4];
    }
    // Blend recordings across 24..84 blocks. OpenAL applies the final
    // linear rolloff relative to the listener as it moves.
    let t = ((distance as f32 - 24.) / 60.).clamp(0., 1.);
    let far = t * t * (3. - 2. * t);
    let main = if shot {
        1.0 - 0.18 * far
    } else {
        0.86 - 0.10 * far
    };
    let impact = if !shot && !airburst {
        0.66 * (1. - far)
    } else {
        0.
    };
    [(distance / 17.15).round() as f32, far, main, impact]
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_cue(
    env: *mut JNIEnv,
    _: jclass,
    distance: f64,
    shot: jboolean,
    airburst: jboolean,
    output: jfloatArray,
) {
    write_float(env, output, &cue(distance, shot != 0, airburst != 0));
}

const WIDTH: usize = 192;

// The first row retains northern heights across calls. Replace this row's
// RGB samples with the ABGR values expected by NativeImage.
fn shade(data: &mut [i32; WIDTH * 3], row: i32, z: i32, origin: f64, range: i32) {
    let (north, rest) = data.split_at_mut(WIDTH);
    let (heights, pixels) = rest.split_at_mut(WIDTH);
    let mut west = 0i32;
    for i in 0..WIDTH {
        let rgb = pixels[i];
        if rgb < 0 {
            pixels[i] = 0xff211912u32 as i32;
            continue;
        }
        let h = heights[i];
        let slope = if i == 0 || row == 0 {
            0
        } else {
            (2 * i64::from(h) - i64::from(west) - i64::from(north[i])).clamp(-4, 4)
        };
        let x = (origin + ((2 * i + 1) as f64 / WIDTH as f64 - 1.) * range as f64).floor() as i32;
        let grain = (x.wrapping_mul(31) ^ z.wrapping_mul(117)) & 7;
        let light = 0.34 + 0.045 * slope as f64 + (grain - 3) as f64 * 0.006;
        let red = 10 + (((rgb >> 16) & 255) as f64 * light) as i32;
        let green = 12 + (((rgb >> 8) & 255) as f64 * light * 0.86) as i32;
        let blue = 13 + ((rgb & 255) as f64 * light * 0.77) as i32;
        pixels[i] = (0xff000000u32 as i32) | (blue << 16) | (green << 8) | red;
        north[i] = h;
        west = h;
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_client_NativeClient_shade(
    env: *mut JNIEnv,
    _: jclass,
    data: jni_sys::jintArray,
    row: jint,
    z: jint,
    origin: f64,
    range: jint,
) {
    let Some(mut values) = crate::arrays::read_int(env, data) else {
        return;
    };
    shade(&mut values, row, z, origin, range);
    crate::arrays::write_int(env, data, &values);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn engine_starts_once_and_fades() {
        let mut state = [0.; ENGINE_SIZE];
        assert_eq!(engine(&mut state, false, true, false, 0., 0., 0.), 0);
        assert_eq!(engine(&mut state, true, true, false, 1., 0.47, -0.47), 2);
        for _ in 0..60 {
            assert_eq!(engine(&mut state, true, true, false, 1., 0.862, -0.862), 1);
        }
        assert_eq!(state[5], 4.);
        assert!(state[11] > 0.44);
        let pitch = state[10];
        for t in 0..200 {
            let velocity = crate::drive::TOP_SPEED * if t % 2 == 0 { 0.98 } else { 1.02 };
            engine(&mut state, true, true, false, 1., velocity, velocity);
            assert!((state[10] - pitch).abs() < 0.005);
        }
        for _ in 0..30 {
            engine(&mut state, false, true, false, 0., 0., 0.);
        }
        assert_eq!(&state[7..], &[0.; 6]);
        assert_eq!(cue(17.15, false, false), [1., 0., 0.86, 0.66]);
        assert_eq!(cue(54., true, false)[1], 0.5);
        for shot in [true, false] {
            let mut gain = 1.;
            let cutoff = if shot { 768 } else { 1152 };
            for d in 0..cutoff {
                let [delay, _, v, _] = cue(d as f64, shot, false);
                assert!(v <= gain && v > 0.);
                assert_eq!(delay, (d as f64 / 17.15).round() as f32);
                gain = v;
            }
            assert_eq!(cue(cutoff as f64, shot, false), [0.; 4]);
        }
    }

    #[test]
    fn lens_preserves_roll_and_optical_zoom() {
        let q = std::f32::consts::FRAC_1_SQRT_2;
        let [yaw, pitch, roll, fov] = lens([0., 0., q, q], 1.);
        assert!(yaw.abs() < 1e-4 && pitch.abs() < 1e-4);
        assert!((roll - 90.0).abs() < 1e-4);
        assert!((fov.to_degrees() - 70.0).abs() < 1e-4);
        let vertical = lens([q, 0., 0., q], 4.);
        assert!((vertical[1] - 90.0).abs() < 1e-4);
        assert!(vertical[3] < fov && vertical[2].is_finite());
    }

    #[test]
    fn cursor_is_clamped_and_independent_of_zoom() {
        let state = route_look([0.; 4], 4., -3., 2., false);
        assert_eq!(state, [1.5, 2., 0., 0.]);
        assert_eq!(
            route_look(state, -90., 90., 8., true),
            [1.5, 2., -0.97, 0.93]
        );
    }

    #[test]
    fn radar_filters_and_tie_breaks_by_contact_number() {
        let contacts = [
            10., 0., 0., -0.5, 0., 0., 4., 0., 0., 0., 0., 10., 0., 0., 0., 3., 0., 1., -10., 0.,
            0., 0.5, 0., 0., 1., 0., 0.,
        ];
        let rows = radar(&contacts, [0.; 3], 1, 5, true);
        assert_eq!(rows.len(), 2);
        assert_eq!(rows[0], [1., 270., 10., 0., 10., 9., 0., 0., 2.]);
        assert_eq!(rows[1][1], 90.);
        let allies = radar(&contacts, [0.; 3], 2, 5, false);
        assert_eq!(allies.len(), 1);
        assert_eq!(allies[0][5], 0.);
    }

    #[test]
    fn quad_winding_and_degenerate_fallback() {
        let mut mesh = [0.0; 40];
        mesh[5] = 1.0;
        mesh[11] = 1.0;
        assert_eq!(normals(&mesh), [0.0, 0.0, 1.0, 0.0, 1.0, 0.0]);
    }

    #[test]
    fn belt_phase_wraps_in_both_directions() {
        let path = [10.0, 0.0, 10.0, 21.0, 31.0, 21.0, 31.0, 0.0];
        let at_rest = belt(&path, 0, 0, 0.0, 0.0);
        assert_eq!(&at_rest[3..5], &[10.0, 0.0]);
        assert_eq!(&at_rest[66..68], &[10.0, 21.0]);
        for travel in [SHOE_PITCH, -SHOE_PITCH] {
            let frame = belt(&path, 0, 0, 0.0, travel);
            assert_eq!(frame[3..], at_rest[3..]);
        }
        let reverse = belt(&path, 0, 0, 0.0, -SHOE_PITCH * 0.25);
        assert!((reverse[4] - 0.75).abs() <= f32::EPSILON);
    }

    #[test]
    fn sling_pins_do_not_drift() {
        let mut rest = [0.0; POSITIONS];
        for i in 0..=LINKS {
            rest[3 * i] = i as f32 * 0.035;
            rest[3 * i + 1] = -0.1;
        }
        let mut state = [0.0; POSITIONS * 2];
        state[..POSITIONS].copy_from_slice(&rest);
        state[POSITIONS..].copy_from_slice(&rest);
        for _ in 0..25 {
            advance_sling(&mut state, &rest, [0.05, 0.15, 0.0], [0.0, 0.0, 0.0, 1.0]);
        }
        assert_eq!(point(&state, 0), point(&rest, 0));
        assert_eq!(point(&state, 3 * LINKS), point(&rest, 3 * LINKS));
        for i in 1..LINKS {
            assert!(state[3 * i + 1] <= -0.075);
        }
        assert!(state.iter().all(|n| n.is_finite()));
    }
}
