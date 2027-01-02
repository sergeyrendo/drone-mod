use super::{
    controller::{wrap, Command},
    motors::Load,
    profile::{Frame, Wing},
    rigid_body::{Body, G, RHO},
};
use glam::{DQuat, DVec2, DVec3, EulerRot};

/// Minecraft world speeds in blocks/s. The initial 65% setting is cruise.
#[derive(Clone, Copy)]
pub struct Speeds {
    cruise: f64,
    pub max: f64,
}

impl Speeds {
    pub fn for_mesh(mesh: i32) -> Option<Self> {
        use crate::airframe::{DARTS, DARTS_TWIN, GERAN_2, GERAN_4, MOLNIYA};
        let (cruise, max) = match mesh {
            DARTS | DARTS_TWIN => (60., 160.),
            MOLNIYA => (100., 140.),
            GERAN_2 => (150., 190.),
            GERAN_4 => (325., 500.),
            _ => return None,
        };
        Some(Self { cruise: cruise / 3.6, max: max / 3.6 })
    }

    /// Share of the drag that is left in a dive. The common wing tops out at 65 m/s, and a faster
    /// aircraft must not lose speed on its way down.
    pub fn dive_drag(self) -> f64 {
        (65. / (1.3 * self.cruise)).powi(2).min(1.)
    }

    pub fn target(self, setting: f64) -> f64 {
        if setting <= 0.65 {
            self.cruise * (0.65 + 0.35 * setting / 0.65)
        } else {
            self.cruise + (self.max - self.cruise) * ((setting - 0.65) / 0.35)
        }
    }
}

/// One differential servo for the two game meshes. Store travel rather
/// than torque so slowing to a stop also removes roll authority.
#[derive(Default, Clone, Copy)]
pub struct Ailerons(f64);

impl Ailerons {
    pub fn step(&mut self, load: &mut Load, wing: Wing, air: DVec3, powered: bool, dt: f64) {
        let pressure = 0.5 * RHO * air.length_squared() * wing.area;
        let limit = pressure * wing.span * 0.044;
        let request = if powered && limit > 1e-8 {
            (load.torque.z / limit).clamp(-1., 1.)
        } else {
            0.
        };
        let target = request.abs().sqrt().copysign(request);
        let movement = (target - self.0) * (1. - (-dt / 0.055).exp());
        self.0 += movement.clamp(-dt * 9., dt * 9.);
        load.torque.z = limit * self.0 * self.0.abs();
        load.force -= air.normalize_or_zero() * (pressure * 0.01 * self.0 * self.0);
    }

    pub fn travel(self) -> f64 {
        self.0
    }
}

/// Tightest turn of the Geran-4 onto a marked point, rad/s.
const JET_TURN: f64 = 1.6;
const ROLL_THROW: f64 = 0.75;
const PITCH_THROW: f64 = 0.76;

/// Pitch and bank share each panel's travel. Limit the filtered demand before
/// the game simulation so full diagonal commands also respect the travel limit.
pub fn limit_elevons(axes: &mut DVec3) {
    let limit = (axes.z.abs() * ROLL_THROW + axes.x.abs() * PITCH_THROW).max(1.);
    axes.z /= limit;
    axes.x /= limit;
}

/// Include the feedback servo when posing the mesh and collision boxes.
pub fn elevons(axes: DVec3, servo: f64) -> (f64, f64) {
    let roll = ROLL_THROW * axes.z + 0.45 * servo;
    let common = -PITCH_THROW * axes.x;
    let scale = (roll.abs() + common.abs()).max(1.);
    (roll / scale, common / scale)
}

#[derive(Clone, Copy, PartialEq)]
pub enum Handling {
    Light,
    Heavy,
    Jet,
}

/// What the heavy jet carries over from one step to the next while it follows a point.
#[derive(Default, Clone, Copy)]
pub struct Pursuit {
    pub active: bool,
    demand: DVec2,
    turn: f64,
    tilt: f64,
    /// Flying straight on, because the point lies inside the tightest turn.
    pub extending: bool,
}

impl Pursuit {
    pub fn begin(b: &Body) -> Self {
        let turn = -(b.q * b.omega).y;
        Self { active: true, demand: DVec2::new(turn, b.omega.x), turn, tilt: b.omega.x, extending: false }
    }

    pub fn end(&mut self, b: &mut Body) {
        let world = DVec3::NEG_Y * self.turn;
        b.omega = b.q.conjugate() * world + DVec3::X * self.tilt;
        *self = Self::default();
    }
}

/// Arcade turn for a selected Minecraft entity. Ease the camera into a bank,
/// then level out as the marker approaches the reticle. The normal motor,
/// drag, gravity and collision steps still determine speed and displacement.
/// A heavy airframe turns and banks slowly, and pulls harder only when the
/// point would otherwise end up inside its turning circle. The jet is twice as
/// fast and turns quicker, but its rates have inertia: they build up and fade.
pub fn follow(
    b: &mut Body,
    point: DVec3,
    dt: f64,
    response: f64,
    handling: Handling,
    pursuit: &mut Pursuit,
) {
    let angles = b.angles();
    let horizontal = point.x.hypot(point.z);
    let turn = if horizontal < 0.5 {
        0.
    } else {
        wrap((-point.x).atan2(point.z) - angles.y)
    };
    let pitch = (-point.y).atan2(horizontal);
    let lean = if handling == Handling::Jet { 0.7 } else { 0.49 };
    let mut bank = (turn * 2.5).clamp(-lean, lean);
    let needed = 2.5 * b.velocity.length() * turn.sin().abs() / point.length().max(1.);
    // Seconds left to the point. Corrections get finer on the last stretch.
    let time = (horizontal / b.velocity.length().max(1.)).max(0.01);
    let tightest = JET_TURN * (b.velocity.length() / 90.).clamp(1., 1.6).sqrt();
    let (gain, limit, tilt, tilt_limit, settle) = match handling {
        Handling::Light => (2.8, 0.85, 3.2, 1.1, 3.6),
        Handling::Heavy => (1.7, needed.clamp(0.48, 0.85), 2., needed.clamp(0.55, 1.1), 1.9),
        Handling::Jet => {
            let near = needed * 1.6;
            let gain = (2.5 / time).clamp(1., 8.);
            (gain, near.clamp(0.65, tightest), 1.5, near.clamp(0.6, 1.4), 2.)
        }
    };
    let mut yaw_rate = (turn * gain).clamp(-limit, limit);
    let mut tilt_rate = ((pitch - angles.x) * tilt).clamp(-tilt_limit, tilt_limit);
    if handling == Handling::Jet {
        // A point inside the tightest circle can only be orbited. Fly on until
        // there is room to come round to it.
        let radius = b.velocity.length() / tightest;
        let (side, ahead) = (horizontal * turn.sin().abs(), horizontal * turn.cos());
        pursuit.extending = if pursuit.extending {
            horizontal < 5. * radius
        } else {
            horizontal > 4. && (side - radius).hypot(ahead) < radius
        };
        if pursuit.extending {
            yaw_rate = 0.;
        }
        // Two lags in a row: even the start of a turn is gradual.
        // They fade only for the small corrections right before the point.
        let inertia = 0.33 * (time / 3.).max(turn.abs() * 2.).clamp(0.08, 1.);
        let blend = 1. - (-dt / inertia).exp();
        pursuit.demand += (DVec2::new(yaw_rate, tilt_rate) - pursuit.demand) * blend;
        pursuit.turn += (pursuit.demand.x - pursuit.turn) * blend;
        pursuit.tilt += (pursuit.demand.y - pursuit.tilt) * blend;
        (yaw_rate, tilt_rate) = (pursuit.turn, pursuit.tilt);
        // Lean with the turn that is really being flown.
        bank = (pursuit.turn * 0.8).clamp(-lean, lean);
    }
    let yaw = angles.y + yaw_rate * dt * response;
    let nose = angles.x + tilt_rate * dt * response;
    let roll = angles.z + wrap(bank - angles.z) * (1. - (-settle * dt * response.min(1.)).exp());
    b.q = DQuat::from_euler(EulerRot::YXZ, -yaw, nose, roll);
    b.omega *= (-14. * dt).exp();
    let speed = b.velocity.length();
    let forward = b.q * DVec3::Z;
    b.velocity = b
        .velocity
        .lerp(forward * speed, 1. - (-10. * dt * response.max(1.)).exp())
        .normalize_or_zero()
        * speed;
}

/// Lift is normal to the relative air velocity. Attached flow transitions
/// continuously to a separated, flat-plate approximation beyond stall.
pub fn aerodynamic(
    b: &Body,
    f: &Frame,
    wing: Wing,
    air: DVec3,
    c: &Command,
    point: Option<DVec3>,
) -> Load {
    let speed = air.length();
    let dynamic = 0.5 * RHO * speed * speed;
    let q_s = dynamic * wing.area;
    let alpha = (-air.y).atan2(air.z);
    let stall = wing.stall_deg.to_radians();
    let blend = ((alpha.abs() - stall) / 0.28).clamp(0., 1.);
    let cl = (wing.cl0 + wing.lift_slope * alpha.clamp(-stall, stall)) * (1. - blend)
        + blend * (2. * alpha).sin();
    let cd = wing.cd0 + wing.induced * cl * cl + 1.3 * blend * alpha.sin().powi(2);
    let lift = DVec3::new(0., air.z, -air.y).normalize_or_zero();
    let mut force = q_s * (cl * lift - cd * air.normalize_or_zero());
    let sideslip = (air.x / speed.max(0.1)).clamp(-1., 1.);
    force.x -= q_s * 0.52 * sideslip;
    let angles = b.angles();
    let mut bank = c.axes.z * 0.96;
    let mut glide = if c.power < 0.08 { 0.085 } else { 0. };
    if let Some(p) = point {
        let horizontal = p.x.hypot(p.z);
        if horizontal > 0.5 {
            bank += wrap((-p.x).atan2(p.z) - angles.y) * 1.3;
        }
        glide = (-p.y).atan2(horizontal);
    }
    bank = bank.clamp(-1.04, 1.04);
    // Trim for current wing loading, then trade altitude for speed below stall.
    let trim =
        ((f.mass * G / (q_s.max(1.) * bank.cos()) - wing.cl0) / wing.lift_slope).clamp(-0.08, 0.17);
    let recovery = ((14. - speed) / 7.).clamp(0., 1.);
    let pitch = (glide - trim + c.axes.x * 0.8).max(-1.3 + 1.8 * recovery);
    let yaw_rate = (-G * angles.z.sin() / speed.max(9.) + c.axes.y * 0.5) * c.agility;
    let demand = DVec3::new(
        wrap(pitch - angles.x) * 2.8,
        yaw_rate,
        wrap(bank - angles.z) * 3.2,
    );
    let rate = c.rate;
    let error = demand.clamp(-rate, rate) - b.omega;
    // Control surface forces scale with dynamic pressure. Finite deflection
    // and gain scheduling prevent excessive servo authority in fast dives.
    let scale = q_s / (q_s + 95.);
    let response = DVec3::new(8., 6., 8.) * error * scale;
    let limits =
        DVec3::new(wing.chord, wing.span, wing.span) * q_s * DVec3::new(0.16, 0.032, 0.044);
    let mut torque =
        (f.inertia * response + b.omega.cross(f.inertia * b.omega)).clamp(-limits, limits);
    torque.x += q_s * wing.chord * 0.12 * (alpha - trim).sin();
    torque.y += q_s * wing.span * 0.011 * sideslip;
    Load { force, torque }
}
#[cfg(test)]
mod tests {
    use super::super::{profile::HORNET, scenario};
    use super::*;

    #[test]
    fn geran_common_and_differential_travel_share_the_hinge_limit() {
        assert_eq!(elevons(DVec3::ZERO, 0.), (0., 0.));
        let (roll, lift) = elevons(-DVec3::X, 0.);
        assert!(roll == 0. && lift > 0.);
        let (roll, lift) = elevons(DVec3::Z, 0.);
        assert!(roll > 0. && lift == 0.);
        for bank in [-1., 0., 1.] {
            for pitch in [-1., 0., 1.] {
                let mut axes = DVec3::new(pitch, 0.3, bank);
                limit_elevons(&mut axes);
                assert_eq!(axes.y, 0.3);
                assert!(axes.z.abs() * ROLL_THROW + axes.x.abs() * PITCH_THROW <= 1.000001);
                let (r, p) = elevons(axes, bank);
                assert!((p + r).abs().max((p - r).abs()) <= 1.000001);
            }
        }
    }

    #[test]
    fn panel_travel_drives_roll_and_returns_to_neutral() {
        let f = Frame::new(HORNET, 0., -1);
        let wing = f.spec.wing.unwrap();
        let mut servo = Ailerons::default();
        let mut step = |speed, torque, powered| {
            let mut load = Load { force: DVec3::ZERO, torque: DVec3::Z * torque };
            servo.step(&mut load, wing, DVec3::Z * speed, powered, 0.005);
            (servo.travel(), load.torque.z, load.force.z)
        };
        let (a, t, drag) = step(25., 1., true);
        assert!(a > 0. && a < 0.1 && t > 0. && t < 1. && drag < 0.);
        for _ in 0..80 {
            step(25., 1., true);
        }
        let (b, t, _) = step(25., 1., true);
        assert!(b > a && t > 0.98);
        assert!(step(25., -1., true).0 > 0.);
        for _ in 0..80 {
            step(25., -1., true);
        }
        assert!(step(25., -1., true).1 < -0.98);
        for _ in 0..80 {
            step(0., 1., false);
        }
        let (a, t, drag) = step(0., 1., false);
        assert!(a.abs() < 0.001 && t == 0. && drag == 0.);
    }
    #[test]
    fn stall_and_control_authority() {
        let f = Frame::new(HORNET, 0., -1);
        let mut v = scenario(HORNET, 200);
        v[18] = 1.;
        let c = Command::from(&v, &f);
        let wing = f.spec.wing.unwrap();
        let forces = |speed: f64, angle: f64| {
            let air = glam::DQuat::from_rotation_x(angle.to_radians()) * DVec3::Z * speed;
            let load = aerodynamic(&Body::default(), &f, wing, air, &c, None);
            (
                load.force
                    .dot(DVec3::new(0., air.z, -air.y).normalize_or_zero()),
                load.torque.z,
            )
        };
        assert_eq!(forces(0., 0.), (0., 0.));
        assert!(forces(20., wing.stall_deg).0 > forces(20., 35.).0);
        assert!(forces(20., 0.).1 > forces(4., 0.).1);
    }
}
