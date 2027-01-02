//! GPU 加速（Vulkan 计算着色器）模组文件名检索与分类。
//! 通过 gpu_vk.c 动态加载 libvulkan.so，设备不支持或任何异常时安全回退 CPU。

use std::ffi::CStr;
use std::os::raw::c_char;
use std::sync::{Mutex, OnceLock};

const SPV: &[u8] = include_bytes!("modsearch.spv");

extern "C" {
    fn po_gpu_init(spv: *const u32, spv_bytes: u32) -> i32;
    fn po_gpu_available() -> i32;
    fn po_gpu_name() -> *const c_char;
    fn po_gpu_error() -> *const c_char;
    fn po_gpu_kind() -> *const c_char;
    fn po_gpu_modsearch(
        text_words: *const u32,
        text_bytes: u32,
        offsets: *const u32,
        count: u32,
        out_words: *mut u32,
    ) -> i32;
}

pub const FLAG_DISABLED: u32 = 1;
pub const FLAG_OLD: u32 = 2;
pub const FLAG_MOD_FILE: u32 = 4;
pub const FLAG_OPTIFINE: u32 = 8;
pub const FLAG_CLEANROOM_RELAUNCHER: u32 = 16;
pub const FLAG_OVERFLOW: u32 = 64;

#[derive(Debug, Clone, Default)]
pub struct GpuInfo {
    pub available: bool,
    pub name: String,
    pub kind: String,
    pub error: String,
}

#[derive(Debug, Clone)]
pub struct GpuMod {
    /// GPU 计算得到的 ASCII 小写文件名（仅 ASCII 且长度安全时可用）
    pub lower: String,
    pub flags: u32,
}

fn cstr(ptr: *const c_char) -> String {
    if ptr.is_null() {
        return String::new();
    }
    unsafe { CStr::from_ptr(ptr).to_string_lossy().into_owned() }
}

pub fn init() -> GpuInfo {
    static INFO: OnceLock<GpuInfo> = OnceLock::new();
    INFO.get_or_init(|| {
        let mut words: Vec<u32> = vec![0u32; (SPV.len() + 3) / 4];
        unsafe {
            std::ptr::copy_nonoverlapping(SPV.as_ptr(), words.as_mut_ptr() as *mut u8, SPV.len());
        }
        let rc = unsafe { po_gpu_init(words.as_ptr(), SPV.len() as u32) };
        let available = rc == 0 && unsafe { po_gpu_available() } != 0;
        if available {
            GpuInfo {
                available: true,
                name: cstr(unsafe { po_gpu_name() }),
                kind: cstr(unsafe { po_gpu_kind() }),
                error: String::new(),
            }
        } else {
            GpuInfo {
                available: false,
                name: String::new(),
                kind: String::new(),
                error: cstr(unsafe { po_gpu_error() }),
            }
        }
    })
    .clone()
}

/// 批量在 GPU 上完成文件名的 ASCII 小写化与模组后缀/特征分类。
/// 输入按实例分组，返回结构与输入一一对应；单条超长/非 ASCII 名称返回 None 由 CPU 回退。
static GPU_LOCK: Mutex<()> = Mutex::new(());

pub fn classify_batch(names_per_inst: &[Vec<String>]) -> Option<Vec<Vec<Option<GpuMod>>>> {
    let info = init();
    if !info.available {
        return None;
    }
    // Vulkan 设备/命令缓冲区为进程内共享资源，串行化调用避免并发提交冲突
    let _guard = GPU_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let total: usize = names_per_inst.iter().map(|v| v.len()).sum();
    let mut out: Vec<Vec<Option<GpuMod>>> = names_per_inst
        .iter()
        .map(|v| vec![None; v.len()])
        .collect();
    if total == 0 {
        return Some(out);
    }
    if total > u32::MAX as usize / 64 {
        return None;
    }

    let mut offsets: Vec<u32> = Vec::with_capacity(total + 1);
    let mut text: Vec<u8> = Vec::new();
    offsets.push(0);
    for names in names_per_inst {
        for n in names {
            text.extend_from_slice(n.as_bytes());
            if text.len() > u32::MAX as usize / 2 {
                return None;
            }
            offsets.push(text.len() as u32);
        }
    }
    let mut text_words: Vec<u32> = vec![0u32; std::cmp::max(1, (text.len() + 3) / 4)];
    for (i, b) in text.iter().enumerate() {
        text_words[i >> 2] |= (*b as u32) << ((i & 3) * 8);
    }
    let mut out_words: Vec<u32> = vec![0u32; total * 64];
    let rc = unsafe {
        po_gpu_modsearch(
            text_words.as_ptr(),
            text.len() as u32,
            offsets.as_ptr(),
            total as u32,
            out_words.as_mut_ptr(),
        )
    };
    if rc != 0 {
        return None;
    }

    let mut idx = 0usize;
    for (names, group) in names_per_inst.iter().zip(out.iter_mut()) {
        for (slot, name) in group.iter_mut().zip(names.iter()) {
            let base = idx * 64;
            let flags = out_words[base];
            let len = out_words[base + 1] as usize;
            if flags & FLAG_OVERFLOW == 0 && name.is_ascii() && len == name.len() {
                let mut bytes = Vec::with_capacity(len);
                for j in 0..len {
                    let w = out_words[base + 2 + (j >> 2)];
                    bytes.push(((w >> ((j & 3) * 8)) & 0xFF) as u8);
                }
                if let Ok(lower) = String::from_utf8(bytes) {
                    *slot = Some(GpuMod { lower, flags });
                }
            }
            idx += 1;
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn gpu_classify_matches_cpu_if_available() {
        let info = init();
        if !info.available {
            eprintln!("GPU/Vulkan 不可用，跳过 GPU 测试: {}", info.error);
            return;
        }
        let groups = vec![vec![
            "Sodium-Fabric-0.5.3.jar".to_string(),
            "Old.jar.disabled".to_string(),
            "Bad.jar.old".to_string(),
            "OptiFine_1.20.1.jar".to_string(),
            "CleanroomRelauncher-1.0.jar".to_string(),
            "notes.txt".to_string(),
        ]];
        let res = classify_batch(&groups).expect("GPU classify failed");
        let items = &res[0];
        let a = items[0].as_ref().unwrap();
        assert_eq!(a.lower, "sodium-fabric-0.5.3.jar");
        assert_eq!(a.flags & FLAG_MOD_FILE, FLAG_MOD_FILE);
        assert_eq!(a.flags & FLAG_DISABLED, 0);
        let b = items[1].as_ref().unwrap();
        assert_ne!(b.flags & FLAG_DISABLED, 0);
        assert_ne!(b.flags & FLAG_MOD_FILE, 0);
        let c = items[2].as_ref().unwrap();
        assert_ne!(c.flags & FLAG_OLD, 0);
        let d = items[3].as_ref().unwrap();
        assert_ne!(d.flags & FLAG_OPTIFINE, 0);
        let e = items[4].as_ref().unwrap();
        assert_ne!(e.flags & FLAG_CLEANROOM_RELAUNCHER, 0);
        let f = items[5].as_ref().unwrap();
        assert_eq!(f.flags & FLAG_MOD_FILE, 0);
    }
}
