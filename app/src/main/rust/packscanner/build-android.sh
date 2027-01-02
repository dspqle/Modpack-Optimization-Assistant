#!/usr/bin/env bash
# 交叉编译 Rust 扫描核心（libpackscanner.so）到 app/src/main/jniLibs/<abi>/
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-/opt/android-sdk/ndk/27.2.12479018}}"
API="${ANDROID_MIN_SDK:-24}"
OUT="$ROOT/../../jniLibs"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"

if [ ! -d "$TOOLCHAIN" ]; then
  echo "找不到 NDK 工具链: $TOOLCHAIN" >&2
  exit 1
fi

# 编译 GPU 计算着色器为 SPIR-V（gpu_vk.c 由 build.rs 用 NDK clang 编译并静态链接）
GLSLC="${GLSLC:-$NDK/shader-tools/linux-x86_64/glslc}"
if [ -x "$GLSLC" ]; then
  if [ ! -f "$ROOT/src/modsearch.spv" ] || [ "$ROOT/src/modsearch.comp" -nt "$ROOT/src/modsearch.spv" ]; then
    echo "==> 编译计算着色器 modsearch.comp -> modsearch.spv"
    "$GLSLC" --target-env=vulkan1.0 -O -o "$ROOT/src/modsearch.spv" "$ROOT/src/modsearch.comp"
  fi
fi

build_one() {
  local triple="$1" abi="$2" cc="$3"
  local env_key
  env_key="$(echo "$triple" | tr 'a-z-' 'A-Z_')"
  echo "==> $triple ($abi)"
  local linker="$TOOLCHAIN/${cc}"
  export CARGO_TARGET_${env_key}_LINKER="$linker"
  export CC_${triple//-/_}="$linker"
  # Android 15+ 的 16 KB 页设备要求 ELF LOAD 段按 0x4000 对齐，
  # 否则系统会拒绝加载 native 库（提示“不符合 16 KB 对齐要求”）。
  export CARGO_TARGET_${env_key}_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"
  cargo build --release --manifest-path "$ROOT/Cargo.toml" --target "$triple"
  mkdir -p "$OUT/$abi"
  cp "$ROOT/target/$triple/release/libpackscanner.so" "$OUT/$abi/libpackscanner.so"
  echo "    -> $OUT/$abi/libpackscanner.so"
}

build_one aarch64-linux-android arm64-v8a "aarch64-linux-android${API}-clang"
build_one armv7-linux-androideabi armeabi-v7a "armv7a-linux-androideabi${API}-clang"
build_one x86_64-linux-android x86_64 "x86_64-linux-android${API}-clang"
build_one i686-linux-android x86 "i686-linux-android${API}-clang"

echo "完成：已输出 4 个 ABI 的 libpackscanner.so"
