use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray};
use jni::sys::{jfloat, jint};
use jni::JNIEnv;

use crate::core;

fn null_floats<'l>() -> JFloatArray<'l> {
    unsafe { JFloatArray::from_raw(ptr::null_mut()) }
}

fn null_ints<'l>() -> JIntArray<'l> {
    unsafe { JIntArray::from_raw(ptr::null_mut()) }
}

fn read_ints(env: &mut JNIEnv, array: &JIntArray) -> Option<Vec<i32>> {
    let len = env.get_array_length(array).ok()? as usize;
    let mut buffer = vec![0i32; len];
    env.get_int_array_region(array, 0, &mut buffer).ok()?;
    Some(buffer)
}

fn read_floats(env: &mut JNIEnv, array: &JFloatArray) -> Option<Vec<f32>> {
    let len = env.get_array_length(array).ok()? as usize;
    let mut buffer = vec![0f32; len];
    env.get_float_array_region(array, 0, &mut buffer).ok()?;
    Some(buffer)
}

/// `NativeVision.preprocess(pixels, srcW, srcH, dstW, dstH, mean, std): FloatArray?`
#[no_mangle]
pub extern "system" fn Java_org_koitharu_kotatsu_mtl_ai_NativeVision_preprocess<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    pixels: JIntArray<'l>,
    src_w: jint,
    src_h: jint,
    dst_w: jint,
    dst_h: jint,
    mean: JFloatArray<'l>,
    std: JFloatArray<'l>,
) -> JFloatArray<'l> {
    let run = catch_unwind(AssertUnwindSafe(|| {
        let pixels = read_ints(&mut env, &pixels)?;
        let mean = read_floats(&mut env, &mean)?;
        let std = read_floats(&mut env, &std)?;
        if mean.len() < 3 || std.len() < 3 || src_w <= 0 || src_h <= 0 || dst_w <= 0 || dst_h <= 0 {
            return None;
        }
        let (sw, sh, dw, dh) = (src_w as usize, src_h as usize, dst_w as usize, dst_h as usize);
        if pixels.len() < sw * sh {
            return None;
        }
        let out = core::preprocess(&pixels, sw, sh, dw, dh, [mean[0], mean[1], mean[2]], [std[0], std[1], std[2]]);
        let array = env.new_float_array(out.len() as jint).ok()?;
        env.set_float_array_region(&array, 0, &out).ok()?;
        Some(array)
    }));
    run.ok().flatten().unwrap_or_else(null_floats)
}

/// `NativeVision.components(map, width, height, threshold, minCells, boxScore, minSide): IntArray?`
#[no_mangle]
pub extern "system" fn Java_org_koitharu_kotatsu_mtl_ai_NativeVision_components<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    map: JFloatArray<'l>,
    width: jint,
    height: jint,
    threshold: jfloat,
    min_cells: jint,
    box_score: jfloat,
    min_side: jint,
) -> JIntArray<'l> {
    let run = catch_unwind(AssertUnwindSafe(|| {
        let map = read_floats(&mut env, &map)?;
        if width <= 0 || height <= 0 || map.len() < (width as usize) * (height as usize) {
            return None;
        }
        let boxes = core::components(
            &map,
            width as usize,
            height as usize,
            threshold,
            min_cells.max(0) as usize,
            box_score,
            min_side.max(0) as usize,
        );
        let array = env.new_int_array(boxes.len() as jint).ok()?;
        env.set_int_array_region(&array, 0, &boxes).ok()?;
        Some(array)
    }));
    run.ok().flatten().unwrap_or_else(null_ints)
}

/// `NativeCrypto.pbkdf2(password, salt, iterations, bits): ByteArray?`
#[no_mangle]
pub extern "system" fn Java_org_koitharu_kotatsu_secret_NativeCrypto_pbkdf2<'l>(
    env: JNIEnv<'l>,
    _class: JClass<'l>,
    password: JByteArray<'l>,
    salt: JByteArray<'l>,
    iterations: jint,
    bits: jint,
) -> JByteArray<'l> {
    let run = catch_unwind(AssertUnwindSafe(|| {
        if iterations <= 0 || bits <= 0 || bits % 8 != 0 {
            return None;
        }
        let password = env.convert_byte_array(&password).ok()?;
        let salt = env.convert_byte_array(&salt).ok()?;
        let out = core::pbkdf2_sha256(&password, &salt, iterations as u32, (bits / 8) as usize);
        env.byte_array_from_slice(&out).ok()
    }));
    run.ok().flatten().unwrap_or_else(|| unsafe { JByteArray::from_raw(ptr::null_mut()) })
}
