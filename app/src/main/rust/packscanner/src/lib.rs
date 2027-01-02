//! 整合包扫描 Rust 核心的 JNI 入口。
//! 通过 Java 的 PrivilegedIO.execScan 复用 Root / Shizuku 权限执行枚举，
//! 枚举结果解析、镜像、元数据与有效性识别、多线程调度均在 Rust 中完成。

mod detect;
mod gpu;
mod hint;
mod json;
mod model;
mod progress;
mod scan;

use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE};
use jni::JNIEnv;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

fn cancel_map() -> &'static Mutex<HashMap<i64, Arc<AtomicBool>>> {
    static MAP: OnceLock<Mutex<HashMap<i64, Arc<AtomicBool>>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn scan_inner(
    env: &mut JNIEnv<'_>,
    roots: &JObjectArray<'_>,
    work_dir: &JString<'_>,
    threads: jint,
    task_id: jlong,
    use_gpu: bool,
) -> String {
    let len = env.get_array_length(roots).unwrap_or(0);
    let mut root_list: Vec<String> = Vec::new();
    for i in 0..len {
        let elem = match env.get_object_array_element(roots, i) {
            Ok(e) => e,
            Err(_) => continue,
        };
        let js = JString::from(elem);
        let value = env.get_string(&js).map(|s| String::from(s));
        if let Ok(s) = value {
            root_list.push(s);
        }
    }
    let work = env
        .get_string(work_dir)
        .map(|s| String::from(s))
        .unwrap_or_default();
    if work.is_empty() {
        progress::set(task_id, progress::PHASE_DONE, 1000);
        return "ERROR\t扫描缓存目录为空\nMETA\t0\t0\t0\t0\tpackscanner-rust/1.0\t0\n".to_string();
    }
    let cancel = Arc::new(AtomicBool::new(false));
    if let Ok(mut map) = cancel_map().lock() {
        map.insert(task_id, cancel.clone());
    }
    progress::set(task_id, progress::PHASE_ENUM, 0);
    let out = scan::run(env, &root_list, &PathBuf::from(&work), threads.max(0) as usize, cancel, use_gpu, task_id);
    if let Ok(mut map) = cancel_map().lock() {
        map.remove(&task_id);
    }
    out.text
}

#[no_mangle]
pub extern "system" fn Java_com_packoptimizer_app_RustScanner_nativeScan<'local>(
    mut env: JNIEnv<'local>,
    _this: JClass<'local>,
    roots: JObjectArray<'local>,
    work_dir: JString<'local>,
    threads: jint,
    task_id: jlong,
    use_gpu: jboolean,
) -> jstring {
    let text = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        scan_inner(&mut env, &roots, &work_dir, threads, task_id, use_gpu != JNI_FALSE)
    }))
    .unwrap_or_else(|_| {
        let _ = env.exception_clear();
        format!(
            "ERROR\tRust 扫描核心内部错误\n{}",
            "META\t0\t0\t0\t0\tpackscanner-rust/1.0\t0\n"
        )
    });
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_packoptimizer_app_RustScanner_nativeProgress<'local>(
    _env: JNIEnv<'local>,
    _this: JClass<'local>,
    task_id: jlong,
) -> jint {
    progress::get(task_id)
}

#[no_mangle]
pub extern "system" fn Java_com_packoptimizer_app_RustScanner_nativeCancel<'local>(
    _env: JNIEnv<'local>,
    _this: JClass<'local>,
    task_id: jlong,
) {
    if let Ok(map) = cancel_map().lock() {
        if let Some(flag) = map.get(&task_id) {
            flag.store(true, Ordering::Relaxed);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_packoptimizer_app_RustScanner_nativeVersion<'local>(
    env: JNIEnv<'local>,
    _this: JClass<'local>,
) -> jstring {
    match env.new_string(scan::SCANNER_VERSION) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
