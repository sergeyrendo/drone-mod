use glam::{DQuat, DVec3};
use kvn_native::flight::{scenario, Aircraft};

struct Run {
    engine: Aircraft,
    v: [f64; 48],
    out: [f64; 64],
}
impl Run {
    fn new(model: usize, hz: usize) -> Self {
        Self {
            engine: Aircraft::default(),
            v: scenario(model, hz),
            out: [0.; 64],
        }
    }
    fn steps(&mut self, n: usize) {
        self.steps_in(n, &[]);
    }
    fn steps_in(&mut self, n: usize, scene: &[f64]) {
        for _ in 0..n {
            self.out = self.engine.tick(&self.v, scene).expect("nonfinite flight");
            self.v[4] += 0.05;
            self.v[5..8].copy_from_slice(&self.out[31..34]);
            self.v[8..11].copy_from_slice(&self.out[..3]);
            self.v[11..15].copy_from_slice(&self.out[34..38]);
            self.v[36] = self.out[27];
            assert!((DQuat::from_slice(&self.v[11..]).length() - 1.).abs() < 1e-10);
        }
    }
    fn show(&self, s: &str) {
        println!(
            "{} {} t={:.2} pos={:.2?} v={:.2?} angles={:.1?} omega={:.2?} rpm={:.0?} W={:.1}",
            self.v[0],
            s,
            self.v[4],
            &self.v[5..8],
            &self.out[..3],
            &self.out[9..12],
            &self.out[6..9],
            &self.out[12..16],
            self.out[28]
        );
    }
}
#[test]
fn envelope() {
    for m in 0..4 {
        let mut r = Run::new(m, 200);
        r.steps(100);
        r.show("trim");
        if m != 2 {
            r.v[19] = 1.;
            r.v[15] = 1.;
            r.steps(200);
            r.show("climb");
            assert!(r.v[9] > 5.);
            r.v[19] = 0.;
            r.v[2] = if m == 1 { 5. } else { 1. };
            r.v[16] = 1.;
            r.steps(300);
            r.show("forward");
            assert!(r.v[10] > 18.);
            r.v[15] = 0.5;
            r.v[16] = 0.;
            let start = r.v[7];
            r.steps(250);
            r.show("brake");
            println!("distance {:.2}", r.v[7] - start);
        } else {
            r.v[15] = 1.;
            r.steps(300);
            r.show("cruise");
            // Unmodified Hornet covered 36.26 blocks/s in this free-flight run.
            assert!((r.v[8].hypot(r.v[10]) - 36.26 * 1.5).abs() < 1.);
            r.v[15] = 0.;
            r.steps(500);
            r.show("glide");
            assert!(r.v[9] < 0. && r.v[10] > 10.);
        }
        r.v[30] = 3.;
        r.steps(200);
        r.show("wind");
    }
}
#[test]
fn booster_climbs_then_returns_to_normal_flight() {
    for hz in [100, 200, 500] {
        let launch = |boost: f64| {
            let mut r = Run::new(5, hz);
            r.v[10] = 0.;
            r.v[15] = 0.65;
            r.v[11..15].copy_from_slice(&DQuat::from_rotation_x(-17.55_f64.to_radians()).to_array());
            for age in 0..49 {
                r.v[24] = age as f64;
                let t = ((49. - age as f64 - 0.5) / 10.).clamp(0., 1.);
                r.v[47] = boost * t * t * (3. - 2. * t);
                r.steps(1);
            }
            r
        };
        let mut lifted = launch(1.);
        let standard = launch(0.);
        assert!(lifted.v[6] > standard.v[6] + 6.);
        assert!(lifted.v[10] > 0.);
        lifted.v[47] = 0.;
        lifted.v[24] = 49.;
        lifted.steps(120);
        assert!(lifted.v[9].abs() < 0.75);
        assert!((lifted.v[10] - standard.v[10].hypot(standard.v[9])).abs() < 1.);
    }
}

#[test]
fn main_engine_runs_through_the_booster_launch() {
    for mesh in [9, 10] {
        let mut r = Run::new(5, 200);
        r.v[22] = mesh as f64;
        r.v[10] = 0.;
        r.v[15] = 0.65;
        r.v[11..15].copy_from_slice(&DQuat::from_rotation_x(-17.55_f64.to_radians()).to_array());
        if mesh == 10 {
            run_up(&mut r);
        } else {
            r.v[42] = 6800.;
        }
        for age in 0..60 {
            r.v[24] = age as f64;
            r.v[47] = if age < 39 { 1. } else { 0. };
            let before = r.out[12];
            r.steps(1);
            if mesh == 10 {
                // The jet is at most a tenth short of its cruising revs and only gains on them.
                assert!(r.out[12] > 6050. && (age > 20 || r.out[12] >= before), "jet rpm {}", r.out[12]);
                assert!(r.out[13] > 8799., "the flame went out");
            } else {
                assert!(r.out[12] > 6500., "mesh {mesh} rpm {}", r.out[12]);
            }
        }
    }
}

/// The three seconds between the start button and the booster.
fn run_up(r: &mut Run) {
    let place = (r.v[5..11].to_vec(), r.v[11..15].to_vec());
    let (mut shaft, mut lit) = (0., None);
    for age in -60..0 {
        r.v[24] = age as f64;
        r.steps(1);
        assert!(r.out[12] >= shaft, "revs dropped on the rail at {age}");
        shaft = r.out[12];
        if r.out[13] > 0. {
            lit.get_or_insert(age);
        }
        assert!(lit.is_some() || r.out[16] == 0., "thrust without a flame");
    }
    println!("lit at {lit:?}, revs at the release {shaft:.0}");
    assert!((-48..=-44).contains(&lit.unwrap()), "light-up at {lit:?}");
    assert_eq!(place, (r.v[5..11].to_vec(), r.v[11..15].to_vec()), "moved on the rail");
}

#[test]
fn jet_gathers_speed_from_its_thrust() {
    let speed = |r: &Run| DVec3::from_slice(&r.v[8..]).length() * 3.6;
    let mut r = Run::new(5, 200);
    r.v[22] = 10.;
    r.v[10] = 325. / 3.6;
    r.v[15] = 0.65;
    r.steps(300);
    let cruising = r.out[12];
    assert!((speed(&r) - 325.).abs() < 1., "cruise {}", speed(&r));
    // Full throttle: the fuel answers first, then the shaft, and the speed comes last.
    r.v[15] = 1.;
    r.steps(8);
    let share = |now: f64, from: f64, to: f64| (now - from) / (to - from);
    let (fuel, shaft, fast) = (
        r.out[14] / 8800.,
        share(r.out[12], cruising, 8800.),
        share(speed(&r), 325., 500.),
    );
    println!("after 0.4 s: fuel {fuel:.2} revs {shaft:.2} speed {fast:.2}");
    assert!(fuel > 0.9 && (0.15..0.7).contains(&shaft) && fast < 0.1);
    let mut ticks = 8;
    while speed(&r) < 480. {
        r.steps(1);
        ticks += 1;
    }
    println!("480 km/h after {:.1} s", ticks as f64 / 20.);
    assert!((90..200).contains(&ticks), "{ticks} ticks to 480 km/h");
    // A cut throttle slows the jet down without stopping the engine.
    r.steps(300);
    r.v[15] = 0.;
    r.steps(400);
    assert!((speed(&r) - 211.).abs() < 5. && r.out[13] > 8799., "idle {}", speed(&r));
}

#[test]
fn jet_slows_in_a_climb_and_gains_in_a_dive() {
    let after = |degrees: f64| {
        let mut r = Run::new(5, 200);
        r.v[22] = 10.;
        r.v[6] = 3000.;
        r.v[10] = 325. / 3.6;
        r.v[15] = 0.65;
        r.steps(200);
        r.v[25] = 1.;
        let direction = DQuat::from_rotation_x(-degrees.to_radians()) * DVec3::Z;
        for _ in 0..160 {
            r.v[26..29].copy_from_slice(&(direction * 5000.).to_array());
            r.steps(1);
        }
        println!("{degrees} deg: {:.0} km/h, revs {:.0}", DVec3::from_slice(&r.v[8..]).length() * 3.6, r.out[12]);
        (DVec3::from_slice(&r.v[8..]).length() * 3.6, r.out[12])
    };
    let (level, climb, dive) = (after(0.), after(40.), after(-60.));
    assert!((level.0 - 325.).abs() < 2.);
    assert!(climb.0 < 318. && climb.0 > 250. && climb.1 > level.1 + 100., "climb {climb:?}");
    assert!(dive.0 > 380. && dive.0 <= 500.001, "dive {dive:?}");
}

#[test]
fn imported_wings_cruise_and_limit_world_speed() {
    for (preset, mesh, cruise, max) in [
        (4, 6, 60., 160.),
        (5, 7, 60., 160.),
        (4, 8, 100., 140.),
        (5, 9, 150., 190.),
        (5, 10, 325., 500.),
    ] {
        let mut r = Run::new(preset, 200);
        r.v[22] = mesh as f64;
        r.v[10] = 0.;
        let pitch: f64 = if mesh >= 9 { -17.55 } else { -14.84 };
        r.v[11..15].copy_from_slice(&DQuat::from_rotation_x(pitch.to_radians()).to_array());
        for (power, target) in [(0.65, cruise), (1., max), (0.65, cruise), (0., cruise * 0.65)] {
            r.v[15] = power;
            // The jet has to gather its speed first.
            for _ in 0..if mesh == 10 { 420 } else { 160 } {
                r.v[24] = (r.v[4] * 20.).round();
                r.v[47] = if mesh >= 9 && r.v[24] < 40. { 1. } else { 0. };
                let before = DVec3::from_slice(&r.v[8..]).length();
                r.steps(1);
                let speed = DVec3::from_slice(&r.v[8..]).length();
                assert!(speed * 3.6 <= max + 0.001, "mesh {mesh} overspeed");
                if r.v[24] > 7. {
                    assert!((speed-before).abs() < 1.6, "mesh {mesh} acceleration jump");
                }
            }
            let start = DVec3::from_slice(&r.v[5..]);
            r.steps(20);
            let kmh = start.distance(DVec3::from_slice(&r.v[5..])) * 3.6;
            r.show("measured speed");
            assert!((kmh - target).abs() < if mesh == 10 { 2. } else { 0.5 }, "mesh {mesh} moved at {kmh}, expected {target}");
            assert!(r.v[9].abs() < 1.5, "mesh {mesh} unstable level flight");
        }
    }
}

#[test]
fn x_wings_leave_the_rail_hold_speed_slow_down_and_glide() {
    for (model, min, max) in [(4, 27., 60.), (5, 25.5, 55.5)] {
        let mut r = Run::new(model, 200);
        r.v[10] = 0.;
        r.v[15] = 0.65;
        r.v[11..15].copy_from_slice(&DQuat::from_rotation_x(-14.84_f64.to_radians()).to_array());
        for age in 0..=7 {
            r.v[24] = age as f64;
            r.steps(1);
        }
        r.show("takeoff");
        assert!(r.v[6] > 100.5 && r.v[9] > 2. && r.v[10] > 17.);
        r.steps(120);
        r.show("cruise");
        let cruise = min + 0.65 * (max - min);
        assert!((r.v[10] - cruise).abs() < 0.2 && r.v[9].abs() < 0.75);
        assert_eq!(r.out[47], 65.);
        r.v[15] = 1.;
        r.steps(1);
        assert!(r.v[10] > cruise && r.v[10] < cruise + 1.);
        r.steps(120);
        r.show("maximum");
        assert!((r.v[8].hypot(r.v[10]) - max).abs() < 0.2 && r.v[9].abs() < 0.75);
        assert!(r.v[8].abs() < 0.1, "uncommanded turn in still air");
        r.v[15] = 0.;
        r.steps(100);
        r.show("minimum");
        assert!((r.v[10] - min).abs() < 0.2 && r.v[9].abs() < 0.75);
        r.v[3] = 0.;
        r.steps(450);
        r.show("glide");
        assert!(r.v[9] < 0. && r.v[10] > 10.);
    }
}

#[test]
fn x_wings_observe_straight_and_take_side_waypoints() {
    for model in [4, 5] {
        let mut r = Run::new(model, 200);
        r.v[15] = 0.65;
        r.v[30] = 2.;
        r.steps(100);
        r.v[2] = 1.;
        r.v[16..19].fill(1.);
        let heading = r.out[10];
        let height = r.v[6];
        r.steps(80);
        assert!((r.out[10] - heading).abs() < 0.5 && (r.v[6] - height).abs() < 1.);
        r.v[16..19].fill(0.);
        r.v[2] = 0.;
        r.v[25] = 1.;
        let point = DVec3::from_slice(&r.v[5..]) + DVec3::new(145., -23., -2.);
        let mut nearest = f64::INFINITY;
        for _ in 0..180 {
            let delta = point - DVec3::from_slice(&r.v[5..]);
            nearest = nearest.min(delta.length());
            if nearest < 2. {
                break;
            }
            r.v[26..29].copy_from_slice(&delta.to_array());
            r.steps(1);
            assert_eq!(
                r.out[46], 0.,
                "model {model}, offset before tick {delta:?}, nearest {nearest}"
            );
        }
        assert!(
            nearest < 2.,
            "model {model} missed the side waypoint by {nearest}"
        );
    }
}

#[test]
fn camera_wings_ease_into_a_turn_only_after_confirmation() {
    for model in [4, 5] {
        for marker in [1., 2.] {
            let mut r = Run::new(model, 200);
            r.steps(100);
            r.v[2] = 1.;
            r.v[25] = marker;
            r.v[26..29].copy_from_slice(&[35., 0., 0.]);
            for _ in 0..2 {
                let before = r.out[10];
                r.steps(20);
                assert!((r.out[10] - before).abs() < 0.2);
                r.v[2] = 0.;
                let start = r.out[10];
                r.steps(1);
                let first = (r.out[10] - start).abs();
                assert!(first < 0.25, "first step {first}");
                r.steps(5);
                let turning = r.out[10];
                r.steps(1);
                let later = (r.out[10] - turning).abs();
                assert!(later > first && later < 6.);
                r.v[2] = 1.;
            }
        }
    }
}

#[test]
fn x_wings_bank_toward_moving_marker() {
    for model in [4, 5] {
        for (side, speed) in [(-1., 0.65), (1., 0.65), (-1., 1.), (1., 1.)] {
            let mut r = Run::new(model, 200);
            r.v[15] = speed;
            r.v[30] = 2.2;
            r.steps(100);
            let mut marker = DVec3::from_slice(&r.v[5..]) + DVec3::new(-side * 42., -28., 83.);
            r.v[25] = 2.;
            let mut nearest = f64::INFINITY;
            for tick in 0..120 {
                let delta = marker - DVec3::from_slice(&r.v[5..]);
                nearest = nearest.min(delta.length());
                if nearest < 2. {
                    break;
                }
                r.v[26..29].copy_from_slice(&delta.to_array());
                r.steps(1);
                marker.x += 0.09 * side;
                if tick == 10 {
                    r.show("turn");
                    assert!(r.out[11] * side > 12. && r.v[9] < 0.);
                }
            }
            assert!(nearest < 2., "model {model} missed by {nearest} blocks");
        }
    }
}

#[test]
fn large_coordinates_and_frequencies() {
    for model in 0..6 {
        let mut baseline = DVec3::ZERO;
        for hz in [1000, 500, 400, 200, 100] {
            let mut r = Run::new(model, hz);
            r.v[5] = 29000000.;
            r.v[30] = 2.;
            r.v[16] = 0.08;
            r.steps(40);
            let pos = DVec3::from_slice(&r.v[5..]);
            if hz == 1000 {
                baseline = pos;
            }
            println!("{model} {hz} deviation {:.5}", pos.distance(baseline));
            assert!(pos.distance(baseline) < 0.1);
        }
    }
}
#[test]
fn engines_off_and_inertia() {
    for m in 0..6 {
        let mut r = Run::new(m, 200);
        r.v[3] = 0.;
        r.v[10] = 0.;
        r.steps(1);
        assert!((r.out[1] + 0.4905).abs() < 0.005 && r.out[16] == 0.);
        r.v[10] = 12.;
        r.v[12] = 1.;
        r.v[14] = 0.;
        r.steps(1);
        assert!(r.out[2] > 10.);
    }
}
#[test]
fn long_run() {
    for model in 0..6 {
        let mut r = Run::new(model, 200);
        r.v[30] = 1.7;
        r.steps(12000);
        r.show("600s");
        assert!(r.out[27] < 1. && r.out[27] >= 0.);
    }
}
#[test]
fn acro_continuous_rotation() {
    for m in [0, 3] {
        let mut r = Run::new(m, 200);
        r.steps(20);
        r.v[18] = 1.;
        let mut spin = 0.;
        for _ in 0..60 {
            r.steps(1);
            spin += r.out[50];
        }
        r.show("flip");
        assert!(spin > 360.);
    }
}
#[test]
fn tx12_releases_sticks() {
    let mut r = Run::new(0, 200);
    r.v[30] = 2.2;
    for t in 0..62 {
        if t < 12 {
            r.v[15] += 0.01;
            r.v[16] = 0.6 / 18.;
            r.v[17] = 1.;
            r.v[18] = -0.5 / 18.;
        } else {
            r.v[16..19].fill(0.);
        }
        r.steps(1);
        if t % 5 == 1 {
            r.show("TX12");
        }
    }
    assert!(r.v[6] > 100.);
}
#[test]
fn mavic_hover_sport_and_payload() {
    let mut empty = Run::new(1, 200);
    let mut full = Run::new(1, 200);
    full.v[22] = 1023.;
    for r in [&mut empty, &mut full] {
        r.v[30] = 2.;
        r.steps(250);
        r.show("hold");
        assert!((r.v[6] - 100.).abs() < 0.3);
        assert!(r.v[5].hypot(r.v[7]) < 0.7);
    }
    assert!(full.out[55] > empty.out[55] && full.out[28] > empty.out[28]);
    empty.v[30] = 0.;
    empty.v[2] = 5.;
    empty.v[16] = 1.;
    empty.steps(300);
    assert!((empty.v[10] - 21.).abs() < 0.6);
    empty.v[16] = -1.;
    let z = empty.v[7];
    empty.steps(150);
    assert!(empty.v[10] < -5. && empty.v[7] > z - 100.);
}
#[test]
fn roll_and_pitch_can_be_recovered() {
    for m in [0, 3] {
        let mut r = Run::new(m, 200);
        r.v[11..15].copy_from_slice(&DQuat::from_rotation_x(2.4).to_array());
        r.v[2] = 1.;
        r.steps(150);
        r.show("recover");
        assert!((DQuat::from_slice(&r.v[11..]) * DVec3::Y).y > 0.995);
    }
}
#[test]
fn turns_pass_90_180_360() {
    for m in 0..4 {
        let mut r = Run::new(m, 200);
        r.steps(100);
        if m == 2 {
            r.v[18] = 0.7;
        } else {
            r.v[17] = 0.75;
        }
        let mut last = r.out[10];
        let mut sum = 0.;
        let mut threshold = 90.;
        for _ in 0..1600 {
            r.steps(1);
            r.v[23] = r.out[60];
            sum += (r.out[10] - last + 180.).rem_euclid(360.) - 180.;
            last = r.out[10];
            if sum >= threshold {
                r.show("turn");
                threshold *= 2.;
            }
            if threshold > 360. {
                break;
            }
        }
        assert!(sum >= 360., "model {m}, yaw {sum}");
    }
}
#[test]
fn mavic_reference_speeds() {
    for sport in [false, true] {
        let mut r = Run::new(1, 200);
        r.v[2] = if sport { 5. } else { 4. };
        r.v[19] = 1.;
        r.steps(300);
        r.show("Mavic ascent");
        assert!((r.v[9] - if sport { 8. } else { 6. }).abs() < 1.0);
        r.v[19] = -1.;
        r.steps(300);
        r.show("Mavic descent");
        assert!((r.v[9] + 6.).abs() < 1.);
        r.v[19] = 0.;
        r.v[16] = 1.;
        r.steps(400);
        r.show("Mavic speed");
        assert!((r.v[10] - if sport { 21. } else { 15. }).abs() < 0.6);
    }
}
#[test]
fn reject_invalid_without_poisoning_state() {
    let mut a = Aircraft::default();
    let v = scenario(3, 200);
    let mut bad = v;
    for x in [f64::INFINITY, f64::NAN, f64::NEG_INFINITY] {
        bad[15] = x;
        assert!(a.tick(&bad, &[]).is_none());
    }
    assert_eq!(a.tick(&v, &[]), Aircraft::default().tick(&v, &[]));
}

#[test]
fn all_swift_loads_change_mass_and_lift_response() {
    let mut previous = f64::INFINITY;
    for kg in [0., 0.065, 0.070, 0.080, 0.085, 0.090, 0.095, 0.100, 0.110] {
        let mut r = Run::new(3, 200);
        r.v[21] = kg;
        r.v[15] = 1.;
        r.steps(10);
        assert!((r.out[55] - 1.20 - kg).abs() < 1e-8);
        if kg > 0. {
            assert!(r.out[57] < 0. && r.out[58] > 0.);
        }
        assert!(r.out[1] < previous);
        previous = r.out[1];
    }
}

#[test]
fn replay_at_several_frame_rates_and_tick_schedules() {
    // Sample one complete input trace with different render grouping. An
    // overloaded server advances simulation time only when it runs a tick.
    for m in 0..4 {
        let trace = |fps: usize, tps: usize| {
            let mut r = Run::new(m, 200);
            for frame in 1..=fps * 120 / tps {
                for tick in (frame - 1) * tps / fps..frame * tps / fps {
                    r.v[16] = if tick < 30 { 0.15 } else { 0. };
                    r.steps(1);
                }
            }
            r.out
        };
        let expected = trace(60, 20);
        for fps in [30, 60, 120, 144, 240] {
            for tps in [10, 15, 20] {
                assert_eq!(trace(fps, tps), expected);
            }
        }
    }
}

#[test]
fn legacy_horizon_packets_fall_back_to_acro() {
    for model in [0, 3] {
        let mut r = Run::new(model, 200);
        r.v[2] = 2.;
        r.steps(1);
        assert_eq!(r.out[30], 0.);
    }
}

#[test]
fn fpv_short_tap_and_sustained_roll() {
    for (model, rate) in [(0, 400.), (3, 440.)] {
        for hz in [100, 200, 400, 500, 1000] {
            let mut r = Run::new(model, hz);
            r.steps(40);
            r.v[18] = 1.;
            r.steps(1);
            r.v[18] = 0.;
            r.steps(20);
            let bank = r.out[11].abs();
            assert!((2.0..10.0).contains(&bank), "tap rotated {bank} degrees");
            r.v[18] = -1.;
            r.steps(20);
            let speed = r.out[8].to_degrees();
            println!("model {model} at {hz} Hz: tap {bank:.2} deg, held {speed:.1} deg/s");
            assert!((speed + rate).abs() < rate * 0.1);
        }
    }
}

#[test]
fn swift_keeps_pitch_and_roll_after_stick_release() {
    for hz in [100, 200, 400, 500, 1000] {
        for (pitch, roll) in [(0.2, 0.), (0., -0.2), (-0.2, 0.2)] {
            let mut r = Run::new(3, hz);
            r.steps(40);
            r.v[16] = pitch;
            r.v[18] = roll;
            r.steps(8);
            r.v[16..19].fill(0.);
            r.steps(20); // Let the rate controller stop the rotation.
            let up = DQuat::from_slice(&r.v[11..15]) * DVec3::Y;
            assert!(up.y < 20_f64.to_radians().cos());
            r.steps(60);
            let held = DQuat::from_slice(&r.v[11..15]) * DVec3::Y;
            assert_eq!(r.out[30], 0.);
            assert!(
                held.dot(up) > 2_f64.to_radians().cos(),
                "{hz} Hz: {up} -> {held}"
            );
        }
    }
}

#[test]
fn low_recovery_and_swift_only_bank_compensation() {
    let pad = [
        1., 1., 0.1, 0., 0., 0., 0., 0., 0., 1., 0.14, 0.1, 0.14, 0., -30., -1., -30., 30., 0.,
        30., 0.,
    ];
    for model in [0, 3] {
        for hz in [100, 200, 500] {
            let mut r = Run::new(model, hz);
            r.v[2] = 1.;
            // Spin up to hover before beginning the near-surface pass.
            r.steps(100);
            r.v[6] = 0.45;
            r.v[9] = -0.75;
            r.v[15] = 0.65;
            r.steps_in(10, &pad);
            assert!(r.v[9] > 0. && r.out[44] == 0. && r.v[6] > 0.25);
            let mut r = Run::new(model, hz);
            r.v[2] = 1.;
            r.steps(100);
            r.v[6] = 0.55;
            r.v[9] = 0.;
            r.v[15] = 0.5;
            r.v[18] = 0.32;
            r.steps_in(30, &pad);
            assert!(r.out[44] == 0. && r.v[8].abs() > 1.);
            // Only Swift adds collective to offset bank at mid-stick.
            if model == 3 {
                assert!(r.v[6] > 0.4);
            } else {
                assert!(r.v[6] < 0.4);
            }
        }
    }
}

#[test]
fn vertical_takeoff_hover_and_touchdown() {
    // A flat landing pad and a symmetric test hull. The GameTests exercise
    // the actual Minecraft parts. Here only the pilot's sticks may change.
    let pad = [
        1., 1., 0.1, 0., 0., 0., 0., 0., 0., 1., 0.14, 0.1, 0.14, 0., -3., -1., -3., 3., 0., 3., 0.,
    ];
    for model in [0, 1, 3] {
        let mut r = Run::new(model, 200);
        r.v[6] = 0.;
        let mut landed = false;
        for tick in 0..400 {
            let climb = if tick < 60 {
                1.
            } else if tick < 160 {
                0.
            } else {
                -0.75
            };
            if model == 1 {
                r.v[19] = climb / 6.;
            } else {
                // Simulated FPV pilot feathers the throttle using the variometer.
                let error = climb - r.v[9];
                r.v[15] = (0.5 + error * if error > 0. { 0.06 } else { 0.2 }).clamp(0., 1.);
            }
            r.steps_in(1, &pad);
            assert!(r.v[6] >= -0.001);
            if tick == 159 {
                r.show("takeoff/hover");
                assert!(r.v[6] > 1. && r.v[9].abs() < 0.1 && r.out[44] == 0.);
            }
            if tick >= 160 && r.out[44] != 0. {
                r.show("landing");
                assert!(r.out[45] < 1.5 && r.out[51] == 0.);
                r.v[3] = 0.;
                r.steps_in(100, &pad);
                assert!(r.v[6].abs() < 0.001 && r.v[9].abs() < 0.001);
                landed = true;
                break;
            }
        }
        assert!(landed, "failed to land model {model}");
    }
}

#[test]
fn gerans_hold_straight_and_ease_each_new_click() {
    for mesh in [9., 10.] {
        let mut r = Run::new(5, 200);
        r.v[22] = mesh;
        r.v[15] = 1.;
        r.v[30] = 8.;
        r.steps(140);
        assert!(r.v[5].abs() < 0.15, "side drift {}", r.v[5]);
        r.v[17] = 1.;
        r.v[18] = 0.68;
        r.steps(4);
        let entry = r.out[11].abs();
        r.steps(16);
        // Weight: the bank builds up over about a second.
        assert!(entry < 0.3 * r.out[11].abs(), "snaps into the turn {entry} {}", r.out[11]);
        r.v[17] = 0.;
        r.v[18] = 0.;
        r.steps(90);
        let heading = r.out[10];
        r.steps(60);
        assert!((r.out[10]-heading).abs() < 1., "wandering after turn");
        r.v[25] = 1.;
        for side in [1., -1.] {
            let target = DVec3::from_slice(&r.v[5..]) + DVec3::new(side*500., 0., 700.);
            let mut carried = None;
            for tick in 0..19 {
                let offset = target - DVec3::from_slice(&r.v[5..]);
                r.v[26..29].copy_from_slice(&offset.to_array());
                let before = r.out[10];
                r.steps(1);
                let delta = (r.out[10]-before).abs();
                if mesh == 10. {
                    // The jet carries its turn over to the new mark and changes it gradually.
                    let rate = r.out[10] - before;
                    let change = (rate - carried.unwrap_or(rate)).abs();
                    carried = Some(rate);
                    assert!(delta < 2.5 && change < 0.4, "step {tick} delta {delta} change {change}");
                } else {
                    assert!(delta < if tick==0 { 0.15 } else { 1.6 }, "step {tick} delta {delta}");
                }
                if tick==18 { assert!(delta>0.6, "sluggish {delta}"); }
            }
        }
    }
}

#[test]
fn jet_rolls_gradually_into_a_turn_and_reaches_every_mark() {
    for setting in [0., 0.65, 0.8, 1.] {
        for distance in [60., 100., 150., 250., 400., 600.] {
            for angle in [0f64, 10., 30., 60., 90., -90., 120., 150., 175.] {
                let mut r = Run::new(5, 200);
                r.v[22] = 10.;
                r.v[15] = setting;
                r.v[6] = 200.;
                r.steps(140);
                r.v[25] = 1.;
                let (sin, cos) = angle.to_radians().sin_cos();
                let target = DVec3::from_slice(&r.v[5..]) + DVec3::new(sin, 0., cos) * distance - DVec3::Y * 50.;
                let (mut yaw, mut rate, mut ticks) = (r.out[10], 0., 0);
                while r.out[46] == 0. {
                    let offset = target - DVec3::from_slice(&r.v[5..]);
                    r.v[26..29].copy_from_slice(&offset.to_array());
                    r.steps(1);
                    ticks += 1;
                    let turned = (r.out[10] - yaw + 540.).rem_euclid(360.) - 180.;
                    // Inertia: the turn changes slowly, except for the last corrections. A mark
                    // right beside the aircraft needs a quicker start.
                    if offset.length() > 120. {
                        let limit = if distance > 200. { 0.5 } else { 0.7 };
                        assert!((turned - rate).abs() < limit, "jerk {} at tick {ticks}", turned - rate);
                    }
                    (yaw, rate) = (r.out[10], turned);
                    assert!(ticks < 700, "circles a mark {distance} away at {angle}, thrust {setting}");
                }
            }
        }
    }
}

#[test]
fn gerans_follow_the_mouse_without_swinging_past_it() {
    // The same pursuit as WingControls.follow on the client, one step per tick.
    for mesh in [9., 10.] {
        for (side, angle) in [(1., 50.), (-1., 50.), (1., 12.), (-1., 12.)] {
            let mut r = Run::new(5, 200);
            r.v[22] = mesh;
            r.v[15] = 0.65;
            r.steps(140);
            let wanted = r.out[10] + side * angle;
            let (mut last, mut bank) = (r.out[10], 0.);
            let (mut past, mut reached) = (0f64, 0);
            for tick in 0..240 {
                let yaw = r.out[10];
                let error = (wanted - yaw) * side;
                past = past.max(-error);
                if reached == 0 && error < 3. {
                    reached = tick;
                }
                let (damping, ease) = if mesh == 10. { (9., 18.) } else { (7., 11.) };
                let demand = (((wanted - yaw) - (yaw - last) * damping) / ease).clamp(-1., 1.);
                last = yaw;
                bank += (demand - bank) * 0.4;
                r.v[17] = bank;
                r.v[18] = bank * 0.68;
                r.steps(1);
            }
            println!("mesh {mesh} side {side} angle {angle} reached {reached} past {past:.1} left {:.2}", wanted - r.out[10]);
            let limit = if angle > 20. { 110 } else { 45 };
            assert!(reached > 15 && reached < limit, "turn took {reached}");
            assert!(past < 2., "swung past by {past}");
            assert!((wanted - r.out[10]).abs() < 1.5);
        }
    }
}

// Keep the order of fall.rs and FallPattern.java.
const PATTERNS: [&str; 8] = ["dive", "spiral", "spin", "flat", "roll", "tumble", "leaf", "zoom"];

#[test]
fn every_wing_comes_down_in_every_fall_pattern() {
    // Cruise of every mesh, and a target that hung still until it was hit.
    for (model, mesh, speed) in [
        (2, 2., 30.),
        (4, 4., 30.),
        (5, 5., 28.),
        (4, 6., 17.),
        (5, 9., 42.),
        (5, 10., 90.),
        (5, 10., 0.),
    ] {
        for (i, name) in PATTERNS.iter().enumerate() {
            let fall = |side: i32| {
                let mut r = Run::new(model, 200);
                r.v[3] = 0.;
                r.v[6] = 1000.;
                r.v[10] = speed;
                r.v[15] = 0.;
                r.v[20] = (16 | (i as i32) << 5 | side << 8 | 1 << 9) as f64;
                r.v[22] = mesh;
                r.v[30] = 0.;
                let (mut spin, mut roll, mut high) = (DVec3::ZERO, 0_f64, 0_f64);
                for _ in 0..200 {
                    r.steps(1);
                    spin = spin.max(DVec3::from_slice(&r.out[6..9]).abs());
                    roll += r.out[8] * 0.05;
                    high = high.max(r.v[6] - 1000.);
                }
                println!("{name:7} mesh {mesh} from {speed} m/s: up {high:.0} down {:.0} v={:.0?} nose {:.0} turns {:.1} spin {spin:.1?}",
                    1000. - r.v[6], &r.out[..3], r.out[9], roll / std::f64::consts::TAU);
                (r, spin, roll)
            };
            let (right, spin, roll) = fall(0);
            let (left, _, back) = fall(1);
            assert!(right.v[6] < 960., "{name} mesh {mesh} stayed at {}", right.v[6]);
            assert!(right.v[9] < -8. && left.v[6] < 960.);
            assert!((roll + back).abs() < 0.2, "{name} is not mirrored: {roll} {back}");
            if *name == "roll" {
                assert!(roll > 6. && spin.z > 1.5 + 0.06 * speed, "{name} mesh {mesh} rolled {roll}");
            }
        }
    }
}

#[test]
fn shot_down_aircraft_dive_and_gain_speed() {
    for (model, mesh, cruise) in [(4, 4., 30.), (4, 6., 17.), (5, 9., 42.), (5, 10., 90.)] {
        for (i, name) in PATTERNS.iter().enumerate().filter(|(_, n)| ["dive", "spiral", "roll"].contains(n)) {
            for (height, vigour) in [(60., 0), (60., 3), (150., 0), (150., 3)] {
                let mut r = Run::new(model, 200);
                r.v[3] = 0.;
                r.v[6] = 1000.;
                r.v[10] = cruise;
                r.v[15] = 0.;
                r.v[20] = (16 | (i as i32) << 5 | vigour << 9) as f64;
                r.v[22] = mesh;
                r.v[30] = 0.;
                let mut ticks = 0;
                while r.v[6] > 1000. - height {
                    r.steps(1);
                    ticks += 1;
                    assert!(ticks < 200 && r.v[6] < 1002., "{name} mesh {mesh} floats");
                }
                let v = DVec3::from_slice(&r.out[..3]);
                let angle = (-v.y).atan2(v.x.hypot(v.z)).to_degrees();
                println!("{name:7} mesh {mesh} from {height} blocks: {:.1} s, {:.0} blocks on, {:.0} m/s at {angle:.0} deg, nose {:.0}",
                    ticks as f64 * 0.05, r.v[5].hypot(r.v[7]), v.length(), r.out[9]);
                let steep = if height < 100. { 28. } else { 45. };
                assert!(angle > steep && v.length() > 0.9 * cruise, "{name} mesh {mesh} only drops: {v}");
            }
        }
    }
}

#[test]
fn jet_turns_like_a_heavy_aircraft() {
    // Heading after 10 and 20 ticks of full bank, and the settled rate in degrees per second.
    let turn = |mesh: f64| {
        let mut r = Run::new(5, 200);
        r.v[22] = mesh;
        r.v[15] = 0.65;
        r.steps(200);
        r.v[17] = 1.;
        r.v[18] = 0.68;
        r.steps(10);
        let early = r.out[10].abs();
        r.steps(10);
        let later = r.out[10].abs();
        r.steps(60);
        let before = r.out[10];
        r.steps(1);
        (early, later, (r.out[10] - before).abs() * 20.)
    };
    let (_, _, propeller) = turn(9.);
    let (early, later, jet) = turn(10.);
    println!("jet {early:.1} {later:.1} rate {jet:.1}, propeller rate {propeller:.1}");
    assert!(early < 5. && later < 17., "snaps into the turn {early} {later}");
    assert!((1.4..1.9).contains(&(jet / propeller)), "{jet} against {propeller}");
}
