//! How a fixed wing comes down after it was shot. The game picks one of several
//! patterns from the hit and the airspeed, and this module turns it into body rates.
//! Lift, drag and gravity stay with the ordinary wing model.
use super::{
    profile::Frame,
    rigid_body::{Body, RHO},
};
use glam::DVec3;

/// Bits of the damage mask above the four rotors. Keep in sync with FallPattern.java.
const SHOT_DOWN: i32 = 16;

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Pattern {
    /// The nose drops in an arc into a steep dive, and the speed builds up.
    Dive,
    /// A banked dive along a wide helix.
    Spiral,
    /// Steep tailspin of a stalled wing.
    Spin,
    /// Level attitude, turning about the vertical axis.
    FlatSpin,
    /// Fast rolls around the flight path. The airflow drives them.
    Roll,
    /// End over end, nose first.
    Tumble,
    /// Rocks from side to side and slips down.
    Leaf,
    /// Pulls up until the speed is gone, then drops the nose and dives.
    Zoom,
}
use Pattern::*;
const PATTERNS: [Pattern; 8] = [Dive, Spiral, Spin, FlatSpin, Roll, Tumble, Leaf, Zoom];

#[derive(Clone, Copy, Debug)]
pub struct Fall {
    pattern: Pattern,
    /// 1 to the right, -1 to the left.
    side: f64,
    vigour: f64,
}

/// What the pattern has to remember between two ticks.
#[derive(Clone, Copy, Default)]
pub struct Course {
    age: f64,
    stalled: bool,
    /// When the nose began to drop.
    dive: f64,
}

impl Fall {
    pub fn from_mask(mask: i32) -> Option<Self> {
        (mask & SHOT_DOWN != 0).then(|| Self {
            pattern: PATTERNS[(mask >> 5 & 7) as usize],
            side: if mask & 256 == 0 { 1. } else { -1. },
            vigour: 0.8 + 0.15 * (mask >> 9 & 3) as f64,
        })
    }

    /// The patterns that end nose first at a high speed.
    pub fn dives(self) -> bool {
        matches!(self.pattern, Dive | Spiral | Roll | Zoom)
    }

    /// Torque that carries the aircraft through its pattern.
    pub fn torque(self, course: &mut Course, b: &Body, f: &Frame, air: DVec3, dt: f64) -> DVec3 {
        let Self { side, vigour, .. } = self;
        course.age += dt;
        let t = course.age;
        let speed = air.length();
        if self.pattern == Zoom && (speed < 15. || t > 0.4 + 22. / speed) {
            if !course.stalled {
                course.dive = t;
            }
            course.stalled = true;
        }
        let pattern = if course.stalled { Dive } else { self.pattern };
        // Without its controls the aircraft noses over gradually and steepens all the way down.
        let drop = 1. - (-(t - course.dive) / 1.5).exp();
        let steep = 1.02 + 0.5 * (vigour - 0.8);
        let angles = b.angles();
        // Yaw about the world's vertical axis, in the direction of the bank.
        let turn = |rate: f64, limit: f64| -DVec3::Y * side * vigour * rate.min(limit);
        let roll = |bank: f64| DVec3::Z * ((bank - angles.z) * 2.6).clamp(-2., 2.);
        let (world, body) = match pattern {
            Dive => (
                nose(b, 0.17 + steep * drop, 0.9) + turn(0.09, 0.2),
                roll(0.4 * side * drop),
            ),
            Spiral => (
                nose(b, 0.17 + 1.05 * drop, 0.9) + turn((0.4 + 0.009 * speed) * drop, 1.3),
                roll(0.8 * side),
            ),
            Spin => (nose(b, 1.15, 1.6) + turn(2.4 + 0.035 * speed, 5.), roll(0.45 * side)),
            FlatSpin => (nose(b, 0.32, 1.3) + turn(3.2 + 0.045 * speed, 6.), roll(0.12 * side)),
            Roll => {
                let path = b.velocity;
                let descent = (-path.y).atan2(path.x.hypot(path.z)) + 0.32;
                let rate = vigour * (1.6 + 0.115 * speed).min(11.);
                (nose(b, descent.clamp(0.1, 1.3), 1.), DVec3::Z * side * rate)
            }
            Tumble => {
                let rate = vigour * (2.2 + 0.065 * speed).min(7.);
                (DVec3::ZERO, DVec3::new(rate, 0., 0.7 * side))
            }
            Leaf => (
                nose(b, 0.45 + 0.3 * (3.8 * vigour * t).cos(), 1.3) + turn(0.45, 1.),
                roll(1.05 * side * (1.9 * vigour * t).sin()),
            ),
            Zoom => (nose(b, -0.75, 1.15), roll(0.35 * side)),
        };
        let wanted = b.q.conjugate() * world + body;
        // Even a hanging target leaves its place, but the airflow makes it quick.
        let pressure = 0.5 * RHO * speed * speed * f.spec.wing.map_or(0., |w| w.area);
        let authority = 0.35 + 0.65 * pressure / (pressure + 95.);
        let mut acceleration = (wanted - b.omega) * 5.;
        if pattern == Roll {
            // Seen from the rolling aircraft the dive turns round. Without this lead it would lag and go sideways.
            acceleration -= b.omega.cross(b.q.conjugate() * world);
        }
        let acceleration = (acceleration * authority).clamp_length_max(18.);
        f.inertia * acceleration + b.omega.cross(f.inertia * b.omega)
    }
}

/// World rates that bring the nose to an angle below the horizon, regardless of the roll.
fn nose(b: &Body, below: f64, limit: f64) -> DVec3 {
    let forward = b.q * DVec3::Z;
    let flat = DVec3::new(forward.x, 0., forward.z);
    let heading = if flat.length_squared() > 0.01 {
        flat.normalize()
    } else {
        DVec3::new(b.velocity.x, 0., b.velocity.z).normalize_or(DVec3::Z)
    };
    let goal = heading * below.cos() - DVec3::Y * below.sin();
    let axis = forward.cross(goal).normalize_or(b.q * DVec3::X);
    axis * (forward.angle_between(goal) * 2.6).min(limit)
}
