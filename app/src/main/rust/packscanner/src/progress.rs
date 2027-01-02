//! 扫描进度上报：Rust 扫描线程更新全局进度，Java 轮询读取用于绘制进度条。
//! 编码：value = phase * 10000 + permille（0..1000）。
//! phase: 0=枚举目录 1=GPU 预处理 2=识别实例 3=生成结果 4=完成

use std::sync::atomic::{AtomicI32, AtomicI64, Ordering};

pub const PHASE_ENUM: i32 = 0;
pub const PHASE_GPU: i32 = 1;
pub const PHASE_DETECT: i32 = 2;
pub const PHASE_FINISH: i32 = 3;
pub const PHASE_DONE: i32 = 4;

static PROGRESS_TASK: AtomicI64 = AtomicI64::new(0);
static PROGRESS_VALUE: AtomicI32 = AtomicI32::new(-1);

pub fn set(task_id: i64, phase: i32, permille: i32) {
    if task_id == 0 {
        return;
    }
    let p = permille.clamp(0, 1000);
    PROGRESS_TASK.store(task_id, Ordering::SeqCst);
    PROGRESS_VALUE.store(phase * 10000 + p, Ordering::SeqCst);
}

pub fn get(task_id: i64) -> i32 {
    if task_id == 0 || PROGRESS_TASK.load(Ordering::SeqCst) != task_id {
        return -1;
    }
    PROGRESS_VALUE.load(Ordering::SeqCst)
}
