use glam::DVec3;
/// Coherent gusts advected through the world. The same point and game time
/// yield identical samples on a dedicated server and a predicting client.
pub fn field(p: DVec3, t: f64, speed: f64, storm: f64) -> DVec3 {
    let x = (p.x + speed * t) * 0.041;
    let z = p.z * 0.058;
    let eddy = (x * 3.1 + z * 2.7 + t * 2.35).sin();
    let gust = 0.25 * (x + t * 0.85).sin() + 0.11 * eddy;
    DVec3::new(
        -1. - gust,
        0.05 * (x - z + t).sin() + 0.04 * eddy,
        0.18 * (z + t * 0.6).cos(),
    ) * speed
        * (1. + storm)
}
