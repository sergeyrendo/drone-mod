//! No native addresses cross JNI. An ID is never reused in the VM lifetime.
use super::Aircraft;
use crate::arrays::{read, with_doubles, write};
use jni_sys::{jboolean, jclass, jdoubleArray, jlong, JNIEnv};
use std::{
    collections::HashMap,
    panic::catch_unwind,
    sync::{
        atomic::{AtomicI64, Ordering},
        LazyLock, Mutex,
    },
};
static NEXT: AtomicI64 = AtomicI64::new(1);
static FLEET: LazyLock<Mutex<HashMap<i64, Aircraft>>> = LazyLock::new(Default::default);

#[test]
fn release_drops_every_handle_and_never_resurrects_one() {
    let start = FLEET.lock().unwrap().len();
    let mut last = 0;
    for _ in 0..10000 {
        let id = Java_dev_kvn_NativeFlight_create(std::ptr::null_mut(), std::ptr::null_mut());
        assert!(id > last);
        Java_dev_kvn_NativeFlight_release(std::ptr::null_mut(), std::ptr::null_mut(), id);
        last = id;
    }
    assert_eq!(FLEET.lock().unwrap().len(), start);
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeFlight_create(_: *mut JNIEnv, _: jclass) -> jlong {
    catch_unwind(|| {
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        if id <= 0 {
            return 0;
        }
        FLEET
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .insert(id, Aircraft::default());
        id
    })
    .unwrap_or(0)
}

#[no_mangle]
extern "system" fn Java_dev_kvn_NativeFlight_release(_: *mut JNIEnv, _: jclass, id: jlong) {
    let _ = catch_unwind(|| {
        FLEET.lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
    });
}

#[no_mangle]
unsafe extern "system" fn Java_dev_kvn_NativeFlight_advance(
    env: *mut JNIEnv,
    _: jclass,
    id: jlong,
    input: jdoubleArray,
    geometry: jdoubleArray,
    output: jdoubleArray,
) -> jboolean {
    // SAFETY: VM supplies a valid JNIEnv and double[] arguments for this invocation.
    // Region helpers verify lengths. The contact slice is read-only and call-scoped.
    catch_unwind(|| {
        let v = read::<48>(env, input)?;
        let mut state = *FLEET.lock().ok()?.get(&id)?;
        let start = std::time::Instant::now();
        let mut result = with_doubles(env, geometry, |world| state.tick(&v, world))??;
        result[26] = start.elapsed().as_secs_f64() * 1e6;
        write(env, output, &result);
        if (**env).ExceptionCheck.unwrap()(env) != 0 {
            return None;
        }
        *FLEET.lock().ok()?.get_mut(&id)? = state;
        Some(())
    })
    .ok()
    .flatten()
    .is_some() as jboolean
}
