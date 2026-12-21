use kvn_native::flight::{scenario, Aircraft};
use std::hint::black_box;
use std::time::Instant;

fn main() {
    for hz in [100, 200, 400, 500, 1000] {
        for n in [1, 10, 25, 50, 100, 200] {
            let mut planes: Vec<_> = (0..n)
                .map(|id| (Aircraft::default(), scenario(id % 4, hz)))
                .collect();
            let runs = (12000 / n).max(100);
            let start = Instant::now();
            for tick in 0..runs {
                for (plane, input) in &mut planes {
                    input[4] = tick as f64 * 0.05;
                    let result = black_box(plane.tick(input, &[]).unwrap());
                    input[5..8].copy_from_slice(&result[31..34]);
                    input[8..11].copy_from_slice(&result[..3]);
                    input[36] = result[27];
                    input[11..15].copy_from_slice(&result[34..38]);
                }
            }
            let us = start.elapsed().as_secs_f64() * 1e6 / runs as f64;
            println!("{hz} Hz {n:3} craft: {us:.2} us/tick, {:.1} ns/substep/craft, {:.2}% of one core, {} bytes state", us*20000.0/(hz*n) as f64, us/500., std::mem::size_of::<Aircraft>()*n);
        }
    }
}
