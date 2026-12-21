//! KVN gameplay and geometry. The JVM owns all mutable per-entity state.
//! JNI calls copy numeric data only and retain no Java references.
mod airframe;
mod animation;
pub mod arrays;
mod ballistics;
mod client;
mod collision;
mod common;
mod drive;
mod fiber;
pub mod flight;
mod scan;
mod suspension;
