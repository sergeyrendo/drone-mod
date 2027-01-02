//! Straight wedge for swept wings, fins and the nose: a rectangle at each end
//! of one local axis, joined by flat faces. Six planes describe it completely.
pub(crate) type V = [f64; 3];
/// Axis and both ends as [low, high, low, high] over the two remaining axes,
/// relative to the centre of the enclosing box.
pub(crate) type Taper = (usize, [[f64; 4]; 2]);
/// Six outward planes (normal, distance) in the order of the ends and the sides.
pub(crate) const PLANES: usize = 24;

fn across(axis: usize) -> [usize; 2] {
    [(axis == 0) as usize, 2 - (axis == 2) as usize]
}

pub(crate) fn planes(&(axis, ends): &Taper, half: f64, unit: f64) -> [f64; PLANES] {
    let mut out = [0.; PLANES];
    for side in 0..2 {
        out[side * 4 + axis] = side as f64 * 2. - 1.;
        out[side * 4 + 3] = half;
    }
    for i in 0..4 {
        let (near, far) = (ends[0][i] * unit, ends[1][i] * unit);
        let slope = (far - near) / (2. * half);
        let scale = (i as f64 % 2. * 2. - 1.) / slope.hypot(1.);
        let plane = &mut out[8 + i * 4..][..4];
        plane[across(axis)[i / 2]] = scale;
        plane[axis] = -slope * scale;
        plane[3] = (near + far) / 2. * scale;
    }
    out
}

/// Corner `4 * end + 2 * u + v`, with every index running from low to high.
pub(crate) fn corners(planes: &[f64]) -> [V; 8] {
    let axis = (0..3).find(|&i| planes[i] != 0.).unwrap_or(0);
    let side = across(axis);
    std::array::from_fn(|i| {
        let mut point = [0.; 3];
        point[axis] = if i < 4 { -planes[3] } else { planes[7] };
        for (k, high) in [(0, i >> 1 & 1), (1, i & 1)] {
            let plane = &planes[8 + (2 * k + high) * 4..];
            point[side[k]] = (plane[3] - plane[axis] * point[axis]) / plane[side[k]];
        }
        point
    })
}

/// Index pairs of the six distinct edge directions.
pub(crate) const EDGES: [[usize; 2]; 6] = [[0, 4], [1, 5], [2, 6], [3, 7], [0, 2], [0, 1]];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn planes_and_corners_describe_the_same_wedge() {
        for axis in 0..3 {
            let shape: Taper = (axis, [[-3., 1., -8., 9.], [-0.5, 0.5, -8., -2.]]);
            let planes = planes(&shape, 2., 0.5);
            for (i, point) in corners(&planes).into_iter().enumerate() {
                let [u, v] = across(axis);
                assert_eq!(point[axis], if i < 4 { -2. } else { 2. });
                let end = shape.1[i / 4];
                assert!((point[u] - end[i / 2 % 2] * 0.5).abs() < 1e-12);
                assert!((point[v] - end[2 + i % 2] * 0.5).abs() < 1e-12);
                for plane in planes.chunks_exact(4) {
                    let d: f64 = (0..3).map(|k| plane[k] * point[k]).sum();
                    assert!(d <= plane[3] + 1e-12);
                }
            }
        }
    }
}
