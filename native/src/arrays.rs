//! Checked, call-scoped JNI access. No pointers survive a native call.
//! All entry points require the JNIEnv and array type from the corresponding
//! Java declaration. On bad lengths we leave a Java exception pending.
use jni_sys::*;

unsafe fn length(env: *mut JNIEnv, array: jarray) -> Option<usize> {
    let jni = &**env;
    if array.is_null() {
        let class = jni.FindClass.unwrap()(env, c"java/lang/NullPointerException".as_ptr());
        if !class.is_null() {
            jni.ThrowNew.unwrap()(env, class, c"Missing native input".as_ptr());
        }
        None
    } else {
        Some(jni.GetArrayLength.unwrap()(env, array) as usize)
    }
}

pub(crate) unsafe fn check(env: *mut JNIEnv, array: jarray, n: usize) -> bool {
    match length(env, array) {
        Some(size) if size == n => true,
        Some(_) => {
            let jni = &**env;
            let class = jni.FindClass.unwrap()(env, c"java/lang/IllegalArgumentException".as_ptr());
            if !class.is_null() {
                jni.ThrowNew.unwrap()(env, class, c"Incorrect native array length".as_ptr());
            }
            false
        }
        None => false,
    }
}

macro_rules! array_io {
    ($read:ident, $write:ident, $ty:ty, $array:ty, $get:ident, $set:ident) => {
        /// # Safety
        /// Both arguments must come from this thread's JNI call with the given Java array type.
        pub unsafe fn $read<const N: usize>(env: *mut JNIEnv, array: $array) -> Option<[$ty; N]> {
            if !check(env, array, N) {
                return None;
            }
            let mut values = [0 as $ty; N];
            (**env).$get.unwrap()(env, array, 0, N as jsize, values.as_mut_ptr());
            Some(values)
        }

        /// # Safety
        /// Both JNI arguments must come from this thread's call with the given Java array type.
        pub unsafe fn $write<const N: usize>(env: *mut JNIEnv, array: $array, values: &[$ty; N]) {
            if check(env, array, N) {
                (**env).$set.unwrap()(env, array, 0, N as jsize, values.as_ptr());
            }
        }
    };
}

array_io!(
    read,
    write,
    f64,
    jdoubleArray,
    GetDoubleArrayRegion,
    SetDoubleArrayRegion
);
array_io!(
    read_float,
    write_float,
    f32,
    jfloatArray,
    GetFloatArrayRegion,
    SetFloatArrayRegion
);
array_io!(
    read_int,
    write_int,
    i32,
    jintArray,
    GetIntArrayRegion,
    SetIntArrayRegion
);

/// # Safety
/// `array` must be a Java double[] not mutated during the current JNI call.
pub unsafe fn with_doubles<T>(
    env: *mut JNIEnv,
    array: jdoubleArray,
    f: impl FnOnce(&[f64]) -> T,
) -> Option<T> {
    let len = length(env, array)?;
    if len == 0 {
        return Some(f(&[]));
    }
    let jni = &**env;
    let data = jni.GetDoubleArrayElements.unwrap()(env, array, std::ptr::null_mut());
    if data.is_null() {
        return None;
    }
    // Release the borrowed storage even when the solver unwinds.
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        f(std::slice::from_raw_parts(data, len))
    }));
    jni.ReleaseDoubleArrayElements.unwrap()(env, array, data, JNI_ABORT);
    Some(result.unwrap_or_else(|payload| std::panic::resume_unwind(payload)))
}

/// # Safety
/// `array` must be a Java float[] not mutated during the current JNI call.
pub unsafe fn with_floats<T>(
    env: *mut JNIEnv,
    array: jfloatArray,
    f: impl FnOnce(&[f32]) -> T,
) -> Option<T> {
    let len = length(env, array)?;
    if len == 0 {
        return Some(f(&[]));
    }
    let jni = &**env;
    let data = jni.GetFloatArrayElements.unwrap()(env, array, std::ptr::null_mut());
    if data.is_null() {
        return None;
    }
    let result = f(std::slice::from_raw_parts(data, len));
    jni.ReleaseFloatArrayElements.unwrap()(env, array, data, JNI_ABORT);
    Some(result)
}
