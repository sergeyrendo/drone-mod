//! Build a whole collision snapshot in Blockbench coordinates. One fixed-size
//! transfer array is shared by all parts of a frame, with no native heap objects.
use crate::arrays::{read_float, write, write_float};
use crate::common::slot_type;
use jni_sys::*;

const MAVIC: i32 = 1;
const HORNET: i32 = 2;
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
    spin: f32,
    broken: i32,
}

impl<'a> Frame<'a> {
    fn new(
        out: &'a mut Parts,
        model: i32,
        attitude: Q,
        scale: f32,
        spin: f32,
        broken: i32,
    ) -> Self {
        let (origin, unit) = match model {
            MAVIC => (4.9, 1. / 40.),
            HORNET => (6.02, 1. / 16.),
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
                Rotation::Z(self.spin + 0.3927),
            );
        }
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
        if self.broken & (1 << index) != 0 {
            return;
        }
        for i in 0..blades {
            let angle = rotor[4].to_radians()
                + rotor[3] * self.spin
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
    mavic: jboolean,
    output: jfloatArray,
) {
    let rotors = if mavic != JNI_FALSE {
        MAVIC_ROTORS
    } else {
        KVN_ROTORS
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
    spin: jfloat,
    scale: jfloat,
    x: jfloat,
    y: jfloat,
    z: jfloat,
    w: jfloat,
    sockets: jfloatArray,
    output: jdoubleArray,
) -> jint {
    let mut parts = [0.; MAX_PARTS * STRIDE];
    let mut frame = Frame::new(
        &mut parts,
        model,
        [x, y, z, w].map(f64::from),
        scale,
        spin,
        broken,
    );
    match model {
        MAVIC => {
            let Some(sockets) = read_float(env, sockets) else {
                return 0;
            };
            frame.mavic(layout, &sockets);
        }
        HORNET => frame.hornet(),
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
        let mut frame = Frame::new(&mut data, MAVIC, IDENTITY, 1., 0., 0);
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
    fn broken_rotors_remove_only_blades() {
        for mask in 0_i32..16 {
            let mut data = [0.; MAX_PARTS * STRIDE];
            let mut frame = Frame::new(&mut data, 0, IDENTITY, 2. / 3., 1., mask);
            frame.kvn();
            assert_eq!(frame.count, 33 - mask.count_ones() as usize * 3);
            let mut frame = Frame::new(&mut data, MAVIC, IDENTITY, 1., 1., mask);
            frame.mavic(-1, &[0.; 10]);
            assert_eq!(frame.count, 22 - mask.count_ones() as usize * 2);
            let mut frame = Frame::new(&mut data, HORNET, IDENTITY, 1., 1., mask);
            frame.hornet();
            assert_eq!(frame.count, 15 - (mask & 1) as usize);
        }
    }

    #[test]
    fn yaw_rotates_body_and_broad_bounds() {
        let mut data = [0.; MAX_PARTS * STRIDE];
        let mut frame = Frame::new(&mut data, HORNET, [0., 1., 0., 1.], 1., 0., 0);
        frame.hornet();
        assert_eq!(&data[2..5], &[1. / 16., 6. / 16., 0.]);
        assert_eq!(&data[21..24], &[18. / 32., 3.75 / 32., 3.95 / 32.]);
    }
}
