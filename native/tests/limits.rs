//! Reproducible free-air performance measurements. 200 Hz, still air, fresh
//! battery per trial, no cargo. Only the initial attitude is set externally.
use glam::{DQuat, DVec3};
use kvn_native::flight::{scenario, Aircraft};

struct Trial {
    craft: Aircraft,
    input: [f64; 48],
}

impl Trial {
    fn new(model: usize) -> Self {
        let mut input = scenario(model, 200);
        input[15] = 1.;
        Self {
            craft: Aircraft::default(),
            input,
        }
    }

    fn advance(&mut self, ticks: usize) {
        for _ in 0..ticks {
            let out = self.craft.tick(&self.input, &[]).expect("invalid flight");
            self.input[4] += 0.05;
            self.input[5..8].copy_from_slice(&out[31..34]);
            self.input[8..11].copy_from_slice(&out[..3]);
            self.input[11..15].copy_from_slice(&out[34..38]);
            self.input[36] = out[27];
            assert!(out[27] > 0.);
        }
    }

    fn pos(&self) -> DVec3 {
        DVec3::from_slice(&self.input[5..8])
    }
    fn vel(&self) -> DVec3 {
        DVec3::from_slice(&self.input[8..11])
    }

    // Measure displacement over the last four seconds and the change in
    // velocity across that window, so a transient peak cannot pass for trim.
    fn steady(&mut self) -> (DVec3, f64) {
        self.advance(320);
        let (p, v) = (self.pos(), self.vel());
        self.advance(80);
        ((self.pos() - p) / 4., self.vel().distance(v))
    }
}

fn cruise(model: usize, degrees: f64) -> (Trial, DVec3, f64) {
    let mut t = Trial::new(model);
    t.input[11..15].copy_from_slice(&DQuat::from_rotation_x(degrees.to_radians()).to_array());
    let (speed, drift) = t.steady();
    (t, speed, drift)
}

#[test]
fn fpv_full_power_level_and_reverse_braking() {
    for (model, name) in [(0, "KVN"), (3, "Swift")] {
        // Full-throttle ACRO with centred rate sticks. Find the steepest
        // forward pitch giving non-negative vertical velocity at 20 seconds.
        let (mut low, mut high) = (0., 89.);
        for _ in 0..17 {
            let pitch = (low + high) / 2.;
            let (run, _, _) = cruise(model, pitch);
            if run.vel().y >= 0. {
                low = pitch;
            } else {
                high = pitch;
            }
        }
        let (mut run, speed, drift) = cruise(model, low);
        println!("{name} full throttle, pitch={low:.4} deg, speed={:.3} m/s ({:.2} km/h), climb={:.5} m/s, delta_v={drift:.5} m/s", speed.z, speed.z*3.6, speed.y);
        assert!(speed.z > 10. && (0.0..0.03).contains(&speed.y) && drift < 0.1);

        // Continue the same run in ANGLE with full rear stick and throttle.
        // This arrests forward motion, not vertical motion. Resolve the first
        // zero crossing between ticks by integrating linearly changing speed.
        run.input[2] = 1.;
        run.input[16] = -1.;
        let start = run.pos();
        let mut stopped = false;
        for tick in 0..120 {
            let (p, v) = (run.pos(), run.vel());
            run.advance(1);
            let next = run.vel();
            if next.z <= 0. {
                let f = v.z / (v.z - next.z);
                let time = (tick as f64 + f) * 0.05;
                let delta = p - start + (v + v.lerp(next, f)) * (0.025 * f);
                println!(
                    "{name} reverse ANGLE: {time:.3} s, {:.3} m forward, altitude change={:+.3} m",
                    delta.z, delta.y
                );
                assert!(time > 0.1 && delta.z > 0.);
                stopped = true;
                break;
            }
        }
        assert!(stopped, "{name} did not reverse");
    }
}

#[test]
fn hornet_sustained_climb() {
    // Compare steady full-power climbs at a range of fixed pitch inputs.
    // Start from the scenario's 22 m/s release speed with the rail inactive.
    let mut best = (0., DVec3::ZERO, 0.);
    for i in 1..=35 {
        let mut run = Trial::new(2);
        let pitch = -(i as f64) * 0.01;
        run.input[16] = pitch;
        // Allow 60 s for the slow airspeed transient to settle. Project onto
        // vertical and horizontal speeds to exclude heading changes.
        run.advance(1200);
        let project = |v: DVec3| DVec3::new(0., v.y, v.x.hypot(v.z));
        let start = project(run.vel());
        let mut speed = DVec3::ZERO;
        let mut drift = 0.0_f64;
        for _ in 0..80 {
            run.advance(1);
            let projected = project(run.vel());
            speed += projected / 80.;
            drift = drift.max(projected.distance(start));
        }
        if speed.z > 14. && drift < 0.1 && speed.y > best.1.y {
            best = (pitch, speed, drift);
        }
    }
    let (pitch, speed, drift) = best;
    println!("Hornet sustained climb, pitch stick={pitch:.2}, climb={:.3} m/s, horizontal={:.3} m/s, delta_v={drift:.5} m/s",speed.y,speed.x.hypot(speed.z));
    assert!(speed.y > 1.);
}
