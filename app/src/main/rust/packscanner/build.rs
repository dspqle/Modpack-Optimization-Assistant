use std::env;
use std::fs;
use std::path::PathBuf;
use std::process::Command;

fn main() {
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
    let out = PathBuf::from(env::var("OUT_DIR").unwrap());
    let src = manifest.join("src").join("gpu_vk.c");
    println!("cargo:rerun-if-changed=src/gpu_vk.c");
    println!("cargo:rerun-if-changed=src/modsearch.spv");

    let target = env::var("TARGET").unwrap_or_default();
    let is_android = target.contains("android");

    let (cc, ar) = if is_android {
        let env_key = format!("CC_{}", target.replace('-', "_"));
        let ndk = env::var("ANDROID_NDK_HOME")
            .or_else(|_| env::var("ANDROID_NDK_ROOT"))
            .unwrap_or_else(|_| "/opt/android-sdk/ndk/27.2.12479018".to_string());
        let toolchain = PathBuf::from(&ndk)
            .join("toolchains/llvm/prebuilt/linux-x86_64/bin");
        let cc = env::var(&env_key).unwrap_or_else(|_| {
            let cc_prefix = if target.starts_with("aarch64") {
                "aarch64-linux-android"
            } else if target.starts_with("armv7") {
                "armv7a-linux-androideabi"
            } else if target.starts_with("x86_64") {
                "x86_64-linux-android"
            } else {
                "i686-linux-android"
            };
            toolchain.join(format!("{}{}-clang", cc_prefix, 24)).to_string_lossy().into_owned()
        });
        let ar = toolchain.join("llvm-ar").to_string_lossy().into_owned();
        (cc, ar)
    } else {
        (
            env::var("CC").unwrap_or_else(|_| "cc".to_string()),
            env::var("AR").unwrap_or_else(|_| "ar".to_string()),
        )
    };

    let obj = out.join("gpu_vk.o");
    let lib = out.join("libgpu_vk.a");
    let mut compiled = Command::new(&cc)
        .arg("-c")
        .arg(&src)
        .arg("-o")
        .arg(&obj)
        .arg("-O2")
        .arg("-fPIC")
        .arg("-std=c11")
        .arg("-Wno-unused-function")
        .status()
        .map(|s| s.success())
        .unwrap_or(false);
    if !compiled {
        if is_android {
            panic!("编译 gpu_vk.c 失败（Android NDK 工具链不可用）");
        }
        // 桌面测试环境缺少 Vulkan 头文件时使用占位实现，保证 cargo test 可运行
        let stub = out.join("gpu_vk_stub.c");
        let code = r#"
#include <stdint.h>
int po_gpu_init(const uint32_t* spv, uint32_t bytes) { (void)spv; (void)bytes; return -1; }
int po_gpu_available(void) { return 0; }
const char* po_gpu_name(void) { return ""; }
const char* po_gpu_error(void) { return "desktop build without Vulkan headers"; }
const char* po_gpu_kind(void) { return "none"; }
int po_gpu_modsearch(const uint32_t* t, uint32_t tb, const uint32_t* o, uint32_t c, uint32_t* out) {
    (void)t; (void)tb; (void)o; (void)c; (void)out; return -1;
}
"#;
        fs::write(&stub, code).unwrap();
        compiled = Command::new(&cc)
            .arg("-c")
            .arg(&stub)
            .arg("-o")
            .arg(&obj)
            .arg("-fPIC")
            .status()
            .map(|s| s.success())
            .unwrap_or(false);
        if !compiled {
            panic!("编译桌面占位 gpu 模块失败");
        }
    }
    let ar_ok = Command::new(&ar)
        .arg("rcs")
        .arg(&lib)
        .arg(&obj)
        .status()
        .map(|s| s.success())
        .unwrap_or(false);
    if !ar_ok {
        panic!("打包 libgpu_vk.a 失败");
    }
    println!("cargo:rustc-link-search=native={}", out.display());
    println!("cargo:rustc-link-lib=static=gpu_vk");
    println!("cargo:rustc-link-lib=dl");
}
