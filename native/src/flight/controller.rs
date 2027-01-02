use super::{
    profile::{Frame, MAVIC, SWIFT},
    rigid_body::{Body, G},
};
use glam::{DQuat, DVec3, DVec4};
use std::f64::consts::PI;

#[derive(Default, Clone, Copy)]
struct RatePid {
    integral: DVec3,
    last: DVec3,
    filtered: DVec3,
}
impl RatePid {
    fn torque(&mut self, demand: DVec3, b: &Body, frame: &Frame, dt: f64) -> DVec3 {
        let w = b.omega;
        let error = demand - w;
        let gain = 0.93 / frame.spec.rise;
        // Derivative on measurement to avoid a kick on a stick step.
        self.filtered += ((w - self.last) / dt - self.filtered) * (dt / (0.022 + dt));
        self.last = w;
        self.integral = (self.integral + error * dt).clamp(DVec3::splat(-0.4), DVec3::splat(0.4));
        let accel = gain * (error + self.integral * 1.6) - self.filtered * 0.23;
        let mut torque = accel * frame.inertia + w.cross(frame.inertia * w);
        torque.y *= 0.36;
        torque
    }
}

#[derive(Default, Clone, Copy)]
struct FpvInput {
    axes: DVec3,
    throttle: Option<f64>,
}

impl FpvInput {
    fn step(&mut self, axes: DVec3, power: f64, dt: f64, swift: bool) -> (DVec3, f64) {
        // Filter the pilot's commands at the physics rate, never the measured attitude.
        let blend = 1. - (-dt / if swift { 0.055 } else { 0.027 }).exp();
        let ramp = if swift { 3.4 } else { 5. } * dt;
        let brake = if swift { 12. } else { 16. } * dt;
        for i in 0..3 {
            let current = self.axes[i];
            let delta = axes[i] - current;
            // Return to neutral faster, without carrying the braking rate past centre.
            let limit = if current * delta < 0. {
                brake.min(current.abs().max(ramp))
            } else {
                ramp
            };
            self.axes[i] = if delta.abs() < 1e-5 {
                axes[i]
            } else {
                current + (delta * blend).clamp(-limit, limit)
            };
        }
        // Keep the requested percentage intact for the HUD and next keyboard tick.
        let initial = if swift { power.min(0.5) } else { power };
        let throttle = self.throttle.get_or_insert(initial);
        if power == 0. {
            *throttle = 0.;
        } else if swift {
            // Ease into a climb. Keep recovery from a descent and throttle cuts responsive.
            let rise = if *throttle >= 0.5 && power > *throttle { 0.14 } else { 0.06 };
            *throttle += (power - *throttle) * (1. - (-dt / rise).exp());
        } else {
            *throttle += (power - *throttle) * (1. - (-dt / 0.025).exp());
        }
        (self.axes, *throttle)
    }
}

#[derive(Default, Clone, Copy)]
pub struct Controller {
    rates: RatePid,
    fpv: FpvInput,
    anchor: Option<DVec3>,
    height: Option<f64>,
    drift: DVec3,
    vertical: f64,
}
pub fn shape(value: f64, dead: f64, expo: f64) -> f64 {
    let x = value.signum() * ((value.abs() - dead) / (1. - dead)).clamp(0., 1.);
    x * (1. - expo + expo * x * x)
}
pub fn wrap(angle: f64) -> f64 {
    (angle + PI).rem_euclid(2. * PI) - PI
}

pub struct Command {
    pub axes: DVec3,
    pub rate: DVec3,
    pub mode: i32,
    pub power: f64,
    pub lift: f64,
    pub target_yaw: f64,
    pub broken: i32,
    pub armed: bool,
    /// Turn and pitch rate of a fixed wing relative to the normal handling.
    pub agility: f64,
}
impl Command {
    pub fn from(v: &[f64; 48], frame: &Frame) -> Self {
        let dead = v[31].clamp(0., 0.4);
        let expo = v[32].clamp(0., 0.95);
        let stick = |i: usize| shape(v[i], dead, expo);
        let mode = match (frame.model, v[2] as i32) {
            (MAVIC, m @ 3..=5) => m,
            (MAVIC, _) => 4,
            (_, m @ 0..=1) => m,
            _ => 0,
        };
        let rate = DVec3::from_array(frame.spec.rates_deg)
            * (PI / 180.)
            * DVec3::new(v[33], v[34], v[35]).clamp(DVec3::splat(0.1), DVec3::splat(2.));
        Self {
            axes: DVec3::new(stick(16), -stick(17), stick(18)),
            rate,
            mode,
            power: v[15].clamp(0., 1.),
            lift: stick(19),
            target_yaw: v[23].to_radians(),
            broken: v[20] as i32,
            armed: v[3] != 0.,
            agility: 1.,
        }
    }
}

impl Controller {
    pub fn mix(&mut self, c: &Command, b: &Body, f: &Frame, dt: f64) -> [f64; 4] {
        if !c.armed {
            *self = Self::default();
            return [0.; 4];
        }
        let yaw = b.angles().y;
        let (axes, power) = if matches!(f.model, 0 | SWIFT) {
            self.fpv.step(c.axes, c.power, dt, f.model == SWIFT)
        } else {
            (c.axes, c.power)
        };
        let mut demand = axes * c.rate;
        let weight = f.mass * G;
        let max = f.spec.max_n;
        // Swift softens throttle changes around hover. KVN keeps its
        // linear response from hover to full collective.
        let mut thrust = if power < 0.5 {
            weight * 2. * power
        } else if f.model == SWIFT {
            let x = 2. * power - 1.;
            weight * (1. + x) + (4. * max - 2. * weight) * x * x
        } else {
            weight + (4. * max - weight) * (2. * power - 1.)
        };
        if c.mode != 0 {
            let mut tilt = DVec3::new(-axes.z, 0., axes.x).clamp_length_max(1.);
            let mut limit = 45_f64.to_radians();
            let mut heading = yaw;
            let mut desired_yaw = demand.y;
            if f.model == MAVIC {
                let sport = c.mode == 5;
                limit = if sport { 35. } else { 30_f64 }.to_radians();
                let speed = if sport { 20. + tilt.z } else { 15. };
                desired_yaw = wrap(yaw - c.target_yaw) * 3. + demand.y;
                if c.mode != 3 {
                    let target = if tilt.length_squared() > 0. {
                        self.anchor = None;
                        self.drift = DVec3::ZERO;
                        DQuat::from_rotation_y(-yaw) * tilt * speed
                    } else {
                        // Capture hold position after deceleration to avoid flying
                        // back to where the pilot released the stick.
                        let horizontal = b.velocity.with_y(0.);
                        if horizontal.length() < 0.45 || self.anchor.is_some() {
                            ((*self.anchor.get_or_insert(b.position) - b.position) * 1.1)
                                .with_y(0.)
                                .clamp_length_max(3.)
                        } else {
                            DVec3::ZERO
                        }
                    };
                    let delta = (target - b.velocity).with_y(0.);
                    self.drift = (self.drift + delta * dt * 0.55).clamp_length_max(3.);
                    let feed = target * target.length() * f.drag.z * 0.6125 / f.mass;
                    tilt = ((delta * 1.8 + self.drift + feed) / (G * limit.tan()))
                        .clamp_length_max(1.);
                    heading = 0.;
                } else {
                    self.anchor = None;
                    self.drift = DVec3::ZERO;
                }
                let mut climb = c.lift * if sport && c.lift > 0. { 8. } else { 6. };
                if c.lift == 0. {
                    let h = *self
                        .height
                        .get_or_insert(b.position.y + b.velocity.y * 0.25);
                    climb = ((h - b.position.y) * 1.4).clamp(-3., 3.);
                } else {
                    self.height = None;
                }
                let error = climb - b.velocity.y;
                // Sustained fast climbs need extra collective for axial inflow and drag.
                // Bound the integral separately on release to avoid climbing through trim.
                self.vertical = (self.vertical + error * dt * 2.)
                    .clamp(-3., if c.lift > 0. { 11. } else { 5. });
                let up = (b.q * DVec3::Y).y.max(0.6);
                thrust = f.mass * (G + error * 3.1 + self.vertical) / up;
            }
            let world_up =
                (DVec3::Y + DQuat::from_rotation_y(-heading) * tilt * limit.tan()).normalize();
            let local_up = b.q.conjugate() * world_up;
            let error = DQuat::from_rotation_arc(DVec3::Y, local_up).to_scaled_axis();
            let level = error * if f.model == MAVIC { 4.3 } else { 6.5 };
            if f.model == SWIFT {
                // Compensate for lost vertical lift only in ANGLE.
                let up = (b.q * DVec3::Y).y;
                let support = ((up - 0.3) / 0.4).clamp(0., 1.);
                thrust *= 1. + support * (up.max(0.7).recip() - 1.);
            }
            demand = level.with_y(desired_yaw);
        }
        let torque = self.rates.torque(demand.clamp(-c.rate, c.rate), b, f, dt);
        let mix = f.mix * DVec4::new(thrust.clamp(0., 4. * max), torque.x, torque.y, torque.z);
        // Desaturate while keeping attitude authority at high collective.
        let hi = mix.max_element();
        let lo = mix.min_element();
        let shift = (max - hi).min(0.).max(-lo);
        let ratio = (max / (hi - lo).max(max)).min(1.);
        (mix + DVec4::splat(shift))
            .to_array()
            .map(|n| (n * ratio / max).clamp(0., 1.).sqrt())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn swift_eases_into_climb_without_changing_kvn() {
        for hz in [100, 200, 400, 500, 1000] {
            let dt = 1. / hz as f64;
            let mut swift = FpvInput::default();
            let mut kvn = FpvInput::default();
            swift.step(DVec3::ZERO, 0.5, dt, true);
            kvn.step(DVec3::ZERO, 0.5, dt, false);
            for _ in 0..hz / 20 {
                swift.step(DVec3::X, 1., dt, true);
                kvn.step(DVec3::X, 1., dt, false);
            }
            assert!((0.64..0.66).contains(&swift.throttle.unwrap()));
            assert!((0.93..0.94).contains(&kvn.throttle.unwrap()));
            assert!(swift.axes.x < kvn.axes.x);
            for _ in 0..hz {
                swift.step(DVec3::ZERO, 1., dt, true);
            }
            assert!(swift.throttle.unwrap() > 0.999);
            assert_eq!(swift.step(DVec3::ZERO, 0., dt, true).1, 0.);
        }
    }

    #[test]
    fn kvn_ramps_brakes_and_preserves_small_inputs() {
        for hz in [100, 200, 400, 500, 1000] {
            let dt = 1. / hz as f64;
            let mut input = FpvInput::default();
            input.step(DVec3::ZERO, 0.5, dt, false);
            let target = DVec3::new(1., -1., 0.03);
            for _ in 0..hz / 20 {
                input.step(target, 0.51, dt, false);
            }
            assert!((input.axes.x - 0.25).abs() < 1e-8);
            assert_eq!(input.axes.y, -input.axes.x);
            assert!((0.025..0.03).contains(&input.axes.z));
            assert!((0.508..0.51).contains(&input.throttle.unwrap()));
            for _ in 0..hz / 4 {
                input.step(target, 0.51, dt, false);
            }
            assert!(input.axes.x > 0.99 && input.axes.z == target.z);
            for _ in 0..hz / 10 {
                let prev = input.axes;
                let (axes, power) = input.step(DVec3::NEG_Y, 0., dt, false);
                assert!(axes.x >= 0. && axes.x <= prev.x);
                assert!(axes.y <= -0.99);
                assert_eq!(power, 0.);
            }
            assert!(input.axes.x < 0.05);
            for _ in 0..hz / 4 {
                let prev = input.axes.y;
                let (axes, _) = input.step(DVec3::Y, 0., dt, false);
                assert!(axes.y >= prev && axes.y <= 1.);
                if prev <= 0. && axes.y > 0. {
                    assert!(axes.y <= 5. * dt);
                }
            }
            assert!(input.axes.y > 0.85);
        }
    }
}
