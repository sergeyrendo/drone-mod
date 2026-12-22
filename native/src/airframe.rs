//! Build a whole collision snapshot in Blockbench coordinates. One fixed-size
//! transfer array is shared by all parts of a frame, with no native heap objects.
use crate::arrays::{read_float, write, write_float};
use crate::common::slot_type;
use jni_sys::*;

const MAVIC: i32 = 1;
pub(crate) const MAVIC_DAMAGED_THRUST: f64 = 0.52;

// Equivalent radius for a chipped pair at fixed RPM (T ~ n² D⁴).
fn damaged_radius() -> f64 {
    MAVIC_DAMAGED_THRUST.sqrt().sqrt()
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeCore_damagedRadius(_: *mut JNIEnv, _: jclass) -> jfloat {
    damaged_radius() as f32
}

const HORNET: i32 = 2;
const SWIFT: i32 = 3;
const LANCET: i32 = 4;
const BULAVA: i32 = 5;
pub(crate) const STRIDE: usize = 24;
pub(crate) const MAX_PARTS: usize = 45; // Fully loaded Mavic: 22 body parts + 23 rack parts.
pub(crate) const SOCKET: f64 = Part::Socket as u8 as f64;
type Parts = [f64; STRIDE * MAX_PARTS];
type V = [f64; 3];
type Q = [f64; 4];

// Keep in sync with Airframe.PARTS. These are local geometry tags, not registry IDs.
#[derive(Clone, Copy)]
enum Part {
    Body,
    Arm,
    Motor,
    Blade,
    Leg,
    Camera,
    Pod,
    Rack,
    Socket,
}
use Part::*;

type Rotor = [f32; 5]; // x, y, z, direction, rest angle
const SWIFT_ROTORS: [Rotor; 4] = [
    [-10.36, 1.2, 8.36, 1., 69.],
    [10.36, 1.2, 8.36, -1., -69.],
    [-10.36, 1.2, -8.36, -1., 111.],
    [10.36, 1.2, -8.36, 1., -111.],
];
const MAVIC_ROTORS: [Rotor; 4] = [
    [-14.02, 6.51, 12.793, 1., 32.],
    [14.02, 6.51, 12.793, -1., -32.],
    [-12.88, 3.95, -14.15, -1., -47.],
    [12.88, 3.95, -14.15, 1., 47.],
];
const KVN_ROTORS: [Rotor; 4] = [
    [-29.4, 29.8, -28.05, 1., -176.2],
    [-29.4, 29.8, 28.05, -1., 141.2],
    [29.4, 29.8, -28.05, -1., 133.2],
    [29.4, 29.8, 28.05, 1., 94.8],
];

fn basis([x, y, z, w]: Q) -> [V; 3] {
    let squared = x * x + y * y + z * z + w * w;
    if squared < 1e-12 || !squared.is_finite() {
        return [[1., 0., 0.], [0., 1., 0.], [0., 0., 1.]];
    }
    let s = 2. / squared;
    [
        [
            1. - s * (y * y + z * z),
            s * (x * y + z * w),
            s * (x * z - y * w),
        ],
        [
            s * (x * y - z * w),
            1. - s * (x * x + z * z),
            s * (y * z + x * w),
        ],
        [
            s * (x * z + y * w),
            s * (y * z - x * w),
            1. - s * (x * x + y * y),
        ],
    ]
}

enum Rotation {
    Fixed,
    X(f32),
    Y(f32),
    Z(f32),
}

impl Rotation {
    fn apply(self, q: Q) -> Q {
        let [x, y, z, w] = q;
        let (angle, product) = match self {
            Self::Fixed => return q,
            Self::X(a) => (a, [w, z, -y, -x]),
            Self::Y(a) => (a, [-z, w, x, -y]),
            Self::Z(a) => (a, [y, -x, w, -z]),
        };
        // JOML reconstructs cosine from the rounded single-precision sine.
        // Preserve that rounding near half turns so blades match the renderer.
        let (s, c) = (angle as f64 / 2.).sin_cos();
        let s = s as f32;
        let c = (1. - s * s).sqrt().copysign(c as f32);
        std::array::from_fn(|i| (c * q[i] as f32 + s * product[i] as f32) as f64)
    }
}

struct Frame<'a> {
    out: &'a mut Parts,
    count: usize,
    origin: f64,
    unit: f64,
    attitude: Q,
    axes: [V; 3],
    spin: [f32; 4],
    broken: i32,
}

impl<'a> Frame<'a> {
    fn new(
        out: &'a mut Parts,
        model: i32,
        attitude: Q,
        scale: f32,
        spin: [f32; 4],
        broken: i32,
    ) -> Self {
        let (origin, unit) = match model {
            MAVIC => (4.9, 1. / 40.),
            HORNET => (6.02, 1. / 16.),
            LANCET | BULAVA => (6., 1. / 16.),
            SWIFT => (0., 1. / 24.),
            _ => (16., scale as f64 / 32.),
        };
        Self {
            out,
            count: 0,
            origin,
            unit,
            attitude,
            axes: basis(attitude),
            spin,
            broken,
        }
    }

    fn add(&mut self, part: Part, index: usize, center: V, size: V) {
        self.oriented(part, index, center, size, Rotation::Fixed);
    }

    fn oriented(&mut self, part: Part, index: usize, mut center: V, size: V, rotation: Rotation) {
        let offset = self.count * STRIDE;
        let dst = &mut self.out[offset..offset + STRIDE];
        self.count += 1;
        center[1] -= self.origin;
        let q = rotation.apply(self.attitude);
        let axes = basis(q);
        let half = size.map(|n| n * self.unit / 2.);
        dst[0] = part as u8 as f64;
        dst[1] = index as f64;
        dst[5..9].copy_from_slice(&q);
        dst[9..12].copy_from_slice(&half);
        for i in 0..3 {
            let delta = self.axes[0][i] * center[0]
                + self.axes[1][i] * center[1]
                + self.axes[2][i] * center[2];
            dst[2 + i] = delta * self.unit + if i == 1 { self.origin * self.unit } else { 0. };
            dst[12 + i * 3..15 + i * 3].copy_from_slice(&axes[i]);
            dst[21 + i] = axes[0][i].abs() * half[0]
                + axes[1][i].abs() * half[1]
                + axes[2][i].abs() * half[2];
        }
    }

    #[expect(
        clippy::approx_constant,
        reason = "Preserve the model's 3.14-unit wingtip depth and 0.3927 rotor offset"
    )]
    fn hornet(&mut self) {
        // Split the taper so the tail and wing tips don't acquire a fuselage-sized box.
        self.add(Body, 0, [0., 6., 1.], [3.95, 3.75, 18.]);
        self.add(Body, 1, [0., 6., 13.], [3.35, 3.1, 6.]);
        self.add(Pod, 0, [0., 6.12, 18.], [2.45, 2.25, 4.6]);
        self.add(Camera, 0, [0., 6.43, 21.42], [1.8, 1.52, 2.36]);
        self.add(Body, 2, [0., 6., -11.5], [2.8, 2.6, 7.]);
        self.add(Body, 3, [0., 6., -17.], [1.65, 1.55, 4.3]);
        self.add(Rack, 0, [0., 8.66, 0.46], [6.34, 1.55, 8.41]);
        for (i, side) in [-1., 1.].into_iter().enumerate() {
            self.add(Arm, i, [side * 11.25, 7.35, 0.48], [19.5, 1.02, 4.04]);
            self.add(Arm, i, [side * 22.4, 7.35, 0.48], [2.95, 0.69, 3.14]);
        }
        self.add(Arm, 2, [0., 5.75, -17.38], [15.96, 0.53, 2.95]);
        self.oriented(
            Body,
            4,
            [0., 9., -18.],
            [0.72, 5.05, 2.8],
            Rotation::X(-0.4),
        );
        self.add(Motor, 0, [0., 6.02, -19.95], [1.46, 1.38, 1.68]);
        if self.broken & 1 == 0 {
            self.oriented(
                Blade,
                0,
                [0., 6.02, -20.45],
                [7.24, 0.57, 0.2],
                Rotation::Z(self.spin[0] + 0.3927),
            );
        }
    }

    // Mirror one tapered wing segment into all four quadrants. The endpoints
    // are measured from the shaft in the mesh, with the chord along local Z.
    fn panels(&mut self, first: usize, root: [f64; 2], tip: [f64; 2], z: [f64; 2], thickness: f64) {
        let dx = tip[0] - root[0];
        let dy = tip[1] - root[1];
        let angle = dy.atan2(dx);
        let size = [dx.hypot(dy), thickness, z[1] - z[0]];
        for i in 0..4 {
            let sx = if i & 2 == 0 { 1. } else { -1. };
            let sy = if i & 1 == 0 { 1. } else { -1. };
            let center = [
                sx * (root[0] + tip[0]) / 2.,
                self.origin + sy * (root[1] + tip[1]) / 2.,
                (z[0] + z[1]) / 2.,
            ];
            self.oriented(
                Arm,
                first + i,
                center,
                size,
                Rotation::Z((sx * sy * angle) as f32),
            );
        }
    }

    fn pusher(&mut self, z: f64, diameter: f64, blades: usize, rest_deg: f32, size: V) {
        self.add(
            Motor,
            0,
            [0., self.origin, z + 0.47],
            [diameter, diameter, 1.96],
        );
        if self.broken & 1 != 0 {
            return;
        }
        for i in 0..blades {
            let angle = rest_deg.to_radians()
                + self.spin[0]
                + i as f32 * std::f32::consts::TAU / blades as f32;
            let (s, c) = (angle as f64).sin_cos();
            let center = [c * size[0] / 2., self.origin + s * size[0] / 2., z];
            self.oriented(Blade, 0, center, size, Rotation::Z(angle));
        }
    }

    fn lancet(&mut self) {
        self.add(Body, 0, [0., 6., -1.5], [3.92, 3.86, 23.]);
        self.add(Body, 1, [0., 6., -14.75], [3.6, 3.54, 3.5]);
        self.add(Body, 2, [0., 6., -19.], [2.6, 2.56, 5.]);
        self.add(Pod, 0, [0., 6., 13.], [3.64, 3.56, 6.]);
        self.add(Camera, 0, [0., 6., 17.79], [3.24, 3.1, 3.58]);
        self.panels(0, [1.5, 1.53], [8.35, 5.8], [-0.5, 6.15], 0.66);
        self.panels(0, [8.35, 5.8], [13.55, 9.05], [-0.2, 5.65], 0.5);
        self.panels(4, [1.5, 1.45], [8.75, 6.33], [-16.15, -11.1], 0.59);
        self.panels(4, [8.75, 6.33], [12.18, 8.65], [-16., -11.9], 0.46);
        self.pusher(-22.915, 2.03, 2, -34., [4.57, 0.91, 0.26]);
    }

    fn bulava(&mut self) {
        self.add(Body, 0, [0., 6., -1.], [4.1, 3.88, 18.]);
        self.add(Body, 1, [0., 6., -12.], [3.44, 3.29, 4.]);
        self.add(Body, 2, [0., 6., -16.42], [2.34, 2.25, 4.84]);
        self.add(Pod, 0, [0., 6., 11.9], [3.71, 3.45, 7.8]);
        self.add(Camera, 0, [0., 5.87, 17.37], [3.45, 3.25, 3.15]);
        self.panels(0, [1.5, 1.31], [10., 6.03], [-2.9, 2.1], 0.65);
        self.panels(0, [10., 6.03], [18.43, 10.71], [-2.58, 1.3], 0.46);
        self.panels(4, [1., 1.11], [4.59, 4.35], [-16.73, -13.27], 0.62);
        self.panels(4, [4.59, 4.35], [7.56, 7.03], [-16.62, -14.11], 0.43);
        self.pusher(-20.265, 1.87, 3, 40., [3.98, 0.76, 0.21]);
    }

    fn mavic(&mut self, layout: i32, sockets: &[f32; 10]) {
        self.add(Body, 0, [0., 5., -1.], [7.6, 6., 16.]);
        self.add(Camera, 0, [0., 3.9, 9.], [4., 4., 4.]);
        for (i, r) in MAVIC_ROTORS.into_iter().enumerate() {
            let [x, y, z, _, _] = r.map(f64::from);
            self.arm(3.2 * x.signum(), 6. * z.signum(), r, 1.85, 2.45);
            self.add(Leg, 0, [x, (y - 1.) / 2., z], [1.7, y - 1., 1.9]);
            self.rotor(i, r, 2, [1.95, 0.84, 10.8]);
        }
        if layout < 0 {
            return;
        }
        // The promo mesh is shifted up 6.93 model units relative to the standard frame.
        self.add(Rack, 0, [0., 7.54 - 6.93, 0.], [3.7, 1.9, 1.3]);
        for i in 0..5 {
            let center = [
                sockets[2 * i] as f64,
                sockets[2 * i + 1] as f64 - 6.93,
                0.43,
            ];
            self.add(Socket, i, center, [2.38, 2.38, 0.92]);
            let depth = match slot_type(layout, i as i32) {
                0 => continue,
                2 => 7.,
                3 => 4.6,
                _ => 6.3,
            };
            self.add(Pod, i, center, [2.1, 2.1, depth]);
        }
        for i in 0..12 {
            let a = i as f64 * std::f64::consts::PI / 6.;
            self.oriented(
                Rack,
                i,
                [3.93 * a.sin(), 3.12 - 6.93 + 3.93 * a.cos(), 0.],
                [2.2, 0.62, 1.25],
                Rotation::Z(-a as f32),
            );
        }
    }

    fn swift(&mut self, battery: bool, mount: [f32; 5]) {
        self.add(Body, 0, [0., 0.1, 0.], [3.7, 2.48, 11.2]);
        self.add(Camera, 0, [0., 0.1, 5.85], [1.4, 1.4, 0.66]);
        self.oriented(
            Body,
            1,
            [0., 4.77, -6.68],
            [0.52, 8.15, 0.52],
            Rotation::X(-0.39),
        );
        self.add(Body, 2, [0., 8.53, -8.22], [1.4, 1.3, 1.4]);
        if battery {
            self.add(Body, 3, [0., 3.36, 0.1], [3.3, 4.05, 8.69]);
        }
        for side in [-1., 1.] {
            self.add(Arm, 0, [side * 9.04, -0.63, 0.], [0.74, 0.53, 15.56]);
        }
        for (i, r) in SWIFT_ROTORS.into_iter().enumerate() {
            let [x, _, z, _, _] = r.map(f64::from);
            self.oriented(
                Arm,
                i,
                [x.signum() * 5.55, -0.52, z.signum() * 5.02],
                [1.5, 0.92, 11.71],
                Rotation::Y((x.signum() * z.signum() * 0.963) as f32),
            );
            self.add(Motor, i, [x, -0.08, z], [1.94, 2.24, 1.94]);
            self.blades(i, r, 3, [1.45, 0.55, 7.64]);
        }
        let [height, back, front, diameter, loops] = mount.map(f64::from);
        if height == 0. {
            return;
        }
        let y = -height + diameter / 2. + 0.15;
        self.add(
            Pod,
            0,
            [0., y, (back + front) / 2.],
            [diameter, diameter, front - back],
        );
        for z in [-1.9, 1.9] {
            self.add(
                Rack,
                0,
                [0., -height / 2. - 0.4, z],
                [diameter + 0.4, height - 0.8, 0.76],
            );
        }
        if loops > 0. {
            let center = [0., y, (front + loops) / 2.];
            self.add(Pod, 0, center, [4.67, 0.5, loops - front]);
            self.add(Pod, 0, center, [0.5, 3.4, loops - front]);
        } else {
            for side in [-1., 1.] {
                self.oriented(
                    Pod,
                    0,
                    [side * 2.33, -1.98, 8.6],
                    [0.64, 0.6, 7.8],
                    Rotation::Y((-side * 0.32) as f32),
                );
            }
        }
    }

    fn kvn(&mut self) {
        self.add(Body, 0, [0., 21., 0.], [17., 4., 51.]);
        self.add(Body, 1, [0., 28., -4.], [17.4, 12., 24.]);
        self.add(Body, 2, [0., 10.6, -12.], [18.3, 18.4, 42.]);
        self.add(Pod, 0, [0., 11.3, 28.], [12.6, 12.6, 38.]);
        self.add(Pod, 1, [6.6, 15.1, 50.], [1., 1., 16.]);
        for side in [-1., 1.] {
            self.add(Arm, 0, [29.4 * side, 21.8, 0.], [3., 1.5, 57.]);
            self.add(Arm, 1, [0., 21.8, 28.05 * side], [59., 1.5, 3.]);
        }
        for (i, r) in KVN_ROTORS.into_iter().enumerate() {
            let sx = r[0].signum() as f64;
            let sz = r[2].signum() as f64;
            self.arm(4. * sx, 4. * sz, r, 4.2, 2.);
            self.add(Leg, 0, [19. * sx, 10.5, 16. * sz], [4.8, 21., 2.4]);
            self.rotor(i, r, 3, [3.7, 1.2, 16.3]);
        }
    }

    fn arm(&mut self, x: f64, z: f64, rotor: Rotor, width: f64, height: f64) {
        let [rx, ry, rz, _, _] = rotor.map(f64::from);
        let y = if ry >= 10. {
            21.7
        } else if z > 0. {
            5.25
        } else {
            2.9
        };
        let (dx, dz) = (rx - x, rz - z);
        self.oriented(
            Arm,
            0,
            [(x + rx) / 2., y, (z + rz) / 2.],
            [width, height, dx.hypot(dz)],
            Rotation::Y(dx.atan2(dz) as f32),
        );
    }

    fn rotor(&mut self, index: usize, rotor: Rotor, blades: usize, size: V) {
        let [x, y, z, _, _] = rotor.map(f64::from);
        let height = if blades == 2 { 2.5 } else { 8. };
        self.add(
            Motor,
            index,
            [x, y - height / 2., z],
            [height * 0.9, height + 0.7, height * 0.9],
        );
        self.blades(index, rotor, blades, size);
    }

    fn blades(&mut self, index: usize, rotor: Rotor, blades: usize, mut size: V) {
        let [x, y, z, _, _] = rotor.map(f64::from);
        if self.broken & (1 << index) != 0 {
            // Only Mavic uses a two-bladed vertical rotor. One damaged
            // assembly can still turn and collide at a reduced radius.
            if blades != 2 || self.broken.count_ones() != 1 {
                return;
            }
            size[0] *= damaged_radius();
            size[2] *= damaged_radius();
        }
        for i in 0..blades {
            let angle = rotor[4].to_radians()
                + rotor[3] * self.spin[index]
                + i as f32 * std::f32::consts::TAU / blades as f32;
            let (s, c) = (angle as f64).sin_cos();
            self.oriented(
                Blade,
                index,
                [x + s * size[2] / 2., y, z + c * size[2] / 2.],
                size,
                Rotation::Y(angle),
            );
        }
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_rotors(
    env: *mut JNIEnv,
    _: jclass,
    model: jint,
    output: jfloatArray,
) {
    let rotors = match model {
        MAVIC => MAVIC_ROTORS,
        SWIFT => SWIFT_ROTORS,
        _ => KVN_ROTORS,
    };
    let data: [f32; 20] = std::array::from_fn(|i| rotors[i / 5][i % 5]);
    write_float(env, output, &data);
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_airframe(
    env: *mut JNIEnv,
    _: jclass,
    model: jint,
    layout: jint,
    broken: jint,
    spin0: jfloat,
    spin1: jfloat,
    spin2: jfloat,
    spin3: jfloat,
    scale: jfloat,
    x: jfloat,
    y: jfloat,
    z: jfloat,
    w: jfloat,
    mounts: jfloatArray,
    output: jdoubleArray,
) -> jint {
    let mut parts = [0.; MAX_PARTS * STRIDE];
    let mut frame = Frame::new(
        &mut parts,
        model,
        [x, y, z, w].map(f64::from),
        scale,
        [spin0, spin1, spin2, spin3],
        broken,
    );
    match model {
        MAVIC => {
            let Some(sockets) = read_float(env, mounts) else {
                return 0;
            };
            frame.mavic(layout, &sockets);
        }
        HORNET => frame.hornet(),
        LANCET => frame.lancet(),
        BULAVA => frame.bulava(),
        SWIFT => {
            let Some(mount) = read_float(env, mounts) else {
                return 0;
            };
            frame.swift(layout != 0, mount);
        }
        _ => frame.kvn(),
    }
    let count = frame.count;
    write(env, output, &parts);
    count as i32
}

#[cfg(test)]
mod tests {
    use super::*;
    const IDENTITY: Q = [0., 0., 0., 1.];

    #[test]
    fn loaded_rack_fits_buffer_and_preserves_socket_indices() {
        let mut data = [0.; MAX_PARTS * STRIDE];
        let mut frame = Frame::new(&mut data, MAVIC, IDENTITY, 1., [0.; 4], 0);
        frame.mavic(1023, &[0.; 10]);
        assert_eq!(frame.count, MAX_PARTS);
        for i in 0..5 {
            let k = (23 + 2 * i) * STRIDE;
            assert_eq!(data[k], Socket as u8 as f64);
            assert_eq!(data[k + 1], i as f64);
            assert_eq!(data[k + STRIDE], Pod as u8 as f64);
        }
        assert!(data.iter().all(|n| n.is_finite()));
    }

    #[test]
    fn swift_parts_follow_equipment_and_blade_damage() {
        let mut data = [0.; MAX_PARTS * STRIDE];
        let mut frame = Frame::new(&mut data, SWIFT, IDENTITY, 1., [0.; 4], 0);
        frame.swift(false, [0.; 5]);
        let empty = frame.count;
        assert!(data[..empty * STRIDE]
            .chunks(STRIDE)
            .all(|p| p[0] != Pod as u8 as f64));
        let mut frame = Frame::new(&mut data, SWIFT, IDENTITY, 1., [0.; 4], 1);
        frame.swift(true, [5.098, -6.13, 10.5, 3.57, 18.62]);
        assert_eq!(frame.count, empty + 6 - 3);
        let count = frame.count;
        let bottom = data[..count * STRIDE]
            .chunks(STRIDE)
            .map(|p| p[3] - p[22])
            .fold(f64::INFINITY, f64::min);
        assert!((bottom + 5.098 / 24.).abs() < 1e-6);
    }

    #[test]
    fn broken_rotors_remove_only_blades() {
        for mask in 0_i32..16 {
            let mut data = [0.; MAX_PARTS * STRIDE];
            let mut frame = Frame::new(&mut data, 0, IDENTITY, 2. / 3., [1.; 4], mask);
            frame.kvn();
            assert_eq!(frame.count, 33 - mask.count_ones() as usize * 3);
            let mut frame = Frame::new(&mut data, MAVIC, IDENTITY, 1., [1.; 4], mask);
            frame.mavic(-1, &[0.; 10]);
            let missing = if mask.count_ones() == 1 {
                0
            } else {
                mask.count_ones() as usize
            };
            assert_eq!(frame.count, 22 - missing * 2);
            let mut frame = Frame::new(&mut data, HORNET, IDENTITY, 1., [1.; 4], mask);
            frame.hornet();
            assert_eq!(frame.count, 15 - (mask & 1) as usize);
        }
    }

    #[test]
    fn crossed_wings_match_mesh_and_leave_the_middle_open() {
        // Mesh extents in Blockbench units relative to the propeller shaft.
        for (model, span, height, tail, nose, blades) in [
            (LANCET, 13.674, 9.228, -23.421, 19.585, 2),
            (BULAVA, 18.521, 10.808, -20.771, 18.947, 3),
        ] {
            for broken in [0, 1] {
                let mut data = [0.; MAX_PARTS * STRIDE];
                let mut frame = Frame::new(&mut data, model, IDENTITY, 1., [0.7; 4], broken);
                if model == LANCET {
                    frame.lancet();
                } else {
                    frame.bulava();
                }
                let count = frame.count;
                let parts = data[..count * STRIDE].chunks_exact(STRIDE);
                let matching = |tag: Part| parts.clone().filter(move |p| p[0] == tag as u8 as f64);
                assert_eq!(
                    matching(Blade).count(),
                    if broken == 0 { blades } else { 0 }
                );
                assert_eq!(matching(Motor).count(), 1);
                assert!(matching(Arm).all(|p| (p[3] - 6. / 16.).abs() > p[22]));
                for (i, (min, max)) in [(-span, span), (6. - height, 6. + height), (tail, nose)]
                    .into_iter()
                    .enumerate()
                {
                    let lo = parts
                        .clone()
                        .map(|p| p[2 + i] - p[21 + i])
                        .fold(f64::INFINITY, f64::min);
                    let hi = parts
                        .clone()
                        .map(|p| p[2 + i] + p[21 + i])
                        .fold(f64::NEG_INFINITY, f64::max);
                    assert!((lo * 16. - min).abs() < 0.15 && (hi * 16. - max).abs() < 0.15);
                }
            }
        }
    }

    #[test]
    fn mavic_partial_failure_keeps_a_shorter_independent_blade() {
        let mut data = [0.; MAX_PARTS * STRIDE];
        let mut frame = Frame::new(&mut data, MAVIC, IDENTITY, 1., [0., 0.7, 0., 0.], 2);
        frame.mavic(-1, &[0.; 10]);
        let mut blades = data
            .chunks_exact(STRIDE)
            .filter(|p| p[0] == Blade as u8 as f64);
        let intact = blades.next().unwrap();
        let chipped = blades.nth(1).unwrap();
        assert_eq!(chipped[1], 1.);
        assert!((chipped[11] / intact[11] - damaged_radius()).abs() < 1e-8);
        let angle = MAVIC_ROTORS[1][4].to_radians() - 0.7;
        assert!((chipped[18] - angle.sin() as f64).abs() < 1e-6);
    }

    #[test]
    fn yaw_rotates_body_and_broad_bounds() {
        let mut data = [0.; MAX_PARTS * STRIDE];
        let mut frame = Frame::new(&mut data, HORNET, [0., 1., 0., 1.], 1., [0.; 4], 0);
        frame.hornet();
        assert_eq!(&data[2..5], &[1. / 16., 6. / 16., 0.]);
        assert_eq!(&data[21..24], &[18. / 32., 3.75 / 32., 3.95 / 32.]);
    }
}
