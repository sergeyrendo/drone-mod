//! Small turbojet of the Geran-4. Fuel answers the lever at once, the shaft follows the
//! fuel with a lag, the thrust follows the shaft, and the aircraft follows the thrust.
//! Every quantity is a share of its value at full throttle.

/// Acceleration of the airframe at full thrust and zero speed, m/s².
pub const PUSH: f64 = 22.;
/// Seconds of full throttle in a full tank.
pub const TANK: f64 = 2400.;
/// Thrust rises much faster than the shaft speed.
const CURVE: f64 = 3.2;
const IDLE: f64 = 0.33;
const IDLE_FUEL: f64 = 0.2;
/// The starter turns the shaft up to this speed before any fuel goes in.
const LIGHT_OFF: f64 = 0.12;
const CRANKING: f64 = 0.19;
/// Air flowing through a dead engine keeps the wheel turning.
const WINDMILL: f64 = 0.16;

#[derive(Clone, Copy, Default, Debug)]
pub struct Turbine {
    pub shaft: f64,
    pub flame: f64,
    pub fuel: f64,
}

/// Fuel for a level speed, given as a share of the top speed. The engine controller adds
/// some while the aircraft is slower than that, as in a climb or right after launch, and
/// holds some back while it is faster, so that a closed throttle really slows it down.
pub fn demand(speed: f64, shortfall: f64) -> f64 {
    let trim = if shortfall > 0. { 0.5 } else { 0.35 };
    let shaft = speed.powf(2. / CURVE) + trim * shortfall.clamp(-0.3, 0.3);
    IDLE_FUEL + (1. - IDLE_FUEL) * ((shaft - IDLE) / (1. - IDLE)).clamp(0., 1.)
}

impl Turbine {
    /// Kept in the rotor slots, so that saving and client prediction carry it along.
    pub fn load(slots: &[f64; 4]) -> Self {
        Self { shaft: slots[0], flame: slots[1], fuel: slots[2] }
    }

    pub fn store(self, slots: &mut [f64; 4]) {
        *slots = [self.shaft, self.flame, self.fuel, 0.];
    }

    /// `demand` is None with the fuel shut off. `ram` is the airspeed as a share of the top speed.
    pub fn step(&mut self, demand: Option<f64>, ram: f64, dt: f64) {
        let Some(demand) = demand else {
            self.fuel -= self.fuel * (dt * 9.).min(1.);
            self.flame = (self.flame - dt * 3.).max(0.);
            self.shaft += (WINDMILL * ram.min(1.) - self.shaft) * (dt / 2.2);
            return;
        };
        let burning = self.flame > 0.05;
        let wanted = if !burning && self.shaft < LIGHT_OFF {
            0.
        } else if self.flame < 0.6 {
            IDLE_FUEL
        } else {
            demand
        };
        self.fuel += (wanted - self.fuel) * (dt * 5.).min(1.);
        if self.fuel > 0.1 && (burning || self.shaft >= LIGHT_OFF) {
            self.flame = (self.flame + dt * 2.2).min(1.);
        }
        // The starter lets go as the gas takes over the turbine.
        let driven = IDLE + (1. - IDLE) * ((self.fuel - IDLE_FUEL) / (1. - IDLE_FUEL)).max(0.);
        let target = CRANKING + (driven - CRANKING) * self.flame;
        // A slow wheel has little gas to drive it and takes longer.
        let lag = 0.6 + (0.4 + 0.8 * (1. - self.shaft) - 0.6) * self.flame;
        self.shaft += (target - self.shaft) * (dt / lag).min(1.);
    }

    pub fn thrust(&self) -> f64 {
        self.flame * self.shaft.powf(CURVE)
    }

    /// Thrust against the drag of level flight, m/s². They balance at the demanded speed.
    pub fn acceleration(&self, speed: f64) -> f64 {
        PUSH * (self.thrust() - speed * speed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const DT: f64 = 0.005;

    fn run(engine: &mut Turbine, demand: Option<f64>, seconds: f64) {
        for _ in 0..(seconds / DT).round() as usize {
            engine.step(demand, 0.65, DT);
        }
    }

    #[test]
    fn starter_then_flame_then_revs() {
        let cruise = Some(demand(0.65, 0.));
        let mut engine = Turbine::default();
        run(&mut engine, cruise, 0.5);
        assert!(engine.shaft > 0.08 && engine.flame == 0. && engine.thrust() == 0.);
        run(&mut engine, cruise, 0.4);
        assert!((0.05..0.7).contains(&engine.flame), "no light-up {engine:?}");
        assert!(engine.shaft < 0.2);
        run(&mut engine, cruise, 2.1);
        assert!(engine.flame == 1. && engine.shaft > 0.9 * 0.65f64.powf(2. / CURVE), "{engine:?}");
    }

    #[test]
    fn shaft_lags_the_fuel_and_thrust_balances_the_demanded_speed() {
        for speed in [0.43, 0.65, 0.8, 1.] {
            let mut engine = Turbine { shaft: 0.7, flame: 1., fuel: 0.7 };
            run(&mut engine, Some(demand(speed, 0.)), 12.);
            assert!(engine.acceleration(speed).abs() < 0.01, "{speed} {engine:?}");
        }
        let mut engine = Turbine { shaft: 0.58, flame: 1., fuel: 0.5 };
        run(&mut engine, Some(1.), 0.4);
        assert!(engine.fuel > 0.9 && engine.shaft < 0.8, "{engine:?}");
        run(&mut engine, Some(1.), 3.);
        assert!(engine.shaft > 0.98);
        // With the fuel cut the flame dies at once and the heavy wheel runs on.
        run(&mut engine, None, 0.4);
        assert!(engine.thrust() == 0. && engine.shaft > 0.8);
        run(&mut engine, None, 15.);
        assert!((engine.shaft - WINDMILL * 0.65).abs() < 0.01);
        run(&mut engine, Some(0.7), 4.);
        assert!(engine.flame == 1. && engine.shaft > 0.6, "no relight {engine:?}");
    }
}
