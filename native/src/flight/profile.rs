//! SI parameters for a flight-ready vehicle. Body axes X left, Y up, Z forward.
use glam::{DMat4, DVec3, DVec4};
use serde::Deserialize;
use std::sync::LazyLock;

pub const MAVIC: usize = 1;
pub const HORNET: usize = 2;
pub const SWIFT: usize = 3;

#[derive(Deserialize, Clone, Copy)]
#[serde(deny_unknown_fields)]
pub struct Wing {
    // When present the pilot selects speed in blocks per second, not motor power.
    pub speed_range: Option<[f64; 2]>,
    pub area: f64,
    pub span: f64,
    pub chord: f64,
    pub lift_slope: f64,
    pub cl0: f64,
    pub cd0: f64,
    pub induced: f64,
    pub stall_deg: f64,
}

#[derive(Deserialize, Clone, Copy)]
#[serde(deny_unknown_fields)]
pub struct Profile {
    pub mass_kg: f64,
    pub inertia: [f64; 3], // diagonal of I in principal axes, kg m²
    pub cda: [f64; 3],     // projected drag area, m²
    pub arm_xz: [f64; 2],
    pub diameter: f64,
    pub max_n: f64,
    pub max_rpm: f64,
    pub rise: f64,
    pub fall: f64, // first order time constants, seconds
    pub rotor_inertia: f64,
    pub reaction_arm: f64,
    pub rates_deg: [f64; 3],
    pub battery_wh: f64,
    pub efficiency: f64,
    pub pitch_speed: f64, // no-load axial inflow speed at full throttle, m/s
    pub wing: Option<Wing>,
}

pub static PROFILES: LazyLock<[Profile; 6]> = LazyLock::new(|| {
    [
        include_str!("profiles/kvn.json"),
        include_str!("profiles/mavic.json"),
        include_str!("profiles/hornet.json"),
        include_str!("profiles/swift.json"),
        include_str!("profiles/lancet.json"),
        include_str!("profiles/bulava.json"),
    ]
    .map(|s| serde_json::from_str(s).expect("Invalid built-in aircraft profile"))
});

pub struct Frame {
    pub model: usize,
    pub spec: Profile,
    pub mass: f64,
    pub inertia: DVec3,
    pub com: DVec3,
    pub arms: [DVec3; 4],
    pub mix: DMat4,
    pub drag: DVec3,
}
pub const SPIN: [f64; 4] = [1., -1., -1., 1.];

impl Frame {
    pub fn new(model: usize, payload: f64, layout: i32) -> Self {
        let spec = PROFILES[model];
        let mut mass = spec.mass_kg;
        let mut inertia = DVec3::from_array(spec.inertia);
        let mut com = DVec3::ZERO;
        let mut drag = DVec3::from_array(spec.cda);
        let mut load = |kg: f64, point: DVec3| {
            // Parallel axis theorem, dropping the small products of inertia.
            let delta = point - com;
            let reduced = mass * kg / (mass + kg);
            inertia += reduced * (DVec3::splat(delta.length_squared()) - delta * delta);
            mass += kg;
            com += delta * (kg / mass);
        };
        if model == SWIFT && payload > 0. {
            load(payload, DVec3::new(0., -0.09, 0.024));
            drag += DVec3::new(0.012, 0.008, 0.004);
        }
        if model == MAVIC && layout >= 0 {
            load(0.12, DVec3::new(0., -0.105, 0.));
            drag += DVec3::new(0.009, 0.006, 0.007);
            for (i, x) in [-0.015, -0.056, -0.020, 0.044, 0.047].iter().enumerate() {
                let slot = (layout >> (2 * i)) & 3;
                load(
                    [0., 0.07, 0.085, 0.095][slot as usize],
                    DVec3::new(*x, -0.123, 0.),
                );
            }
        }
        let [x, z] = spec.arm_xz;
        let arms = if model == 0 {
            [(-x, -z), (-x, z), (x, -z), (x, z)]
        } else {
            [(-x, z), (x, z), (-x, -z), (x, -z)]
        }
        .map(|(x, z)| DVec3::new(x, 0., z) - com);
        // F_y, (r x F)_x, reaction torque, (r x F)_z. Invert once per tick.
        let mix = if spec.wing.is_some() {
            DMat4::IDENTITY
        } else {
            let col =
                |i: usize| DVec4::new(1., -arms[i].z, -SPIN[i] * spec.reaction_arm, arms[i].x);
            DMat4::from_cols(col(0), col(1), col(2), col(3)).inverse()
        };
        Self {
            model,
            spec,
            mass,
            inertia,
            com,
            arms,
            mix,
            drag,
        }
    }
}
