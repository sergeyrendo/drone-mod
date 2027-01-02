//! Oriented boxes and optional convex model profiles. All coordinates are
//! relative to the box center, preserving precision far from the world origin.
use crate::arrays::{read, with_doubles, write};
use crate::taper;
use jni_sys::*;
mod batch;
mod hull;

type V = [f64; 3];
const WORLD: [V; 3] = [[1., 0., 0.], [0., 1., 0.], [0., 0., 1.]];

fn xyz(v: &[f64]) -> V {
    [v[0], v[1], v[2]]
}
fn sub(a: V, b: V) -> V {
    std::array::from_fn(|i| a[i] - b[i])
}
fn dot(a: V, b: V) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
fn cross(a: V, b: V) -> V {
    [
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    ]
}

struct Obb {
    half: V,
    axes: [V; 3],
}

impl Obb {
    fn unpack(data: &[f64; 15]) -> Self {
        Self {
            half: xyz(data),
            axes: [xyz(&data[3..]), xyz(&data[6..]), xyz(&data[9..])],
        }
    }

    fn local(&self, v: V) -> V {
        self.axes.map(|axis| dot(axis, v))
    }

    fn world(&self, v: V) -> V {
        std::array::from_fn(|i| {
            v[0] * self.axes[0][i] + v[1] * self.axes[1][i] + v[2] * self.axes[2][i]
        })
    }

    fn radius(&self, axis: V) -> f64 {
        dot(self.half, self.local(axis).map(f64::abs))
    }

    fn contains(&self, point: V, planes: Option<&[f64]>) -> bool {
        let p = self.local(point);
        match planes {
            None => (0..3).all(|i| p[i].abs() <= self.half[i]),
            Some(planes) => planes
                .chunks_exact(4)
                .all(|plane| dot(xyz(plane), p) <= plane[3] + 1e-7),
        }
    }

    // Negative time denotes a miss. Ordinary boxes mirror Minecraft AABB
    // picking, including half-open containment and the endpoint tolerance.
    fn pick(&self, start: V, end: V, planes: Option<&[f64]>) -> f64 {
        let a = self.local(start);
        let delta = sub(self.local(end), a);
        if let Some(planes) = planes {
            let (mut enter, mut leave) = (0_f64, 1_f64);
            for plane in planes.chunks_exact(4) {
                let n = xyz(plane);
                let gap = plane[3] - dot(n, a);
                let speed = dot(n, delta);
                if speed.abs() < 1e-10 {
                    if gap < 0. {
                        return -1.;
                    }
                } else if speed < 0. {
                    enter = enter.max(gap / speed);
                } else {
                    leave = leave.min(gap / speed);
                }
                if enter > leave {
                    return -1.;
                }
            }
            return enter;
        }
        let h = self.half;
        if (0..3).all(|i| a[i] >= -h[i] && a[i] < h[i]) {
            return 0.;
        }
        let mut enter = 1.;
        for i in 0..3 {
            if delta[i].abs() <= 1e-7 {
                continue;
            }
            let t = (-h[i].copysign(delta[i]) - a[i]) / delta[i];
            if t > 0.
                && t < enter
                && (0..3).all(|j| i == j || (a[j] + t * delta[j]).abs() < h[j] + 1e-7)
            {
                enter = t;
            }
        }
        if enter < 1. {
            enter
        } else {
            -1.
        }
    }

    // Intersect the time intervals along six face normals and nine edge
    // cross products. A stationary touching face allows tangential motion.
    fn sweep(&self, other: &Self, gap: V, travel: V) -> f64 {
        let (mut enter, mut leave) = (f64::NEG_INFINITY, f64::INFINITY);
        let mut nearest = f64::INFINITY;
        let mut closing = false;
        for i in 0..15 {
            let axis = match i {
                0..=2 => other.axes[i],
                3..=5 => self.axes[i - 3],
                _ => {
                    let v = cross(self.axes[i / 3 - 2], other.axes[i % 3]);
                    let length_sq = dot(v, v);
                    if length_sq < 1e-12 {
                        continue;
                    }
                    v.map(|c| c / length_sq.sqrt())
                }
            };
            let limit = self.radius(axis) + other.radius(axis);
            let d = dot(gap, axis);
            let speed = dot(travel, axis);
            let overlap = limit - d.abs();
            if overlap < nearest {
                nearest = overlap;
                closing = speed * d > 1e-10;
            }
            if speed.abs() < 1e-9 {
                if overlap <= 1e-7 {
                    return 1.;
                }
                continue;
            }
            let a = (d - limit) / speed;
            let b = (d + limit) / speed;
            enter = enter.max(a.min(b));
            leave = leave.min(a.max(b));
            if enter > leave || enter >= 1. || leave <= 0. {
                return 1.;
            }
        }
        if dot(travel, travel) == 0. {
            return 0.;
        }
        // A rotating tip may already touch a face. Allow it to move away.
        if enter < 0. {
            if closing {
                0.
            } else {
                1.
            }
        } else {
            enter
        }
    }

    /// Exact continuous test of the wedge inside this box. Most of the box ahead
    /// of a swept wing is empty, so its own faces must not decide the contact.
    fn sweep_taper(&self, planes: &[f64], other: &Self, gap: V, travel: V) -> f64 {
        let corners = taper::corners(planes).map(|p| self.world(p));
        let edges = taper::EDGES.map(|[a, b]| sub(corners[b], corners[a]));
        let (mut enter, mut leave) = (f64::NEG_INFINITY, f64::INFINITY);
        let mut nearest = f64::INFINITY;
        let mut closing = false;
        for i in 0..27 {
            let axis = match i {
                0..=2 => other.axes[i],
                3..=8 => self.world(xyz(&planes[(i - 3) * 4..])),
                _ => {
                    let v = cross(edges[(i - 9) / 3], other.axes[i % 3]);
                    let length_sq = dot(v, v);
                    if length_sq < 1e-12 {
                        continue;
                    }
                    v.map(|c| c / length_sq.sqrt())
                }
            };
            let (mut lo, mut hi) = (f64::INFINITY, f64::NEG_INFINITY);
            for &p in &corners {
                let value = dot(p, axis);
                lo = lo.min(value);
                hi = hi.max(value);
            }
            let radius = other.radius(axis);
            let d = dot(gap, axis);
            // Signed room until the obstacle touches the high and the low side.
            let (ahead, behind) = (d - radius - hi, d + radius - lo);
            let speed = dot(travel, axis);
            let overlap = (-ahead).min(behind);
            if overlap < nearest {
                nearest = overlap;
                closing = if -ahead < behind { speed } else { -speed } > 1e-10;
            }
            if speed.abs() < 1e-9 {
                if overlap <= 1e-7 {
                    return 1.;
                }
                continue;
            }
            let (a, b) = (ahead / speed, behind / speed);
            enter = enter.max(a.min(b));
            leave = leave.min(a.max(b));
            if enter > leave || enter >= 1. || leave <= 0. {
                return 1.;
            }
        }
        if dot(travel, travel) == 0. || enter < 0. && closing {
            0.
        } else if enter < 0. {
            1.
        } else {
            enter
        }
    }

    fn clip(&self, other: &Self, relative: V, travel: V, planes: &[f64], mut enter: f64) -> f64 {
        let mut leave = 1_f64;
        let mut closest = f64::INFINITY;
        let mut closing = false;
        for plane in planes.chunks_exact(4) {
            let n = self.world(xyz(plane));
            let gap = dot(relative, n) - other.radius(n) - plane[3];
            let speed = dot(travel, n);
            if -gap < closest {
                closest = -gap;
                closing = speed > 1e-9;
            }
            if speed.abs() < 1e-10 {
                if gap >= -1e-7 {
                    return 1.;
                }
            } else if speed > 0. {
                enter = enter.max(gap / speed);
            } else {
                leave = leave.min(gap / speed);
            }
            if enter >= leave {
                return 1.;
            }
        }
        if enter == 0. && dot(travel, travel) > 0. && !closing {
            1.
        } else {
            enter
        }
    }

    // For bevels the enclosing OBB can extend past the last visible vertex.
    // Finish the convex-vs-block SAT only on possible contacts.
    fn edge_overlap(&self, edges: &[f64], d: V, h: V) -> bool {
        let points: Vec<_> = edges.chunks_exact(3).map(|p| self.world(xyz(p))).collect();
        let separated = |axis: V| {
            if dot(axis, axis) < 1e-12 {
                return false;
            }
            let middle = dot(axis, d);
            let extent = dot(axis.map(f64::abs), h);
            let (mut above, mut below) = (false, false);
            for &point in &points {
                let value = dot(point, axis);
                above |= value > middle - extent;
                below |= value < middle + extent;
                if above && below {
                    return false;
                }
            }
            true
        };
        if WORLD.into_iter().any(separated) {
            return false;
        }
        for edge in points.chunks_exact(2) {
            let delta = sub(edge[1], edge[0]);
            if WORLD.into_iter().any(|axis| separated(cross(delta, axis))) {
                return false;
            }
        }
        true
    }
}

unsafe fn load(env: *mut JNIEnv, data: jdoubleArray) -> Option<Obb> {
    Some(Obb::unpack(&read(env, data)?))
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_bounds(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
) {
    let Some(mut raw) = read(env, data) else {
        return;
    };
    let body = Obb::unpack(&raw);
    raw[12..].copy_from_slice(&WORLD.map(|axis| body.radius(axis)));
    write(env, data, &raw);
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_contains(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
    planes: jdoubleArray,
    x: f64,
    y: f64,
    z: f64,
) -> jboolean {
    let Some(body) = load(env, data) else {
        return JNI_FALSE;
    };
    let p = [x, y, z];
    if planes.is_null() {
        return body.contains(p, None) as jboolean;
    }
    with_doubles(env, planes, |s| body.contains(p, Some(s))).unwrap_or(false) as jboolean
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_pick(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
    planes: jdoubleArray,
    x: f64,
    y: f64,
    z: f64,
    ex: f64,
    ey: f64,
    ez: f64,
) -> jdouble {
    let Some(body) = load(env, data) else {
        return -1.;
    };
    let (a, b) = ([x, y, z], [ex, ey, ez]);
    if planes.is_null() {
        return body.pick(a, b, None);
    }
    with_doubles(env, planes, |s| body.pick(a, b, Some(s))).unwrap_or(-1.)
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_contact(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
    other: jdoubleArray,
    planes: jdoubleArray,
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
    let Some(body) = load(env, data) else {
        return 1.;
    };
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
    let (gap, travel) = ([dx, dy, dz], [vx, vy, vz]);
    let start = body.sweep(&obstacle, gap, travel);
    if start >= 1. || planes.is_null() {
        return start;
    }
    with_doubles(env, planes, |s| body.clip(&obstacle, gap, travel, s, start)).unwrap_or(1.)
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_taperContact(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
    other: jdoubleArray,
    planes: jdoubleArray,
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
    let Some(body) = load(env, data) else {
        return 1.;
    };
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
    let Some(planes) = read::<{ taper::PLANES }>(env, planes) else {
        return 1.;
    };
    body.sweep_taper(&planes, &obstacle, [dx, dy, dz], [vx, vy, vz])
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeCore_edgeOverlap(
    env: *mut JNIEnv,
    _: jclass,
    data: jdoubleArray,
    edges: jdoubleArray,
    dx: f64,
    dy: f64,
    dz: f64,
    hx: f64,
    hy: f64,
    hz: f64,
) -> jboolean {
    let Some(body) = load(env, data) else {
        return JNI_FALSE;
    };
    with_doubles(env, edges, |s| {
        body.edge_overlap(s, [dx, dy, dz], [hx, hy, hz])
    })
    .unwrap_or(false) as jboolean
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parallel_rotated_boxes() {
        let (s, c) = 0.7_f64.sin_cos();
        let body = Obb {
            half: [0.1, 0.1, 1.5],
            axes: [[c, 0., -s], WORLD[1], [s, 0., c]],
        };
        let gap = body.world([0.6, 0., 0.]);
        assert_eq!(body.sweep(&body, gap, [0.; 3]), 1.);
        assert!((body.sweep(&body, gap, body.axes[0]) - 0.4).abs() < 1e-8);
    }

    #[test]
    fn ordinary_and_beveled_pick() {
        let body = Obb {
            half: [1.; 3],
            axes: WORLD,
        };
        let (a, b) = ([2., 0., 0.], [-2., 0., 0.]);
        assert_eq!(body.pick(a, b, None), 0.25);
        let planes = [1., 0., 0., 0.5, -1., 0., 0., 1.];
        assert_eq!(body.pick(a, b, Some(&planes)), 0.375);
        assert!(body.contains([0.75, 0., 0.], None));
        assert!(!body.contains([0.75, 0., 0.], Some(&planes)));
    }

    #[test]
    fn swept_edge_lets_a_block_into_the_empty_corner() {
        // Root chord z -1..1 at x=-1, tip chord -1..-0.5 at x=1.
        let planes = taper::planes(&(0, [[-0.1, 0.1, -1., 1.], [-0.1, 0.1, -1., -0.5]]), 1., 1.);
        let body = Obb {
            half: [1., 0.1, 1.],
            axes: WORLD,
        };
        let block = Obb {
            half: [0.1; 3],
            axes: WORLD,
        };
        let sweep = |gap, travel| body.sweep_taper(&planes, &block, gap, travel);
        // Ahead of the slanted edge but inside the enclosing box.
        assert_eq!(body.sweep(&block, [0.7, 0., 0.7], [0.; 3]), 0.);
        assert_eq!(sweep([0.7, 0., 0.7], [0.; 3]), 1.);
        assert_eq!(sweep([0.7, 0., -0.7], [0.; 3]), 0.);
        // At the near corner x=0.6 the edge lies at z=-0.2, 0.8 behind the block.
        let t = sweep([0.7, 0., 0.7], [0., 0., 2.]);
        assert!((t - 0.4).abs() < 1e-9, "{t}");
        assert_eq!(sweep([0.7, 0., 0.7], [0., 0., -2.]), 1.);
        // Touching parts may still separate.
        assert_eq!(sweep([0.7, 0., -0.3], [0., 0., 0.1]), 0.);
        assert_eq!(sweep([0.7, 0., -0.3], [0., 0., -0.1]), 1.);
    }
}
