//! Batch throughput at 20 TPS with persistent workers and a rendezvous each tick.
//! No JNI, Minecraft world queries, rendering or network traffic.
use kvn_native::flight::{scenario, Aircraft};
use std::hint::black_box;
use std::sync::mpsc;
use std::thread;
use std::time::Instant;

const WARMUP: usize = 32;
const HZ: usize = 200;
type Batch = Vec<(Aircraft, [f64; 48])>;

fn advance(batch: &mut Batch, tick: usize) {
    for (plane, input) in batch {
        input[4] = tick as f64 * 0.05;
        let out = black_box(plane.tick(input, &[]).expect("invalid aircraft state"));
        input[5..8].copy_from_slice(&out[31..34]);
        input[8..11].copy_from_slice(&out[..3]);
        input[11..15].copy_from_slice(&out[34..38]);
        input[36] = out[27];
    }
}

fn measure(n: usize, workers: usize) -> (f64, Vec<[f64; 48]>) {
    let runs = (50_000 / n).max(500);
    let batch = |i| -> Batch {
        (i * n / workers..(i + 1) * n / workers)
            .map(|id| (Aircraft::default(), scenario(id % 4, HZ)))
            .collect()
    };
    thread::scope(|scope| {
        let mut main = batch(0);
        let mut pool = Vec::new();
        for i in 1..workers {
            let mut group = batch(i);
            let (start, jobs) = mpsc::sync_channel(1);
            let (finished, done) = mpsc::sync_channel(1);
            let handle = scope.spawn(move || {
                for tick in jobs {
                    advance(&mut group, tick);
                    finished.send(()).unwrap();
                }
                group
            });
            pool.push((start, done, handle));
        }
        let mut tick = |t| {
            for (start, _, _) in &pool {
                start.send(t).unwrap();
            }
            advance(&mut main, t);
            for (_, done, _) in &pool {
                done.recv().unwrap();
            }
        };
        (0..WARMUP).for_each(&mut tick);
        let start = Instant::now();
        (WARMUP..WARMUP + runs).for_each(tick);
        let us = start.elapsed().as_secs_f64() * 1e6 / runs as f64;
        for (start, _, handle) in pool {
            drop(start);
            main.extend(handle.join().unwrap());
        }
        (us, main.into_iter().map(|(_, input)| input).collect())
    })
}

fn main() {
    println!("hz,aircraft,threads,us_per_tick,speedup");
    for n in [1, 10, 25, 50, 100, 200] {
        let (baseline, expected) = measure(n, 1);
        println!("{HZ},{n},1,{baseline:.2},1.00");
        for workers in [2, 4, 6].into_iter().filter(|&w| w <= n) {
            let (us, actual) = measure(n, workers);
            // Allow for last-bit differences in floating-point operations on different threads.
            for (a, b) in expected.iter().flatten().zip(actual.iter().flatten()) {
                assert!(
                    (a - b).abs() <= 1e-8 * (1.0 + a.abs()),
                    "divergence with {workers} workers: {a} versus {b}"
                );
            }
            println!("{HZ},{n},{workers},{us:.2},{:.2}", baseline / us);
        }
    }
}
