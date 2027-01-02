use super::{
    controller::Command,
    profile::{Frame, MAVIC, SPIN, SWIFT},
    rigid_body::{G, RHO},
    turbine::{self, Turbine},
};
use glam::DVec3;
use std::f64::consts::{PI, TAU};
#[derive(Clone, Copy, Default)]
pub struct Motors {
    pub speed: [f64; 4],
    pub phase: [f64; 4],
    pub thrust: [f64; 4],
    pub watts: f64,
}
#[derive(Default)]
pub struct Load {
    pub force: DVec3,
    pub torque: DVec3,
}
impl Motors {
    /// One step of the jet engine, which takes the place of the propeller.
    pub fn spool(&mut self, f: &Frame, demand: Option<f64>, ram: f64, dt: f64) -> Turbine {
        let mut turbine = Turbine::load(&self.speed);
        turbine.step(demand, ram, dt);
        turbine.store(&mut self.speed);
        let rad_s = turbine.shaft * f.spec.max_rpm * TAU / 60.;
        self.phase[0] = (self.phase[0] + rad_s * dt).rem_euclid(TAU);
        self.thrust = [f.mass * turbine::PUSH * turbine.thrust(), 0., 0., 0.];
        // The fuel level uses the same gauge as a battery.
        self.watts = turbine.fuel * f.spec.battery_wh * 3600. / turbine::TANK;
        turbine
    }

    #[allow(clippy::too_many_arguments)]
    pub fn run(
        &mut self,
        f: &Frame,
        c: &Command,
        command: [f64; 4],
        air: DVec3,
        omega: DVec3,
        height: f64,
        voltage: f64,
        dt: f64,
    ) -> Load {
        let spec = f.spec;
        let fixed = spec.wing.is_some();
        let axis = if fixed { DVec3::Z } else { DVec3::Y };
        let radius = spec.diameter * 0.5;
        let area = PI * radius * radius;
        let induced = (f.mass * G / (8. * area * RHO)).sqrt();
        let planar = air.x.hypot(air.z);
        let descent = (-air.y / induced).max(0.);
        // The wake is carried away in forward flight. Peak recirculation is
        // near the induced descent velocity, not in ballistic free fall.
        // Close to a surface the downwash spreads radially instead of
        // recirculating through the disks as it does in a deep descent.
        let free_wake = if f.model != SWIFT {
            1.
        } else {
            let x = ((height / radius - 0.7) / 5.).clamp(0., 1.);
            x * x * (3. - 2. * x)
        };
        let wash = 0.24 * free_wake * descent
            / (1. + 4. * (descent - 1.).powi(2))
            / (1. + (planar / induced).powi(2));
        let ground = (radius / (4. * height.max(radius * 0.65)))
            .powi(2)
            .min(0.14);
        let mut load = Load::default();
        self.watts = if c.armed { 7. } else { 0. };
        for (i, &cmd) in command.iter().take(if fixed { 1 } else { 4 }).enumerate() {
            let arm = f.arms[i];
            let sign = SPIN[i];
            let local = air + omega.cross(arm);
            let axial = local.dot(axis);
            let ratio = if fixed {
                1.
            } else {
                (1. + ground) * (1. - wash) * (1. + 0.07 * planar / (induced + planar))
            };
            let damage = c.broken & (1 << i) != 0;
            // A Mavic with one chipped blade retains reduced emergency authority.
            let health = if !damage {
                1.
            } else if f.model == MAVIC && c.broken.count_ones() == 1 {
                crate::airframe::MAVIC_DAMAGED_THRUST
            } else {
                0.
            };
            let before = self.speed[i];
            let target = if c.armed && health > 0. {
                cmd * voltage
            } else {
                0.
            };
            let tau = if target > before {
                spec.rise
            } else {
                spec.fall
            };
            let rpm = before + (target - before) * (1. - (-dt / tau).exp());
            self.speed[i] = rpm;
            let rad_s = spec.max_rpm * TAU / 60.;
            self.phase[i] = (self.phase[i] + rpm * rad_s * dt).rem_euclid(TAU);
            let advance = (1. - axial / (spec.pitch_speed * rpm.max(0.25))).clamp(0., 1.16);
            let n = spec.max_n * rpm * rpm * health * ratio * advance;
            self.thrust[i] = n;
            let force = axis * n;
            load.force += force;
            let momentum = axis * (sign * rpm * rad_s * spec.rotor_inertia);
            let reaction =
                sign * (n * spec.reaction_arm + spec.rotor_inertia * (rpm - before) * rad_s / dt);
            load.torque += arm.cross(force) - axis * reaction - omega.cross(momentum);
            let disk_velocity = (n / (2. * RHO * area) + 0.25 * axial * axial).sqrt() + 0.5 * axial;
            self.watts += n * disk_velocity / spec.efficiency + 3. * rpm.powi(3);
        }
        load
    }
}
#[cfg(test)]
mod tests {
    use super::super::scenario;
    use super::*;
    #[test]
    fn squared_thrust_spool_up_down_and_wake() {
        let f = Frame::new(0, 0., -1);
        let mut c = Command::from(&scenario(0, 200), &f);
        let mut m = Motors::default();
        m.run(&f, &c, [0.5; 4], DVec3::ZERO, DVec3::ZERO, 1e6, 1., 0.005);
        assert!(m.speed[0] > 0. && m.speed[0] < 0.1);
        for _ in 0..400 {
            m.run(&f, &c, [0.5; 4], DVec3::ZERO, DVec3::ZERO, 1e6, 1., 0.005);
        }
        let hover = m.thrust[0];
        assert!((hover - f.spec.max_n * 0.25).abs() < 1e-6);
        m.run(&f, &c, [0.5; 4], DVec3::ZERO, DVec3::ZERO, 0.07, 1., 0.005);
        assert!(m.thrust[0] > hover);
        m.run(
            &f,
            &c,
            [0.5; 4],
            -DVec3::Y * 5.,
            DVec3::ZERO,
            1e6,
            1.,
            0.005,
        );
        assert!(m.thrust[0] < hover);
        c.armed = false;
        m.run(&f, &c, [0.; 4], DVec3::ZERO, DVec3::ZERO, 1e6, 1., 0.005);
        assert!(m.speed[0] > 0. && m.speed[0] < 0.5);
    }
}
