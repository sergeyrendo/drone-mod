//! Compound oriented airframe vs. static Minecraft voxel shapes.
//! See FlightContacts.java for the packed, tick-scoped snapshot. All distances in
//! metres; velocity in world m/s, angular velocity and inertia in principal axes.
use crate::taper::{self, PLANES};
use glam::{DQuat, DVec3 as V};

const PART: usize = 11;
const BLOCK: usize = 7;
// The last value of a part holds its rotor bits below this radix and above it the
// one-based index of a wedge. Those follow the blocks.
const WEDGE: i32 = 16;
const WORLD: [V; 3] = [V::X, V::Y, V::Z];
const SKIN: f64 = 1e-7;
// Keep nearly coplanar feet in one support polygon despite integration error,
// without expanding the swept hull or applying restitution at a distance.
const SUPPORT_SLOP: f64 = 0.0005;
const MAX_POINTS: usize = 32;

#[derive(Default, Debug, Clone, Copy)]
pub struct Impact {
    pub horizontal: bool,
    pub vertical: bool,
    pub grounded: bool,
    /// Highest approach speed along a contact normal, before any impulses.
    pub speed: f64,
    /// Motors or blades that themselves sustained a hard strike this step.
    pub rotor_mask: i32,
}

impl Impact {
    pub fn merge(&mut self, next: Self) {
        self.horizontal |= next.horizontal;
        self.vertical |= next.vertical;
        self.grounded = next.grounded;
        self.speed = self.speed.max(next.speed);
        self.rotor_mask |= next.rotor_mask;
    }
}

#[derive(Default)]
pub struct World<'a> {
    parts: &'a [f64],
    blocks: &'a [f64],
    wedges: &'a [f64],
    initial_inverse: DQuat,
    pivot: V,
    com: V,
}

impl<'a> World<'a> {
    pub fn new(data: &'a [f64], initial_attitude: DQuat) -> Self {
        let [parts, blocks, pivot, rest @ ..] = data else {
            return Self::default();
        };
        // The JVM reuses a growable array. Never read uninitialised capacity
        // or trust invalid counts from a mismatched client.
        if !(1.0..=45.0).contains(parts) || !pivot.is_finite() {
            return Self::default();
        }
        let Some((parts, rest)) = rest.split_at_checked(*parts as usize * PART) else {
            return Self::default();
        };
        let Some((blocks, rest)) = rest.split_at_checked((*blocks as usize).saturating_mul(BLOCK))
        else {
            return Self::default();
        };
        let wedges = parts.chunks_exact(PART).map(|p| p[10] as i32 / WEDGE).max();
        let Some(wedges) = rest.get(..wedges.unwrap_or(0).max(0) as usize * PLANES) else {
            return Self::default();
        };
        if parts
            .iter()
            .chain(blocks)
            .chain(wedges)
            .any(|x| !x.is_finite())
        {
            return Self::default();
        }
        // The first part (fuselage or net) has no local rotation. Its pose is
        // the one that generated the snapshot, which on the predicting client
        // can differ from the last authoritative pose supplied to the engine.
        let frame = DQuat::from_slice(&parts[3..7]);
        let reference = if (0.5..=2.).contains(&frame.length_squared()) {
            frame.normalize()
        } else {
            initial_attitude
        };
        Self {
            parts,
            blocks,
            wedges,
            initial_inverse: reference.conjugate(),
            pivot: V::Y * *pivot,
            com: V::ZERO,
        }
    }

    // Fixed-wing collision geometry already includes the local wind bank.
    // Undo only the simulation attitude, keeping the bank on every substep.
    pub fn with_reference(mut self, attitude: DQuat) -> Self {
        self.initial_inverse = attitude.conjugate();
        self
    }

    /// Payload-dependent offset from the renderer's pivot, in body metres.
    pub fn with_com(mut self, offset: V) -> Self {
        self.com = offset;
        self
    }

    /// Height of the entity base above the nearest surface under its centre.
    pub fn clearance(&self, position: V) -> f64 {
        let mut height = 1e6_f64;
        for b in self.blocks.chunks_exact(BLOCK) {
            if position.x >= b[0]
                && position.x <= b[3]
                && position.z >= b[2]
                && position.z <= b[5]
                && b[4] <= position.y + SKIN
            {
                height = height.min((position.y - b[4]).max(0.));
            }
        }
        height
    }

    /// A shared face is not a wall. Probe an infinitesimal distance outwards
    /// from this anchor, just inside the tangent bounds of the current block.
    fn covered(&self, anchor: V, n: V, min: V, max: V) -> bool {
        let Some(axis) = (0..3).find(|&i| n[i].abs() > 0.999999) else {
            return false;
        };
        let mut probe = anchor.lerp((min + max) * 0.5, 1e-6);
        probe[axis] = if n[axis] > 0. {
            max[axis] + SKIN
        } else {
            min[axis] - SKIN
        };
        self.blocks.chunks_exact(BLOCK).any(|b| {
            probe.cmpge(V::from_slice(b)).all() && probe.cmple(V::from_slice(&b[3..])).all()
        })
    }

    /// Cast each component along the chord between its two integrated poses.
    /// Hold its axes fixed only over this one physical substep.
    #[allow(clippy::too_many_arguments)]
    pub fn solve(
        &self,
        position: &mut V,
        velocity: &mut V,
        omega: &mut V,
        attitude: DQuat,
        mass: f64,
        inertia: V,
        dt: f64,
        previous_position: V,
        previous_attitude: DQuat,
    ) -> Impact {
        if self.blocks.is_empty() || dt <= 0. {
            return Impact::default();
        }
        let delta = attitude * self.initial_inverse;
        let prev = previous_attitude * self.initial_inverse;
        let mut manifold = Manifold::default();
        for p in self.parts.chunks_exact(PART) {
            let offset = V::from_slice(p);
            let arm = delta * offset;
            let end = *position + self.pivot + arm;
            let step = (*position - previous_position) + (arm - prev * offset);
            let q = DQuat::from_xyzw(p[3], p[4], p[5], p[6]);
            if q.length_squared() < 1e-12 {
                continue;
            }
            let orientation = delta * q.normalize();
            let axes = WORLD.map(|v| orientation * v);
            let half = V::from_slice(&p[7..]);
            let wedge = (p[10] as i32 / WEDGE - 1).max(-1) as usize;
            let hull = Hull {
                axes,
                half,
                wedge: self
                    .wedges
                    .chunks_exact(PLANES)
                    .nth(wedge)
                    .map(|planes| Wedge::new(planes, orientation)),
            };
            let size = axes[0].abs() * half.x + axes[1].abs() * half.y + axes[2].abs() * half.z;
            let lower = end.min(end - step) - size - V::splat(SKIN) - V::Y * SUPPORT_SLOP;
            let upper = end.max(end - step) + size + V::splat(SKIN);
            for b in self.blocks.chunks_exact(BLOCK) {
                let min = V::from_slice(b);
                let max = V::from_slice(&b[3..]);
                if lower.cmpgt(max).any() || upper.cmplt(min).any() {
                    continue;
                }
                let extent = (max - min) * 0.5;
                let relative = end - min - extent;
                let hit = match sweep(&hull, relative, extent, step) {
                    Some(hit) => hit,
                    None if step.y <= 0. && step.length_squared() < dt * dt => {
                        let Some(mut contact) =
                            sweep(&hull, relative - V::Y * SUPPORT_SLOP, extent, V::ZERO)
                        else {
                            continue;
                        };
                        if contact.normal.y < 0.707 {
                            continue;
                        }
                        contact.depth = 0.;
                        contact.time = 1.;
                        contact
                    }
                    None => continue,
                };
                let center = end - step * (1. - hit.time);
                let point = Contact {
                    hit,
                    surface: b[6] as u8,
                    rotor: p[10] as i32 % WEDGE,
                    ..Contact::default()
                };
                // Support vertices on the incident feature. A flat face needs
                // several anchors: a single centre point lets it pivot in place.
                let (corners, count) = hull.support(hit.normal);
                for &v in &corners[..count] {
                    let point_on_block = (center + v).clamp(min, max);
                    if self.covered(point_on_block, hit.normal, min, max) {
                        continue;
                    }
                    let anchor = point_on_block - center + arm;
                    manifold.add(Contact {
                        arm: attitude.conjugate() * anchor - self.com,
                        ..point
                    });
                }
            }
        }
        manifold.resolve(
            position,
            velocity,
            omega,
            attitude,
            mass.recip(),
            inertia.recip(),
        )
    }
}

#[derive(Clone, Copy, Default)]
struct Hit {
    normal: V,
    depth: f64,
    time: f64,
}

/// Swept wings, fins and the nose narrow along one axis inside their box.
struct Wedge {
    normals: [V; 6],
    edges: [V; 6],
    corners: [V; 8],
}

impl Wedge {
    fn new(planes: &[f64], orientation: DQuat) -> Self {
        let corners = taper::corners(planes).map(|p| orientation * V::from_array(p));
        Self {
            normals: std::array::from_fn(|i| orientation * V::from_slice(&planes[i * 4..])),
            edges: taper::EDGES.map(|[a, b]| corners[b] - corners[a]),
            corners,
        }
    }
}

struct Hull {
    axes: [V; 3],
    half: V,
    wedge: Option<Wedge>,
}

impl Hull {
    fn directions(&self) -> (&[V], &[V]) {
        match &self.wedge {
            None => (&self.axes, &self.axes),
            Some(wedge) => (&wedge.normals, &wedge.edges),
        }
    }

    /// Extent along an axis relative to the centre.
    fn project(&self, axis: V) -> (f64, f64) {
        match &self.wedge {
            None => {
                let radius = self.axes[0].dot(axis).abs() * self.half.x
                    + self.axes[1].dot(axis).abs() * self.half.y
                    + self.axes[2].dot(axis).abs() * self.half.z;
                (-radius, radius)
            }
            Some(wedge) => wedge
                .corners
                .iter()
                .map(|p| p.dot(axis))
                .fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), value| {
                    (lo.min(value), hi.max(value))
                }),
        }
    }

    /// Up to four vertices of the feature facing against a contact normal.
    fn support(&self, normal: V) -> ([V; 4], usize) {
        let mut corners = [V::ZERO; 4];
        let mut count = 1;
        if let Some(wedge) = &self.wedge {
            let lowest = self.project(normal).0;
            count = 0;
            for &p in &wedge.corners {
                if count < 4 && p.dot(normal) < lowest + 0.0003 {
                    corners[count] = p;
                    count += 1;
                }
            }
            return (corners, count);
        }
        for i in 0..3 {
            let axis = self.axes[i] * self.half[i];
            let distance = axis.dot(normal);
            if distance.abs() < 0.00015 && count < 4 {
                for k in 0..count {
                    corners[k + count] = corners[k] + axis;
                    corners[k] -= axis;
                }
                count *= 2;
            } else {
                for corner in &mut corners[..count] {
                    *corner -= axis * distance.signum();
                }
            }
        }
        (corners, count)
    }
}

/// Intersect the time intervals of all face normals and edge cross products.
/// Unlike axis-by-axis clipping, a diagonal sweep cannot skip a corner.
fn sweep(hull: &Hull, end: V, extent: V, step: V) -> Option<Hit> {
    let mut enter = f64::NEG_INFINITY;
    let mut leave = 1.0_f64;
    let mut entry = Hit::default();
    let mut nearest = Hit {
        depth: f64::INFINITY,
        ..Hit::default()
    };
    let (faces, edges) = hull.directions();
    let crossed = 3 + faces.len();
    for i in 0..crossed + 3 * edges.len() {
        let axis = if i < 3 {
            WORLD[i]
        } else if i < crossed {
            faces[i - 3]
        } else {
            let v = edges[(i - crossed) / 3].cross(WORLD[(i - crossed) % 3]);
            if v.length_squared() < 1e-12 {
                continue;
            }
            v.normalize()
        };
        let (lo, hi) = hull.project(axis);
        let block = extent.dot(axis.abs());
        // Distance from the block's centre at which each side only just touches.
        let (above, below) = (block - lo, -block - hi);
        let speed = step.dot(axis);
        let d = end.dot(axis) - speed;
        let depth = (above - d).min(d - below);
        if depth < nearest.depth {
            nearest.normal = if above - d <= d - below { axis } else { -axis };
            nearest.depth = depth;
        }
        if speed.abs() < 1e-12 {
            if depth < -SKIN {
                return None;
            }
            continue;
        }
        let (first, last) = if speed > 0. {
            (below, above)
        } else {
            (above, below)
        };
        let near = (first - d) / speed;
        let far = (last - d) / speed;
        if near > enter {
            enter = near;
            entry.normal = axis * -speed.signum();
        }
        leave = leave.min(far);
        if enter > leave + SKIN || leave < 0. {
            return None;
        }
    }
    if enter < 0. {
        // Already touching: permit separation and correct any rotation-induced overlap.
        nearest.depth -= step.dot(nearest.normal);
        (nearest.depth >= -SKIN).then_some(nearest)
    } else {
        entry.time = enter.min(1.);
        entry.depth = -(1. - entry.time) * step.dot(entry.normal);
        Some(entry)
    }
}

#[derive(Clone, Copy, Default)]
struct Contact {
    hit: Hit,
    arm: V,
    surface: u8,
    rotor: i32,
    normal: V,
    target: f64,
    total: f64,
    tangent: V,
}

// Effective dry friction and restitution. Game material approximations, not
// measured properties. Suppress micro-bounces below walking speed.
fn material(id: u8) -> (f64, f64) {
    match id {
        1 => (0.055, 0.13), // ice
        2 => (0.85, 0.75),  // slime
        3 => (1.1, 0.),     // honey
        4 => (0.72, 0.025), // wool, sand, hay and snow
        5 => (0.6, 0.43),   // beds
        _ => (0.51, 0.12),
    }
}

#[derive(Default)]
struct Manifold {
    points: [Contact; MAX_POINTS],
    count: usize,
}

impl Manifold {
    fn add(&mut self, c: Contact) {
        // Ignore parts hidden behind the first one to hit the same plane.
        let mut i = 0;
        while i < self.count {
            let old = &self.points[i];
            if old.hit.normal.dot(c.hit.normal) > 0.99999 {
                if (old.hit.depth - c.hit.depth).abs() > SUPPORT_SLOP {
                    if old.hit.time < c.hit.time - 1e-5 {
                        return;
                    }
                    if c.hit.time < old.hit.time - 1e-5 {
                        self.count -= 1;
                        self.points[i] = self.points[self.count];
                        continue;
                    }
                }
                if (old.arm - c.arm).length_squared() < 1e-12 {
                    return;
                }
            }
            i += 1;
        }
        if self.count < MAX_POINTS {
            self.points[self.count] = c;
            self.count += 1;
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn resolve(
        &mut self,
        position: &mut V,
        velocity: &mut V,
        omega: &mut V,
        attitude: DQuat,
        inverse_mass: f64,
        inverse_inertia: V,
    ) -> Impact {
        let mut impact = Impact::default();
        if self.count == 0 {
            return impact;
        }
        let mut v = attitude.conjugate() * *velocity;
        let mut correction = V::ZERO;
        let points = &mut self.points[..self.count];
        for p in points.iter_mut() {
            let n = p.hit.normal;
            p.normal = attitude.conjugate() * n;
            let speed = -(v + omega.cross(p.arm)).dot(p.normal);
            impact.horizontal |= n.y.abs() < 0.707;
            impact.vertical |= n.y.abs() >= 0.707;
            impact.grounded |= n.y >= 0.707 && speed > -0.05;
            impact.speed = impact.speed.max(speed);
            if speed > 4. {
                impact.rotor_mask |= p.rotor;
            }
            if speed > 0.7 {
                p.target = material(p.surface).1 * speed;
            }
            // Split positional correction: remove penetration once per plane,
            // without adding artificial kinetic energy to the body.
            correction += n * (p.hit.depth - correction.dot(n)).max(0.);
        }
        *position += correction;
        // Projected Gauss-Seidel in body axes. Clamp accumulated impulses, not
        // individual iterations, so opposing support reactions can rebalance.
        // A broad footprint can have a large ratio of angular to linear
        // compliance. Stop as soon as the largest impulse change is negligible.
        for _ in 0..24 {
            let mut change = 0.0_f64;
            for p in points.iter_mut() {
                let r = p.arm;
                let n = p.normal;
                let effective = |axis: V| {
                    let a = r.cross(axis);
                    (inverse_mass + a.dot(inverse_inertia * a)).recip()
                };
                let speed = (v + omega.cross(r)).dot(n);
                let total = (p.total + (p.target - speed) * effective(n)).max(0.);
                let impulse = (total - p.total) * n;
                change = change.max(impulse.length_squared());
                p.total = total;
                v += impulse * inverse_mass;
                *omega += inverse_inertia * r.cross(impulse);

                let u = v + omega.cross(r);
                let slip = u - n * u.dot(n);
                if slip.length_squared() < 1e-18 {
                    continue;
                }
                let limit = material(p.surface).0 * total;
                let friction =
                    (p.tangent - slip * effective(slip.normalize())).clamp_length_max(limit);
                let impulse = friction - p.tangent;
                change = change.max(impulse.length_squared());
                p.tangent = friction;
                v += impulse * inverse_mass;
                *omega += inverse_inertia * r.cross(impulse);
            }
            if change < 1e-16 {
                break;
            }
        }
        *velocity = attitude * v;
        impact
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const ID: DQuat = DQuat::IDENTITY;
    const DT: f64 = 0.005;

    fn floor() -> [f64; 21] {
        [
            1., 1., 0.1, // one part, one obstacle, pivot Y
            0., 0., 0., 0., 0., 0., 1., 0.1, 0.1, 0.1, 0., -2., -1., -2., 2., 0., 2., 0.,
        ]
    }

    fn hit(data: &[f64], pos: V, mut v: V) -> (V, V, V, Impact) {
        let mut p = pos + v * DT;
        let mut w = V::ZERO;
        let impact = World::new(data, ID).solve(
            &mut p,
            &mut v,
            &mut w,
            ID,
            1.,
            V::splat(0.025),
            DT,
            pos,
            ID,
        );
        (p, v, w, impact)
    }

    #[test]
    fn predicting_from_server_pose_ignores_visual_yaw_delay() {
        let mut scene = floor();
        scene[3] = 0.4;
        scene[14..].copy_from_slice(&[0., -2., -2., 1., 2., 2., 0.]);
        let start = -0.51 * V::X;
        let (p, v, _, _) = hit(&scene, start, 8. * V::X);
        let visual = DQuat::from_rotation_y(std::f64::consts::FRAC_PI_2);
        scene[3..6].copy_from_slice(&(visual * (V::X * 0.4)).to_array());
        scene[6..10].copy_from_slice(&visual.to_array());
        let (predicted, speed, _, impact) = hit(&scene, start, 8. * V::X);
        assert!(impact.horizontal && p.distance(predicted) < 1e-8 && v.distance(speed) < 1e-8);
    }

    #[test]
    fn wing_contact_preserves_model_bank_about_the_simulation_pose() {
        let mut scene = floor();
        // The level wing would clear the floor. With a small local bank its
        // outer edge reaches the floor during this substep.
        let bank = DQuat::from_rotation_z(0.1);
        scene[6..10].copy_from_slice(&bank.to_array());
        scene[10] = 1.;
        scene[11] = 0.02;
        let start = V::Y * 0.04;
        let mut v = -V::Y * 8.;
        let mut end = start + v * DT;
        assert!(!hit(&scene, start, v).3.vertical);
        let impact = World::new(&scene, ID).with_reference(ID).solve(
            &mut end,
            &mut v,
            &mut V::default(),
            ID,
            1.,
            V::splat(0.025),
            DT,
            start,
            ID,
        );
        assert!(impact.vertical);
    }

    #[test]
    fn thin_wall_cannot_be_crossed_even_at_large_world_coordinates() {
        let mut scene = floor();
        let x = 29_000_000.;
        scene[14..].copy_from_slice(&[x, -2., -2., x + 0.008, 2., 2., 0.]);
        let (p, v, _, impact) = hit(&scene, V::new(x - 0.5, 0., 0.), V::X * 220.);
        assert!(impact.horizontal && !impact.vertical && !impact.grounded);
        assert!((p.x - x + 0.1).abs() < 1e-7 && v.x < 0.);
        assert_eq!(impact.speed, 220.);
    }

    #[test]
    fn one_motor_strikes_an_edge_and_tips_the_body() {
        let mut scene = floor();
        scene[3] = 0.35;
        scene[13] = 4.;
        let (_, v, w, impact) = hit(&scene, 0.01 * V::Y, -7. * V::Y);
        assert!(impact.grounded && impact.rotor_mask == 4);
        assert!(w.z > 1. && v.y > -7.);
        assert!(v.length_squared() + 0.025 * w.length_squared() < 49.);
    }

    #[test]
    fn tangent_slip_and_normal_restitution_reflect_material() {
        let drop = |surface, side| {
            let mut s = floor();
            s[20] = surface;
            hit(&s, 0.01 * V::Y, V::new(side, -3., 0.)).1
        };
        let ice = drop(1., 8.);
        let honey = drop(3., 8.);
        assert!(ice.x > honey.x && honey.x > 0.);
        // Isolate normal restitution. At high lateral speed the friction
        // couple can lift the trailing edge even on a non-bouncing surface.
        assert!((drop(2., 0.).y - 2.25).abs() < 0.001);
        assert!(drop(3., 0.).y.abs() < 0.001);
    }

    #[test]
    fn sliding_over_a_block_seam_does_not_hit_the_internal_face() {
        let mut scene = floor().to_vec();
        scene[1] = 2.;
        scene[17] = 0.;
        scene.extend([0., -1., -2., 2., 0., 2., 0.]);
        let start = -0.11 * V::X;
        let slide = V::new(8., -0.05, 0.);
        let (_, v, _, hit_seam) = hit(&scene, start, slide);
        assert!(hit_seam.grounded && !hit_seam.horizontal && v.x > 7.9);
        scene[25] = 0.5;
        let (p, _, _, step) = hit(&scene, start, slide);
        assert!(step.horizontal && p.x <= -0.099);
    }

    #[test]
    fn resting_on_four_feet_keeps_attitude_and_position() {
        // KVN dimensions and inertia, sampled at all four leg anchors.
        let mut data = vec![4., 1., 1. / 3.];
        for &x in &[-19., 19.] {
            for &z in &[-16., 16.] {
                data.extend([
                    x / 48.,
                    -5.5 / 48.,
                    z / 48.,
                    0.,
                    0.,
                    0.,
                    1.,
                    2.4 / 48.,
                    10.5 / 48.,
                    1.2 / 48.,
                    0.,
                ]);
            }
        }
        data.extend([-2., -1., -2., 2., 0., 2., 0.]);
        let world = World::new(&data, ID);
        let (mut p, mut v, mut w, mut q) = (V::ZERO, V::ZERO, V::ZERO, ID);
        for _ in 0..2000 {
            let prev = p;
            let previous_q = q;
            p += (v - V::Y * 4.905 * DT) * DT;
            v -= V::Y * 9.81 * DT;
            q = (q * DQuat::from_scaled_axis(w * DT)).normalize();
            world.solve(
                &mut p,
                &mut v,
                &mut w,
                q,
                1.5,
                V::new(0.021, 0.038, 0.024),
                DT,
                prev,
                previous_q,
            );
        }
        assert!(
            p.length() < 0.005 && v.length() < 0.01 && w.length() < 0.02,
            "p={p} v={v} omega={w} q={q}"
        );
    }

    #[test]
    fn wrapped_aircraft_rolls_off_rim_onto_broad_face() {
        use crate::flight::{scenario, Aircraft};
        let mut data = vec![2., 4., 4.9 / 40.];
        data.extend([
            0.,
            0.,
            0.,
            0.,
            0.,
            0.,
            1.,
            0.55 * 0.78,
            0.16,
            0.56 * 0.78,
            0.,
        ]);
        data.extend([0., 0., 0., 0., 0., 0., 1., 0.55, 0.012, 0.56, 0.]);
        for x in [-3., 0.] {
            for z in [-3., 0.] {
                data.extend([x, -1., z, x + 3., 0., z + 3., 0.]);
            }
        }
        let mut drone = Aircraft::default();
        let mut input = scenario(1, 200);
        input[3] = 0.;
        input[6] = 1.;
        input[11..15].copy_from_slice(&DQuat::from_rotation_z(0.76).to_array());
        input[30] = 2.2;
        input[46] = 1.;
        let mut out = [0.; 64];
        for _ in 0..60 {
            data[6..10].copy_from_slice(&input[11..15]);
            data[17..21].copy_from_slice(&input[11..15]);
            out = drone.tick(&input, &data).unwrap();
            input[4] += 0.05;
            input[5..8].copy_from_slice(&out[31..34]);
            input[8..11].copy_from_slice(&out[..3]);
            input[11..15].copy_from_slice(&out[34..38]);
        }
        let q = DQuat::from_slice(&out[34..38]);
        let v = V::from_slice(&out[..3]);
        assert!(
            out[44] == 1. && (q * V::Y).y.abs() > 0.99 && v.length() < 0.06,
            "v={v} q={q} grounded={}",
            out[44]
        );
        let released = drone.tick(&input, &[]).unwrap();
        assert!(released[44] == 0. && released[1] < -0.4);
    }

    #[test]
    fn resting_contact_does_not_accumulate_energy_or_prevent_takeoff() {
        let s = floor();
        let world = World::new(&s, ID);
        let (mut p, mut v, mut w, mut q) = (V::ZERO, V::ZERO, V::ZERO, ID);
        for _ in 0..4000 {
            let prev = p;
            let previous_q = q;
            v -= V::Y * 9.81 * DT;
            p += v * DT;
            q = (q * DQuat::from_scaled_axis(w * DT)).normalize();
            world.solve(
                &mut p,
                &mut v,
                &mut w,
                q,
                1.,
                V::splat(0.025),
                DT,
                prev,
                previous_q,
            );
        }
        assert!(
            p.length() < 0.002 && v.length() < 0.001 && w.length() < 0.01,
            "p={p} v={v} omega={w}"
        );
        let (_, v, _, result) = hit(&s, V::ZERO, V::Y);
        assert!(!result.grounded && v == V::Y);
    }

    #[test]
    fn rotating_tip_contacts_a_block_with_stationary_pivot() {
        let mut scene = floor();
        scene[3] = 0.5;
        let q = DQuat::from_rotation_z(-0.02);
        let mut p = V::Y * 0.006;
        let before = p;
        let mut v = V::ZERO;
        let mut w = -V::Z * 4.;
        let result = World::new(&scene, ID).solve(
            &mut p,
            &mut v,
            &mut w,
            q,
            1.,
            V::splat(0.12),
            DT,
            before,
            ID,
        );
        assert!(result.grounded && result.speed > 2. && v.y > 0. && w.z > -4.);
    }

    #[test]
    fn ignores_unused_capacity_and_invalid_snapshot() {
        let mut data = floor().to_vec();
        data.extend([f64::NAN; 14]);
        let world = World::new(&data, ID);
        assert_eq!(world.clearance(V::Y * 0.2), 0.2);
        assert!(world.clearance(V::X * 3.) > 1.);
        for s in [&[][..], &data[..13], &data[..20], &[1., f64::INFINITY, 0.]] {
            assert!(World::new(s, ID).blocks.is_empty());
        }
    }

    #[test]
    fn swept_wing_passes_a_post_its_box_would_hit() {
        // Half a metre of chord at the root x=-1, nothing but a tip at x=1.
        let mut scene = floor().to_vec();
        scene[10..13].copy_from_slice(&[1., 0.05, 0.5]);
        scene[14..20].copy_from_slice(&[0.6, -1., 0.3, 0.8, 1., 0.5]);
        let speed = V::Z * 8.;
        assert!(hit(&scene, V::ZERO, speed).3.horizontal);
        let shape = (0, [[-0.05, 0.05, -0.5, 0.5], [-0.05, 0.05, -0.5, -0.4]]);
        scene[13] = WEDGE as f64;
        assert!(World::new(&scene, ID).blocks.is_empty());
        scene.extend(crate::taper::planes(&shape, 1., 1.));
        let (p, v, _, impact) = hit(&scene, V::ZERO, speed);
        assert!(!impact.horizontal && v == speed && p.z > 0.039);
        // At x=0.6 the leading edge lies at z=-0.22, so it meets the post 0.52 m later.
        assert!(!hit(&scene, V::Z * 0.47, speed).3.horizontal);
        let (_, v, w, impact) = hit(&scene, V::Z * 0.49, speed);
        assert!(impact.horizontal && v.z < speed.z && w.y != 0.);
    }

    #[test]
    fn wedge_with_parallel_faces_behaves_like_a_box() {
        for v in [V::new(3., -6., 1.), V::new(0.2, -2., 0.)] {
            let mut scene = floor().to_vec();
            let (a, b, c, _) = hit(&scene, V::Y * 0.005, v);
            scene[13] = WEDGE as f64;
            let side = [-0.1, 0.1, -0.1, 0.1];
            scene.extend(crate::taper::planes(&(2, [side, side]), 0.1, 1.));
            let (d, e, f, _) = hit(&scene, V::Y * 0.005, v);
            assert!(a.distance(d) < 1e-9 && b.distance(e) < 1e-6 && c.distance(f) < 1e-6);
        }
    }
}
