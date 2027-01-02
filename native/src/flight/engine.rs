use super::{
    contacts::{Impact, World},
    controller::{Command, Controller},
    fall::{Course, Fall},
    motors::{Load, Motors},
    profile::{Frame, HORNET, MAVIC, PROFILES},
    rigid_body::{Body, G, RHO},
    turbine,
    wind, wing,
};
use glam::{DQuat, DVec3};
use std::f64::consts::PI;

// Free-flight game speed. Keep the original seven-tick carriage motion, rotor
// response and trim. World displacement, contacts and telemetry use actual speed.
const WING_SPEED: f64 = 1.5;

/// State local to one entity, independent of the Java VM and world queries.
#[derive(Default, Clone, Copy)]
pub struct Aircraft {
    body: Body,
    motors: Motors,
    controller: Controller,
    ailerons: wing::Ailerons,
    pilot_axes: DVec3,
    turn_age: f64,
    last_marker: Option<DVec3>,
    pursuit: wing::Pursuit,
    course: Course,
    initialized: bool,
}

/// Reference inputs for standalone tests and benchmarks. Layout matches NativeFlight.java.
///
/// 0..5 model/Hz/mode/armed/game seconds, 5..15 world position, velocity and
/// xyzw attitude, 15..20 collective or normalized speed selection, pitch/yaw/roll
/// sticks and climb request. Mode 1 on Lancet/Bulava is camera observation.
/// Fixed wings use the otherwise unused rack layout slot 22 for the geometry ID.
/// 20..30 damage mask (rotors, then the bits of fall.rs), payload kg, rack layout,
/// heading, launch age, waypoint
/// mode (0 free, 1 point, 2 SkyRanger) and vector, on-ground flag.
/// 30..37 wind speed, deadzone, expo, rates,
/// charge. 37..46 restored body rates, restore flag, weather and four RPM.
/// The jet has one shaft. Its flame and fuel flow take the next two RPM slots.
/// A negative launch age runs its engine up on the rail and moves nothing else.
/// 46 is the net flag. 47 is the optional launch effect strength. All vectors are XYZ, range ends exclusive.
pub fn scenario(model: usize, hz: usize) -> [f64; 48] {
    let mut v = [0.; 48];
    v[0] = model as f64;
    v[1] = hz as f64;
    v[3] = 1.;
    v[6] = 100.;
    if PROFILES[model].wing.is_some() {
        v[10] = 22.;
    }
    v[14] = 1.;
    v[15] = 0.5;
    v[22] = -1.;
    v[24] = 50.;
    v[33..37].fill(1.);
    v
}

fn vector(input: &[f64], i: usize) -> DVec3 {
    DVec3::from_slice(&input[i..])
}
fn put(out: &mut [f64], i: usize, v: DVec3) {
    out[i..i + 3].copy_from_slice(&v.to_array());
}
impl Aircraft {
    /// Advances exactly 50 ms. 0..31 are the pilot telemetry (see FlightHud),
    /// 31..38 position and quaternion, 38..42 rotor phases, 42..48 contacts,
    /// waypoint release and pilot setting, 48..52 cable rotation and damage bits,
    /// 52..59 angular acceleration, mass and COM, 59..62 wind/heading feedback,
    /// 62 differential travel, 63 common elevon travel.
    pub fn tick(&mut self, input: &[f64; 48], geometry: &[f64]) -> Option<[f64; 64]> {
        // Transactional commit. A malformed snapshot never contaminates the next tick.
        let mut next = *self;
        let result = next.advance(input, geometry)?;
        if !result.iter().all(|v| v.is_finite()) {
            return None;
        }
        *self = next;
        Some(result)
    }
    fn advance(&mut self, v: &[f64; 48], geometry: &[f64]) -> Option<[f64; 64]> {
        if !v.iter().all(|x| x.is_finite())
            || !(0.0..PROFILES.len() as f64).contains(&v[0])
            || v[0].fract() != 0.
        {
            return None;
        }
        let hz = v[1] as usize;
        if !matches!(hz, 100 | 200 | 400 | 500 | 1000) {
            return None;
        }
        let dt = 1. / hz as f64;
        let model = v[0] as usize;
        let mut f = Frame::new(model, v[21].clamp(0., 5.), v[22] as i32);
        if v[46] != 0. {
            super::damage::attach_net(&mut f);
        }
        let mut c = Command::from(v, &f);
        if model == MAVIC {
            // Integrate the shaped yaw stick once per command, shared by both peers.
            c.target_yaw = super::controller::wrap(c.target_yaw - c.axes.y * c.rate.y * 0.05);
            c.axes.y = 0.;
        }
        let q = DQuat::from_slice(&v[11..15]);
        if !(0.5..=2.).contains(&q.length_squared()) || vector(v, 8).length_squared() > 40000. {
            return None;
        }
        let b = &mut self.body;
        b.position = vector(v, 5);
        b.velocity = vector(v, 8);
        b.q = q.normalize();
        if !self.initialized || v[40] != 0. {
            b.omega = vector(v, 37).clamp_length_max(70.);
            for i in 0..4 {
                self.motors.speed[i] = (v[42 + i] / f.spec.max_rpm).clamp(0., 1.);
            }
            self.initialized = true;
        }
        let net = v[46] != 0.;
        let fixed = f.spec.wing.is_some();
        let mut world = World::new(geometry, b.q).with_com(f.com);
        if fixed && !net {
            world = world.with_reference(b.q);
        }
        let mut impact = Impact::default();
        let initial_velocity = b.velocity;
        let mut charge = v[36].clamp(0., 1.);
        let mut wind = DVec3::ZERO;
        let mut spin = DVec3::ZERO;
        let mut release = false;
        let mut alpha = DVec3::ZERO;
        let rail = fixed && v[24] < 7. && !net;
        let mesh = if fixed { v[22] as i32 } else { -1 };
        let speeds = wing::Speeds::for_mesh(mesh);
        let moving_panels = (speeds.is_some() || mesh == crate::airframe::HORNET) && !rail && !net;
        if !moving_panels || v[40] != 0. {
            self.ailerons = wing::Ailerons::default();
        }
        // A short arcade launch curve supplied by the synced game clock.
        // Keep the ordinary rail and the other aircraft on their existing path.
        let boost = if fixed && !net && c.armed && c.broken == 0 && charge > 0. {
            v[47].clamp(0., 1.)
        } else {
            0.
        };
        let geran = matches!(mesh, crate::airframe::GERAN_2 | crate::airframe::GERAN_4);
        let handling = match mesh {
            crate::airframe::GERAN_4 => wing::Handling::Jet,
            crate::airframe::GERAN_2 => wing::Handling::Heavy,
            _ => wing::Handling::Light,
        };
        let booster_launch = boost > 0. && geran;
        let travel_scale = if fixed && !rail && !net && c.armed && c.broken == 0 && charge > 0. {
            if speeds.is_some() {
                // Keep the shared lift/drag presets in their normal speed band.
                // Scale from actual motion so changing the stick cannot jump lift.
                let speed = b.velocity.length();
                (speed / speed.clamp(23., 38.)).clamp(0.4, 4.)
            } else {
                WING_SPEED
            }
        } else {
            1.
        };
        let inv_scale = travel_scale.recip();
        let selection = c.power;
        let speed = speeds.map(|range| range.target(selection)).or_else(|| {
            f.spec.wing.and_then(|w| w.speed_range)
                .map(|[min, max]| (min + (max - min) * selection) * travel_scale)
        });
        let jet = speeds.filter(|_| handling == wing::Handling::Jet);
        let waiting = jet.is_some() && v[24] < 0. && !net;
        let camera_wing = fixed && model != HORNET;
        let observing = camera_wing && v[2] == 1. && c.armed;
        let tracking = (camera_wing && (observing || v[25] != 0.) || fixed && v[25] == 3.)
            && !rail && !net;
        // The jet covers twice the ground in the same time. Its turn settles at a higher
        // rate than the propeller Geran's, but builds up and dies away even more slowly.
        if handling == wing::Handling::Jet && !rail && !net && !tracking && c.armed
            && c.broken == 0 && charge > 0. {
            if let Some(propeller) = wing::Speeds::for_mesh(crate::airframe::GERAN_2) {
                c.agility = (b.velocity.length() / propeller.target(selection)).clamp(1., 2.7).sqrt();
            }
        }
        // One input sample per 50 ms, independent of the physics substep rate.
        // Camera movement and automatic control never accumulate manual input.
        if rail || tracking || net || !c.armed {
            self.pilot_axes = DVec3::ZERO;
        } else if fixed || model == MAVIC {
            // KVN and Swift already filter their axes at the physics rate.
            // The Gerans are heavy: a command builds up and dies away over about a second.
            let ease = if handling == wing::Handling::Jet {
                0.12
            } else if geran {
                0.17
            } else if fixed {
                0.43
            } else {
                0.65
            };
            self.pilot_axes = self.pilot_axes.lerp(c.axes, ease);
            c.axes = self.pilot_axes;
            if geran {
                c.axes.y *= 0.7;
                c.rate = c.rate.min(DVec3::new(0.7, 0.6 * c.agility, 0.75));
            }
        }
        if boost > 0. && !rail && !tracking {
            c.axes.x -= 0.45 * boost * (1. - c.axes.x.abs());
        }
        if geran && moving_panels && !tracking && c.armed {
            wing::limit_elevons(&mut c.axes);
        }
        if !tracking || observing || !c.armed || v[40] != 0. {
            self.turn_age = 0.;
        }
        if handling == wing::Handling::Jet && tracking != self.pursuit.active {
            // The turn in progress carries over between the pilot and a marked point.
            if tracking {
                self.pursuit = wing::Pursuit::begin(b);
            } else {
                self.pursuit.end(b);
            }
        }
        let destination = if observing {
            // Hold the aircraft's heading on the horizon. Camera angles stay client-side.
            let forward = b.q * DVec3::Z;
            b.position + DVec3::new(forward.x, 0., forward.z).normalize_or_zero() * 100.
        } else {
            b.position + vector(v, 26)
        };
        // A new mouse click can replace a mark without leaving camera mode.
        // Restart the ease-in for jumps, not for small continuous updates.
        if geran && tracking && !observing && matches!(v[25], 1. | 2.) {
            if self.last_marker.is_none_or(|p| p.distance_squared(destination) > 16.) {
                self.turn_age = 0.;
                self.pursuit.extending = false;
            }
            self.last_marker = Some(destination);
        } else {
            self.last_marker = None;
        }
        let fall = Fall::from_mask(c.broken).filter(|_| fixed && !net && !rail);
        if fall.is_none() {
            self.course = Course::default();
        }
        for step in 0..hz / 20 {
            let t = v[4] + dt * step as f64;
            let old_pos = b.position;
            let old_q = b.q;
            if charge == 0. || net {
                c.armed = false;
                c.power = 0.;
            }
            if let Some(range) = jet.filter(|_| waiting) {
                let demand = c.armed.then(|| turbine::demand(range.target(selection) / range.max, 0.));
                self.motors.spool(&f, demand, 0., dt);
                continue;
            }
            wind = if rail {
                DVec3::ZERO
            } else {
                wind::field(b.position, t, v[30].clamp(0., 25.), v[41].clamp(0., 2.))
            };
            // Powered Gerans use a stable game camera. Keep vertical gusts,
            // but do not inject a random lateral input into straight flight.
            if geran && c.armed && !net {
                wind.x = 0.;
                wind.z = 0.;
            }
            let air = b.q.conjugate() * (b.velocity - wind) * inv_scale;
            if let Some(target) = speed.filter(|_| c.armed && jet.is_none()) {
                // The propeller animation and energy use follow the automatic drive.
                c.power =
                    (0.35 + 0.65 * selection + 0.05 * (target - b.velocity.length()) * inv_scale)
                        .clamp(0.1, 1.);
            }
            let motor_input = if fixed {
                // For the Geran meshes only the disposable booster moves the
                // aircraft at launch. The main engine already runs on the rail.
                [c.power.sqrt(), 0., 0., 0.]
            } else {
                self.controller.mix(&c, b, &f, dt)
            };
            let height = world.clearance(b.position) + f.spec.diameter * 0.34;
            let voltage = 1. - 0.16 * (1. - charge).powi(3);
            // The thrust of the jet acts along the flight path, together with the drag below.
            let turbine = jet.map(|range| {
                let speed = b.velocity.length() / range.max;
                let wanted = range.target(selection) / range.max;
                let shortfall = if rail { 0. } else { wanted - speed };
                let demand = (c.armed && c.broken == 0).then(|| turbine::demand(wanted, shortfall));
                self.motors.spool(&f, demand, speed, dt)
            });
            let mut load = if let Some(turbine) = &turbine {
                // A closed throttle still leaves the engine running. Only a dead one glides.
                if c.armed {
                    c.power = turbine.fuel.max(0.1);
                }
                Load::default()
            } else {
                self.motors
                    .run(&f, &c, motor_input, air, b.omega, height, voltage, dt)
            };
            if c.armed {
                charge = (charge - self.motors.watts * dt / (3600. * f.spec.battery_wh)).max(0.);
            }
            if let Some(wing) = f.spec.wing.filter(|_| !net) {
                let p = destination - b.position;
                // The laptop can look behind the aircraft. Keep both kinds of
                // marker while the airframe is still turning to face them.
                let passed =
                    p.dot(b.q * DVec3::Z) <= 0. && (!camera_wing || p.length_squared() < 16.);
                if !observing && v[25] != 0. && (p.length_squared() < 0.25 || passed) {
                    release = true;
                }
                let point = (v[25] != 0. && !observing && (!tracking || moving_panels && c.armed)
                    && !release).then_some(p);
                let mut surface = wing::aerodynamic(b, &f, wing, air, &c, point);
                if let Some(fall) = fall {
                    surface.torque = fall.torque(&mut self.course, b, &f, air, dt);
                }
                if moving_panels {
                    self.ailerons
                        .step(&mut surface, wing, air, c.armed || fall.is_some(), dt);
                }
                if let Some(fall) = fall {
                    // The panels flap along, but a broken wing outweighs them.
                    surface.torque = fall.torque(&mut self.course, b, &f, air, 0.);
                    if let Some(range) = speeds.filter(|_| fall.dives()) {
                        let path = air.normalize_or_zero();
                        let drag = surface.force.dot(path).min(0.);
                        surface.force -= path * (drag * (1. - range.dive_drag()));
                    }
                }
                load.force += surface.force;
                // Trim out propeller reaction and its yaw coupling during
                // pitch changes. The aerodynamic controls still steer both axes.
                if model != HORNET {
                    load.torque.y = 0.;
                    load.torque.z = 0.;
                }
                if tracking && !release && c.armed {
                    load.torque = DVec3::ZERO;
                } else {
                    load.torque += surface.torque;
                }
            } else {
                let area = if net {
                    f.drag + DVec3::splat(0.16)
                } else {
                    f.drag
                };
                load.force -= 0.5 * RHO * area * air.abs() * air;
            }
            let damping = if net { 2.4 } else { 0.22 };
            load.torque -= f.inertia * b.omega * (DVec3::splat(damping) + 0.085 * b.omega.abs());
            let force = if rail {
                // Launcher constrains transverse forces for its seven game ticks.
                load.torque = DVec3::ZERO;
                let push = if booster_launch {
                    f.mass * 68. * boost
                } else {
                    f.mass * (54. + boost * 14.) + load.force.z
                };
                b.q * DVec3::Z * push
            } else {
                b.q * load.force - DVec3::Y * (G * f.mass)
            };
            let mut acceleration = force / f.mass * travel_scale;
            if let Some(target) = speed.filter(|_| !rail && c.armed && c.broken == 0) {
                // Change only speed along the current path. Bank, lift, wind drift
                // and the collision solver keep control of the direction of travel.
                let path = b.velocity.normalize_or_zero();
                let (ramp, gain) = match speeds {
                    Some(range) => ((range.max * 0.24).clamp(7., 22.), 2.2),
                    None => (12. * travel_scale, 5.),
                };
                let missing = target - b.velocity.length();
                let mut change = match (&turbine, speeds) {
                    // The jet gathers speed from its thrust, loses it in a climb and
                    // gains it in a dive. Nothing else holds the speed.
                    (Some(turbine), Some(range)) => {
                        turbine.acceleration(b.velocity.length() / range.max) - G * path.y
                    }
                    _ => (missing * gain).clamp(-ramp, ramp),
                };
                if booster_launch {
                    let push = missing.clamp(0., ramp);
                    change += (push - change) * boost;
                }
                acceleration += path * (change - acceleration.dot(path));
            }
            if boost > 0. && !rail && !tracking {
                acceleration.y += 7. * boost;
            }
            if c.agility > 1. {
                // Carry the path round with the nose. What is left for the wings is an
                // ordinary turn, so the faster one does not skid sideways.
                acceleration += (b.q * b.omega).cross(b.velocity) * (1. - c.agility.recip());
            }
            alpha = b.step(acceleration, load.torque, f.inertia, dt);
            if let Some(range) = speeds.filter(|_| !rail && c.armed && c.broken == 0) {
                b.velocity = b.velocity.clamp_length_max(range.max);
            }
            if tracking && !release && c.armed {
                // Blend in the arcade turn after Z. Moving the camera in X
                // must never build up a turn while the player is looking around.
                let offset = destination - old_pos;
                let response = if observing || handling == wing::Handling::Jet {
                    1.
                } else if geran && self.last_marker.is_some() {
                    // Keep the screen pan independent of the model's speed multiplier.
                    self.turn_age = (self.turn_age + dt).min(1.3);
                    let t = self.turn_age / 1.3;
                    t * t * (3. - 2. * t)
                } else {
                    self.turn_age = (self.turn_age + dt).min(0.35);
                    let t = self.turn_age / 0.35;
                    let near = if v[25] == 2. {
                        ((50. - offset.length()) / 30.).clamp(0., 1.)
                    } else {
                        0.
                    };
                    // Preserve turn radius at the higher game speed without
                    // stacking a second multiplier on tight camera turns.
                    t * t
                        * (3. - 2. * t)
                        * travel_scale.max(1. + 2.5 * near * near * (3. - 2. * near))
                };
                wing::follow(b, offset, dt, response, handling, &mut self.pursuit);
            }
            spin += b.omega * dt;
            impact.merge(world.solve(
                &mut b.position,
                &mut b.velocity,
                &mut b.omega,
                b.q,
                f.mass,
                f.inertia,
                dt,
                old_pos,
                old_q,
            ));
            if !b.omega.is_finite() || b.omega.length_squared() > 40000. || !b.position.is_finite()
            {
                return None;
            }
        }
        let mut out = [0.; 64];
        let acceleration = (b.velocity - initial_velocity) * 20.;
        put(&mut out, 0, b.velocity);
        put(&mut out, 3, acceleration);
        put(&mut out, 6, b.omega);
        put(&mut out, 9, b.angles() * (180. / PI));
        for i in 0..4 {
            out[12 + i] = self.motors.speed[i] * f.spec.max_rpm;
            out[16 + i] = self.motors.thrust[i];
            out[38 + i] = self.motors.phase[i];
        }
        put(&mut out, 20, acceleration * f.mass);
        put(&mut out, 23, wind);
        out[27] = charge;
        out[28] = self.motors.watts;
        out[29] = hz as f64;
        out[30] = c.mode as f64;
        put(&mut out, 31, b.position);
        out[34..38].copy_from_slice(&b.q.to_array());
        out[42] = impact.horizontal as u8 as f64;
        out[43] = impact.vertical as u8 as f64;
        out[44] = impact.grounded as u8 as f64;
        out[45] = impact.speed;
        out[46] = release as u8 as f64;
        out[47] = if !c.armed {
            0.
        } else if model == MAVIC {
            self.motors.speed.iter().sum::<f64>() * 25.
        } else {
            selection * 100.
        };
        put(&mut out, 48, spin * (180. / PI));
        out[51] = impact.rotor_mask as f64;
        put(&mut out, 52, alpha);
        out[55] = f.mass;
        put(&mut out, 56, f.com);
        out[59] = wind.dot(DQuat::from_rotation_y(-b.angles().y) * DVec3::NEG_X);
        out[60] = c.target_yaw.to_degrees();
        out[61] = v[30];
        out[62] = self.ailerons.travel();
        if geran && moving_panels && c.armed {
            // Use the same filtered pilot axes as the flight step, including the
            // launch transition. Tracking has no residual manual stick input.
            let axes = if tracking { DVec3::ZERO } else { c.axes };
            (out[62], out[63]) = wing::elevons(axes, out[62]);
        }
        Some(out)
    }
}
