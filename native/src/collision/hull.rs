//! Narrow phase for the fixed SkyRanger shell. Build a local-space BVH once
//! from the same quads that Minecraft draws. Nothing here retains a JVM array.
use super::{cross, dot, load, sub, Obb, V, WORLD};
use crate::arrays::{with_doubles, with_floats};
use jni_sys::*;
use std::sync::OnceLock;

type Triangle = [V; 3];
static HULL: OnceLock<Node> = OnceLock::new();

enum Contents {
    Leaf(Box<[Triangle]>),
    Branch(Box<[Node; 2]>),
}

struct Node {
    low: V,
    high: V,
    contents: Contents,
}

impl Node {
    fn build(triangles: &mut [Triangle]) -> Self {
        let mut low = [f64::INFINITY; 3];
        let mut high = [f64::NEG_INFINITY; 3];
        for p in triangles.iter().flatten() {
            for i in 0..3 {
                low[i] = low[i].min(p[i]);
                high[i] = high[i].max(p[i]);
            }
        }
        let contents = if triangles.len() <= 8 {
            Contents::Leaf(triangles.to_vec().into_boxed_slice())
        } else {
            let size = sub(high, low);
            let axis = (0..3).max_by(|&a, &b| size[a].total_cmp(&size[b])).unwrap();
            let mid = triangles.len() / 2;
            let key = |t: &Triangle| t[0][axis] + t[1][axis] + t[2][axis];
            triangles.select_nth_unstable_by(mid, |a, b| key(a).total_cmp(&key(b)));
            let (left, right) = triangles.split_at_mut(mid);
            Contents::Branch(Box::new([Self::build(left), Self::build(right)]))
        };
        Self {
            low,
            high,
            contents,
        }
    }

    fn first(&self, q: &Query, mut best: f64) -> f64 {
        // Clip to the node expanded by the projected half-size of the visitor.
        let mut start = 0_f64;
        let mut end = best;
        for i in 0..3 {
            let lo = self.low[i] - q.radius[i] - q.center[i];
            let hi = self.high[i] + q.radius[i] - q.center[i];
            if q.velocity[i].abs() < 1e-12 {
                if lo > 1e-7 || hi < -1e-7 {
                    return best;
                }
            } else {
                let a = lo / q.velocity[i];
                let b = hi / q.velocity[i];
                start = start.max(a.min(b));
                end = end.min(a.max(b));
                if start > end + 1e-7 {
                    return best;
                }
            }
        }
        match &self.contents {
            Contents::Leaf(tris) => {
                for tri in tris.iter() {
                    best = best.min(q.hit(tri));
                    if best == 0. {
                        break;
                    }
                }
                best
            }
            Contents::Branch(children) => {
                let t = children[0].first(q, best);
                if t == 0. {
                    0.
                } else {
                    children[1].first(q, t)
                }
            }
        }
    }

    // A block entirely inside the shell has no crossing triangle. Check for
    // enclosing surfaces on both sides, keeping the open wheel wells clear.
    fn encloses(&self, p: V) -> bool {
        if (0..3).any(|i| p[i] < self.low[i] || p[i] > self.high[i]) {
            return false;
        }
        WORLD.iter().all(|axis| {
            [-1., 1.].iter().all(|&sign| {
                let ray = Query::ray(p, axis.map(|v| v * sign * 16.));
                self.first(&ray, 1.) < 1.
            })
        })
    }
}

struct Query {
    center: V,
    velocity: V,
    radius: V,
    visitor: Option<Obb>,
}

impl Query {
    // The belt can bend in both directions. Test its actual exterior strips
    // without closing each wheel interval with an invisible vertical wall.
    fn belt(&self, rows: &[f64], half: f64) -> f64 {
        if rows.len() < 6 || rows.len() % 3 != 0 {
            return 1.;
        }
        let [x, y, z] = self.center;
        let [rx, ry, rz] = self.radius;
        let end = z + self.velocity[2];
        let corners = |r: &[f64]| {
            [
                [-half, r[1], r[0]],
                [half, r[1], r[0]],
                [half, r[2], r[0]],
                [-half, r[2], r[0]],
            ]
        };
        let quad = |a, b, c, d| self.hit(&[a, b, c]).min(self.hit(&[a, c, d]));
        let mut first = 1_f64;
        for i in (3..rows.len()).step_by(3) {
            let l = &rows[i - 3..i];
            let r = &rows[i..i + 3];
            if z.min(end) - rz > r[0] || z.max(end) + rz < l[0] {
                continue;
            }
            if self.velocity == [0.; 3] && x.abs() < half && z >= l[0] && z <= r[0] {
                let f = (z - l[0]) / (r[0] - l[0]);
                let height = |k: usize| l[k] + (r[k] - l[k]) * f;
                if y > height(1) && y < height(2) {
                    return 0.;
                }
            }
            let bottom = l[1].min(r[1]);
            let top = l[2].max(r[2]);
            if y.max(y + self.velocity[1]) + ry < bottom
                || y.min(y + self.velocity[1]) - ry > top
                || x.min(x + self.velocity[0]) - rx > half
                || x.max(x + self.velocity[0]) + rx < -half
            {
                continue;
            }
            let a = corners(l);
            let b = corners(r);
            if i == 3 {
                first = first.min(quad(a[0], a[1], a[2], a[3]));
            }
            if i + 3 == rows.len() {
                first = first.min(quad(b[0], b[1], b[2], b[3]));
            }
            for j in 0..4 {
                let k = (j + 1) % 4;
                first = first.min(quad(a[j], a[k], b[k], b[j]));
                if first == 0. {
                    return 0.;
                }
            }
        }
        first
    }

    fn ray(center: V, velocity: V) -> Self {
        Self {
            center,
            velocity,
            radius: [0.; 3],
            visitor: None,
        }
    }

    fn hit(&self, tri: &Triangle) -> f64 {
        let a = sub(tri[0], self.center);
        let ab = sub(tri[1], tri[0]);
        let ac = sub(tri[2], tri[0]);
        let Some(visitor) = &self.visitor else {
            // Two-sided ray, including the common edges of adjacent triangles.
            let p = cross(self.velocity, ac);
            let det = dot(ab, p);
            if det.abs() < 1e-13 {
                return 1.;
            }
            let u = -dot(a, p) / det;
            let q = cross(a, ab);
            let v = -dot(self.velocity, q) / det;
            let t = -dot(ac, q) / det;
            return if u >= -1e-7 && v >= -1e-7 && u + v <= 1.0000001 && t >= 0. {
                t.min(1.)
            } else {
                1.
            };
        };

        // Continuous box/triangle SAT. Intersect time intervals for the face,
        // the three box normals and all nine edge pairs.
        let mut enter = 0_f64;
        let mut exit = 1_f64;
        let mut separated = |axis: V| {
            let len2 = dot(axis, axis);
            if len2 < 1e-18 {
                return false;
            }
            let x = dot(a, axis);
            let y = x + dot(ab, axis);
            let z = x + dot(ac, axis);
            let r = visitor.radius(axis);
            let lo = x.min(y).min(z) - r;
            let hi = x.max(y).max(z) + r;
            let speed = dot(self.velocity, axis);
            if speed.abs() < 1e-12 {
                let eps = 1e-7 * len2.sqrt();
                return lo >= -eps || hi <= eps;
            }
            let (t0, t1) = (lo / speed, hi / speed);
            enter = enter.max(t0.min(t1));
            exit = exit.min(t0.max(t1));
            enter >= exit || exit <= 1e-7
        };
        if visitor.axes.into_iter().any(&mut separated) || separated(cross(ab, ac)) {
            return 1.;
        }
        for edge in [ab, ac, sub(tri[2], tri[1])] {
            if visitor.axes.into_iter().any(|n| separated(cross(edge, n))) {
                return 1.;
            }
        }
        enter
    }
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_initHull(
    env: *mut JNIEnv,
    _: jclass,
    vertices: jfloatArray,
) -> jboolean {
    with_floats(env, vertices, |data| {
        if data.len() % 12 != 0 || data.iter().any(|v| !v.is_finite()) {
            return false;
        }
        let mut tris = Vec::with_capacity(data.len() / 6);
        for quad in data.chunks_exact(12) {
            let p = |i: usize| -> V { std::array::from_fn(|k| quad[i * 3 + k] as f64) };
            for [a, b, c] in [[p(0), p(1), p(2)], [p(0), p(2), p(3)]] {
                let n = cross(sub(b, a), sub(c, a));
                if dot(n, n) > 1e-18 {
                    tris.push([a, b, c]);
                }
            }
        }
        if tris.is_empty() {
            return false;
        }
        HULL.get_or_init(|| Node::build(&mut tris));
        true
    })
    .unwrap_or(false) as jboolean
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_hullContact(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
    other: jdoubleArray,
    track: jdoubleArray,
    dx: f64,
    dy: f64,
    dz: f64,
    vx: f64,
    vy: f64,
    vz: f64,
    hx: f64,
    hy: f64,
    hz: f64,
) -> jdouble {
    let (Some(tree), Some(body)) = (HULL.get(), load(env, data)) else {
        return 1.;
    };
    let gap = [dx, dy, dz];
    let travel = [vx, vy, vz];
    let center = body.local(gap);
    let velocity = body.local(travel.map(|v| -v));
    let stationary = travel == [0.; 3];
    let first = |q: &Query| {
        if track.is_null() {
            tree.first(q, 1.)
        } else {
            with_doubles(env, track, |rows| q.belt(rows, body.half[0])).unwrap_or(1.)
        }
    };
    if other.is_null() && [hx, hy, hz] == [0.; 3] {
        return if stationary && track.is_null() {
            if tree.encloses(center) {
                0.
            } else {
                1.
            }
        } else {
            first(&Query::ray(center, velocity))
        };
    }
    let obstacle = if other.is_null() {
        Obb {
            half: [hx, hy, hz],
            axes: WORLD,
        }
    } else {
        let Some(obstacle) = load(env, other) else {
            return 1.;
        };
        obstacle
    };
    let visitor = Obb {
        half: obstacle.half,
        axes: obstacle.axes.map(|n| body.local(n)),
    };
    let radius = WORLD.map(|axis| visitor.radius(axis));
    let mut q = Query {
        center,
        velocity,
        radius,
        visitor: Some(visitor),
    };
    let t = first(&q);
    // If the suspension already pushed a plate slightly into a block, a
    // triangle remains intersecting even on the way out. Permit separation
    // and sliding only after confirming that initial penetration.
    if !stationary && t == 0. {
        q.velocity = [0.; 3];
        if first(&q) == 0. {
            return body.sweep(&obstacle, gap, travel);
        }
    }
    if stationary && track.is_null() && t == 1. && tree.encloses(center) {
        return 0.;
    }
    t
}
