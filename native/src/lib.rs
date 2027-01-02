//! KVN gameplay and geometry. The flight registry owns per-aircraft dynamics.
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
mod fire;
pub mod flight;
mod scan;
mod suspension;
mod taper;

/// Bump alongside NativeLoader.API_VERSION when the interface or data layout changes.
#[no_mangle]
pub extern "system" fn Java_dev_kvn_NativeLoader_apiVersion(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
) -> jni_sys::jint {
    5
}
