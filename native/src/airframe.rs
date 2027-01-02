//! Build a whole collision snapshot in Blockbench coordinates. One fixed-size
//! transfer array is shared by all parts of a frame, with no native heap objects.
use crate::arrays::{read_float, write, write_float};
use crate::common::slot_type;
use crate::taper::{self, Taper};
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

pub(crate) const HORNET: i32 = 2;
const SWIFT: i32 = 3;
const LANCET: i32 = 4;
const BULAVA: i32 = 5;
// Geometry IDs only. The flight model IDs are independent.
pub(crate) const DARTS: i32 = 6;
pub(crate) const DARTS_TWIN: i32 = 7;
pub(crate) const MOLNIYA: i32 = 8;
pub(crate) const GERAN_2: i32 = 9;
pub(crate) const GERAN_4: i32 = 10;
include!("wing_parts.rs");
// Tag, index, centre, quaternion and the packed box, then the planes of a taper.
const BOX: usize = 24;
pub(crate) const STRIDE: usize = BOX + taper::PLANES;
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
    Aileron, // Internal only, emitted as the corresponding Arm after posing.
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
            LANCET..=GERAN_4 => (6., 1. / 16.),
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
        dst[BOX..].fill(0.);
    }

    /// Cut the last part down to a wedge inside its box.
    fn cut(&mut self, shape: &Taper) {
        let dst = &mut self.out[(self.count - 1) * STRIDE..][..STRIDE];
        let planes = taper::planes(shape, dst[9 + shape.0], self.unit);
        dst[BOX..].copy_from_slice(&planes);
        let corners = taper::corners(&planes);
        for i in 0..3 {
            let reach = |p: &V| {
                (0..3)
                    .map(|j| dst[12 + 3 * j + i] * p[j])
                    .sum::<f64>()
                    .abs()
            };
            dst[21 + i] = corners.iter().map(reach).fold(0., f64::max);
        }
    }

    fn aileron(&mut self, index: usize, mut center: V, size: V, pitch: f32, height: f32) {
        // Same pivot and handedness as the client mesh, before world attitude.
        let angle = pitch - self.spin[1] * center[0].signum() as f32;
        let (s, c) = (angle as f64).sin_cos();
        let y = center[1] - self.origin - height as f64;
        let z = center[2] - self.spin[3] as f64;
        center[1] += (c - 1.) * y - s * z;
        center[2] += s * y + (c - 1.) * z;
        self.oriented(Arm, index, center, size, Rotation::X(angle));
    }

    fn imported_wing(&mut self, model: i32, layout: i32) {
        let parts = match model {
            DARTS => DARTS_PARTS,
            DARTS_TWIN => DARTS_TWIN_PARTS,
            MOLNIYA => MOLNIYA_1_LITE_PARTS,
            GERAN_2 => GERAN_2_PARTS,
            GERAN_4 => GERAN_4_PARTS,
            _ => unreachable!(),
        };
        let fittings = match model {
            GERAN_2 => GERAN_2_MOUNT_PARTS,
            GERAN_4 => GERAN_4_MOUNT_PARTS,
            _ => &[],
        };
        let mount = match layout {
            1 => fittings, // on the launcher, including the rest
            2 if !fittings.is_empty() => &fittings[..1], // only the pod travels with the aircraft
            _ => &[],
        };
        for &(part, index, mut center, size, shape) in parts.iter().chain(mount) {
            center[1] += self.origin;
            if let Aileron = part {
                // Both Geran meshes pivot at .006 blocks above the model origin.
                let (pitch, height) = match model {
                    GERAN_2 | GERAN_4 => (self.spin[2], 0.096),
                    _ => (0., self.spin[2]),
                };
                self.aileron(index, center, size, pitch, height);
            } else if let Blade = part {
                // The existing flight preset has one shared motor channel.
                // Each blade pair rotates about its own mesh centre.
                if self.broken & 1 == 0 {
                    let angle = if index == 0 {
                        self.spin[0]
                    } else {
                        -self.spin[0]
                    };
                    self.oriented(Blade, 0, center, size, Rotation::Z(angle));
                }
            } else {
                self.add(part, index, center, size);
            }
            if let Some(shape) = shape {
                self.cut(&shape);
            }
        }
    }

    fn hornet(&mut self) {
        // Split the taper so the tail and wing tips don't acquire a fuselage-sized box.
        self.add(Body, 0, [0., 6.06, 1.], [4.22, 3.9, 18.]);
        self.add(Body, 1, [0., 6.06, 11.5], [3.86, 3.72, 3.]);
        self.add(Body, 1, [0., 6.16, 14.5], [3.42, 3.38, 3.]);
        self.add(Pod, 0, [0., 6.12, 17.], [2.92, 2.72, 2.]);
        self.add(Pod, 0, [0., 6.15, 19.15], [2.45, 2.54, 2.3]);
        self.add(Camera, 0, [0., 6.43, 21.42], [1.8, 1.92, 2.36]);
        self.add(Body, 2, [0., 6.13, -9.1], [3.65, 3.62, 2.2]);
        self.add(Body, 2, [0., 6.11, -12.6], [3.4, 3.04, 4.8]);
        self.add(Body, 3, [0., 6.14, -16.25], [2.22, 2.22, 2.5]);
        self.add(Body, 3, [0., 6., -18.325], [1.65, 1.55, 1.65]);
        self.add(Body, 4, [0., 7.1, -18.4], [1.46, 0.8, 1.]);
        self.add(Rack, 0, [0., 8.66, 0.46], [6.34, 1.55, 8.45]);
        for (i, side) in [-1., 1.].into_iter().enumerate() {
            self.add(Arm, i, [side * 2.475, 7.345, 0.48], [2.25, 1.07, 4.13]);
            self.add(Arm, i, [side * 12.61, 7.425, 0.9175], [18.02, 0.87, 2.995]);
            self.add(
                Arm,
                i,
                [side * 5.96833, 7.425, -1.0225],
                [4.73667, 0.87, 0.885],
            );
            self.aileron(
                i,
                [side * 14.97833, 7.36, -1.0225],
                [13.28334, 0.71, 0.885],
                0.,
                self.spin[2],
            );
            self.add(Arm, i, [side * 22.78, 7.34, 0.45], [2.33, 0.68, 3.73]);
        }
        self.add(Arm, 2, [0., 5.75, -17.385], [15.96, 0.54, 2.97]);
        self.oriented(
            Body,
            4,
            [0., 8.789, -17.885],
            [0.54, 5.11, 2.75],
            Rotation::X(-std::f32::consts::FRAC_PI_8),
        );
        self.add(Motor, 0, [0., 6.02, -19.95], [1.46, 1.38, 1.68]);
        self.pusher_blades(-20.445, 2, 22.5, [3.615, 0.57, 0.2]);
    }

    // Root and tip of a panel in the wing's own axes: span, then the surface
    // normal and the chord as [low, high, back, front].
    // Mirror the taper about the shaft without filling the gaps in the X.
    fn panels(&mut self, first: usize, degrees: f32, span: [f64; 2], ends: [[f64; 4]; 2]) {
        let angle = degrees.to_radians();
        let (sin, cos) = f64::from(angle).sin_cos();
        let low: [f64; 4] = std::array::from_fn(|i| ends[0][i].min(ends[1][i]));
        let high: [f64; 4] = std::array::from_fn(|i| ends[0][i].max(ends[1][i]));
        let (lo, hi, back, front) = (low[0], high[1], low[2], high[3]);
        let (normal, chord) = ((lo + hi) / 2., (back + front) / 2.);
        let along = (span[0] + span[1]) / 2.;
        let x = cos * along - sin * normal;
        let y = sin * along + cos * normal;
        for i in 0..4 {
            let sx = if i & 2 == 0 { 1. } else { -1. };
            let sy = if i & 1 == 0 { 1. } else { -1. };
            self.oriented(
                Arm,
                first + i,
                [sx * x, self.origin + sy * y, chord],
                [span[1] - span[0], hi - lo, front - back],
                Rotation::Z((sx * sy) as f32 * angle),
            );
            let end = |[a, b, c, d]: [f64; 4]| {
                let (a, b) = (sy * (a - normal), sy * (b - normal));
                [a.min(b), a.max(b), c - chord, d - chord]
            };
            let [root, tip] = ends.map(end);
            self.cut(&(0, if sx > 0. { [root, tip] } else { [tip, root] }));
        }
    }

    fn pusher(&mut self, z: f64, diameter: f64, blades: usize, rest_deg: f32, size: V) {
        self.add(
            Motor,
            0,
            [0., self.origin, z + 0.47],
            [diameter, diameter, 1.96],
        );
        self.pusher_blades(z, blades, rest_deg, size);
    }

    fn pusher_blades(&mut self, z: f64, blades: usize, rest_deg: f32, size: V) {
        if self.broken & 1 != 0 {
            return;
        }
        let root = 0.25;
        let radius = (root + size[0]) / 2.;
        for i in 0..blades {
            let angle = rest_deg.to_radians()
                + self.spin[0]
                + i as f32 * std::f32::consts::TAU / blades as f32;
            let (s, c) = (angle as f64).sin_cos();
            let center = [c * radius, self.origin + s * radius, z];
            self.oriented(
                Blade,
                0,
                center,
                [size[0] - root, size[1], size[2]],
                Rotation::Z(angle),
            );
        }
    }

    fn lancet(&mut self) {
        self.add(Body, 0, [0., 6.04, -0.5], [4.11, 3.95, 25.]);
        self.add(Body, 1, [0., 6., -15.65], [3.6, 3.54, 5.3]);
        self.add(Body, 2, [0., 6., -19.9], [2.6, 2.56, 3.2]);
        self.add(Body, 3, [0., 8.12, -11.37], [1.85, 0.46, 1.78]);
        self.add(Body, 4, [0., 8.23, 2.83], [0.9, 0.5, 0.9]);
        self.add(Pod, 0, [0., 6., 14.], [3.73, 3.56, 4.]);
        self.add(Camera, 0, [0., 6., 17.79], [3.73, 3.31, 3.6]);
        self.panels(
            0,
            32.,
            [1.439, 16.326],
            [[0.003, 0.997, -0.833, 6.431], [0.259, 0.741, -0.121, 5.624]],
        );
        self.panels(
            4,
            34.,
            [1.18, 14.973],
            [
                [-0.10, 0.82, -16.166, -10.767],
                [0.13, 0.584, -16.017, -11.79],
            ],
        );
        self.pusher(-22.915, 2.03, 2, -35.47, [4.596, 0.996, 0.28]);
    }

    fn bulava(&mut self) {
        self.add(Body, 0, [0., 6.14, -1.], [4.29, 4.18, 18.]);
        self.add(Body, 1, [0., 6., -11.], [3.83, 3.64, 2.]);
        self.add(Body, 2, [0., 6., -13.55], [3.44, 3.29, 3.1]);
        self.add(Body, 3, [0., 6., -16.97], [2.34, 2.25, 3.74]);
        self.add(Body, 4, [0., 8.54, -5.58], [1.43, 0.73, 0.43]);
        self.add(Pod, 0, [0., 6., 11.9], [3.93, 3.69, 7.8]);
        self.add(Camera, 0, [0., 5.87, 17.37], [3.59, 3.25, 3.17]);
        self.panels(
            0,
            29.,
            [1.31, 21.354],
            [[-0.092, 0.84, -3.017, 2.487], [0.223, 0.616, -2.453, 1.066]],
        );
        self.panels(
            4,
            42.,
            [1.02, 10.378],
            [
                [-0.31, 0.59, -16.82, -12.8],
                [-0.068, 0.38, -16.61, -14.105],
            ],
        );
        self.pusher(-20.265, 1.87, 3, 39.32, [4., 0.75, 0.22]);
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
        DARTS..=GERAN_4 => frame.imported_wing(model, layout),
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
            // Two extra stationary roots and two independently posed trailing panels.
            assert_eq!(frame.count, 27 - 2 * (mask & 1) as usize);
        }
    }

    #[test]
    fn ailerons_turn_about_the_seam_in_opposite_directions() {
        for (model, y, z, n) in [
            (HORNET, 1.34, -0.581, 2),
            (DARTS, 2.096, 7.3998, 2),
            (DARTS_TWIN, 2.096, 6.9117, 2),
            (MOLNIYA, -0.0096, 0.19626, 2),
            (GERAN_2, 0.096, -30.2696, 2),
            (GERAN_4, 0.096, -24.285, 4),
        ] {
            let pose = |angle, pitch| {
                let mut data = [0.; MAX_PARTS * STRIDE];
                let third = if matches!(model, GERAN_2 | GERAN_4) {
                    pitch
                } else {
                    y
                };
                let mut f = Frame::new(&mut data, model, IDENTITY, 1., [0., angle, third, z], 0);
                if model == HORNET {
                    f.hornet();
                } else {
                    f.imported_wing(model, 0);
                }
                (f.count, f.origin, data)
            };
            let (count, origin, rest) = pose(0., 0.);
            let (_, _, turn) = pose(0.4, 0.);
            let (_, _, lift) = pose(0., 0.3);
            let mut moving = 0;
            for i in (0..count * STRIDE).step_by(STRIDE) {
                if turn[i..i + STRIDE] == rest[i..i + STRIDE] {
                    continue;
                }
                assert_eq!(turn[i], Arm as u8 as f64);
                let radius = |p: &Parts| {
                    (p[i + 3] * 16. - origin - y as f64).hypot(p[i + 4] * 16. - z as f64)
                };
                assert!((radius(&turn) - radius(&rest)).abs() < 1e-6);
                assert!(turn[i + 2] * (turn[i + 3] - rest[i + 3]) < 0.);
                if matches!(model, GERAN_2 | GERAN_4) {
                    assert!(lift[i + 3] > rest[i + 3]);
                    assert!((radius(&lift) - radius(&rest)).abs() < 1e-6);
                }
                assert!((turn[i + 5].abs() - 0.2f64.sin()).abs() < 1e-6);
                moving += 1;
            }
            assert_eq!(moving, n);
        }
    }

    #[test]
    fn aircraft_boxes_cover_the_rendered_vertices() {
        macro_rules! mesh {
            ($name:literal) => {
                include_str!(concat!(
                    "../../src/main/resources/assets/kvn/models/hornet/",
                    $name,
                    ".obj"
                ))
            };
        }
        let mut missed = 0;
        for (model, obj) in [
            (HORNET, mesh!("airframe")),
            (HORNET, mesh!("propeller")),
            (LANCET, mesh!("lancet")),
            (BULAVA, mesh!("bulava")),
            (DARTS, mesh!("darts_white")),
            (DARTS, mesh!("darts_black")),
            (DARTS_TWIN, mesh!("darts_twin_white")),
            (DARTS_TWIN, mesh!("darts_twin_black")),
            (MOLNIYA, mesh!("molniya_1_lite")),
            (GERAN_2, mesh!("geran_2_white")),
            (GERAN_2, mesh!("geran_2_black")),
            (GERAN_4, mesh!("geran_4")),
        ] {
            let mut data = [0.; MAX_PARTS * STRIDE];
            let mut frame = Frame::new(&mut data, model, IDENTITY, 1., [0.; 4], 0);
            match model {
                HORNET => frame.hornet(),
                LANCET => frame.lancet(),
                BULAVA => frame.bulava(),
                _ => frame.imported_wing(model, 1),
            }
            let (count, origin) = (frame.count, frame.origin);
            let mut vertices = 0;
            for line in obj.lines().filter_map(|l| l.strip_prefix("v ")) {
                let mut fields = line.split_whitespace();
                let mut point: V =
                    std::array::from_fn(|_| fields.next().unwrap().parse::<f64>().unwrap() - 0.5);
                point[1] += origin / 16.;
                vertices += 1;
                let covered = data[..count * STRIDE].chunks_exact(STRIDE).any(|part| {
                    (0..3).all(|i| {
                        let local: f64 = (0..3)
                            .map(|j| (point[j] - part[2 + j]) * part[12 + 3 * i + j])
                            .sum();
                        local.abs() <= part[9 + i] + 0.01 / 16.
                    }) && part[BOX..].chunks_exact(4).all(|plane| {
                        let d: f64 = (0..3)
                            .map(|i| {
                                let local: f64 = (0..3)
                                    .map(|j| (point[j] - part[2 + j]) * part[12 + 3 * i + j])
                                    .sum();
                                local * plane[i]
                            })
                            .sum();
                        d <= plane[3] + 0.01 / 16.
                    })
                });
                if !covered {
                    missed += 1;
                    point[1] -= origin / 16.;
                    eprintln!(
                        "outside {model} {:?}",
                        point.map(|v| (v * 16000.).round() / 1000.)
                    );
                }
            }
            assert!(vertices > 0);
        }
        assert_eq!(missed, 0);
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
                // The bounds of a wedge are symmetric about its box. Measure the actual corners.
                let reach = |i: usize, sign: f64| {
                    parts
                        .clone()
                        .map(|p| {
                            if p[BOX..BOX + 3] == [0.; 3] {
                                return p[2 + i] + sign * p[21 + i];
                            }
                            taper::corners(&p[BOX..])
                                .iter()
                                .map(|c| {
                                    p[2 + i] + (0..3).map(|j| p[12 + 3 * j + i] * c[j]).sum::<f64>()
                                })
                                .fold(-sign * f64::INFINITY, |a, b| {
                                    if sign > 0. {
                                        a.max(b)
                                    } else {
                                        a.min(b)
                                    }
                                })
                        })
                        .fold(-sign * f64::INFINITY, |a, b| {
                            if sign > 0. {
                                a.max(b)
                            } else {
                                a.min(b)
                            }
                        })
                };
                for (i, (min, max)) in [(-span, span), (6. - height, 6. + height), (tail, nose)]
                    .into_iter()
                    .enumerate()
                {
                    let (lo, hi) = (reach(i, -1.), reach(i, 1.));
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
        assert_eq!(&data[2..5], &[1. / 16., 6.06 / 16., 0.]);
        assert_eq!(&data[21..24], &[18. / 32., 3.9 / 32., 4.22 / 32.]);
    }
}
