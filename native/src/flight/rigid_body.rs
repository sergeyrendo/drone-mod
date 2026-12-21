use glam::{DQuat, DVec3};
pub const G: f64 = 9.81;
pub const RHO: f64 = 1.225;
#[derive(Clone, Copy, Default)]
pub struct Body {
    pub position: DVec3,
    pub velocity: DVec3,
    pub q: DQuat,
    pub omega: DVec3,
}
impl Body {
    pub fn angles(&self) -> DVec3 {
        let (y, x, z) = self.q.to_euler(glam::EulerRot::YXZ);
        DVec3::new(x, -y, z)
    }
    pub fn step(&mut self, acceleration: DVec3, torque: DVec3, inertia: DVec3, dt: f64) -> DVec3 {
        // Midpoint Euler rigid body equation in principal axes. Exponential map
        // keeps the rotation on SO(3), even during continuous rolls.
        let alpha = |w: DVec3| (torque - w.cross(inertia * w)) / inertia;
        let mid = self.omega + alpha(self.omega) * (dt * 0.5);
        let angular_accel = alpha(mid);
        self.q = (self.q * DQuat::from_scaled_axis(mid * dt)).normalize();
        self.omega += angular_accel * dt;
        self.position += (self.velocity + acceleration * (0.5 * dt)) * dt;
        self.velocity += acceleration * dt;
        angular_accel
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn isolated_rigid_body_conserves_energy_and_momentum() {
        let i = DVec3::new(0.021, 0.038, 0.024);
        let mut b = Body {
            velocity: DVec3::new(-6., 2., 11.),
            omega: DVec3::new(1.3, -1.7, 0.9),
            ..Body::default()
        };
        let energy =
            |b: &Body| 0.5 * (1.5 * b.velocity.length_squared() + b.omega.dot(b.omega * i));
        let initial = energy(&b);
        let linear = b.velocity * 1.5;
        let angular = b.q * (i * b.omega);
        for _ in 0..10000 {
            b.step(DVec3::ZERO, DVec3::ZERO, i, 0.005);
        }
        assert_eq!(b.velocity * 1.5, linear);
        assert!((energy(&b) - initial).abs() < 1e-6);
        assert!((b.q * (i * b.omega)).distance(angular) < 0.0001);
    }
}
