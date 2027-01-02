//! 扫描核心：单次提权调用枚举全部启动器目录 + 线程池内存识别，输出供 Java 解析的 TSV。

use std::collections::{BTreeMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Instant, SystemTime, UNIX_EPOCH};

use jni::objects::{JByteArray, JObject, JValue};
use jni::JNIEnv;

use crate::detect::{detect_raw_gpu, validate};
use crate::gpu::{self, GpuInfo, GpuMod};
use crate::model::{InstOut, RawFile, RawInstance};
use crate::progress;

const SCAN_SCRIPT: &str = include_str!("scan_script.sh");
pub const SCANNER_VERSION: &str = "packscanner-rust/1.2";
const EXEC_TIMEOUT_MS: i64 = 600_000;

pub struct ScanOutput {
    pub text: String,
}

pub struct RootOutcome {
    pub root: String,
    pub exists: bool,
    pub error: String,
    pub instances: Vec<RawInstance>,
}

fn shell_quote(s: &str) -> String {
    format!("'{}'", s.replace('\'', "'\\''"))
}

enum ExecResult {
    Ok(Vec<u8>),
    Cancelled,
    Err(String),
}

/// 通过 JNI 调用 Java 侧 PrivilegedIO.execScan，以 Root / Shizuku 权限执行枚举脚本。
/// 完整脚本经标准输入送入 `sh -s`，避免超长命令行参数；task_id 用于暂停时中断提权进程。
fn java_exec(env: &mut JNIEnv<'_>, task_id: i64, script: &str) -> ExecResult {
    let jscript = match env.new_string(script) {
        Ok(s) => s,
        Err(e) => return ExecResult::Err(format!("构造脚本参数失败: {}", e)),
    };
    let jscript_obj = JObject::from(jscript);
    let args = [
        JValue::Object(&jscript_obj),
        JValue::Long(EXEC_TIMEOUT_MS),
        JValue::Long(task_id),
    ];
    let ret = env.call_static_method(
        "com/packoptimizer/app/PrivilegedIO",
        "execScan",
        "(Ljava/lang/String;JJ)[B",
        &args,
    );
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
        return ExecResult::Err("提权扫描命令执行异常（权限不足或进程启动失败）".to_string());
    }
    let val = match ret {
        Ok(v) => v,
        Err(e) => return ExecResult::Err(format!("调用 execScan 失败: {}", e)),
    };
    let obj = match val.l() {
        Ok(o) => o,
        Err(e) => return ExecResult::Err(format!("返回值解析失败: {}", e)),
    };
    let arr = JByteArray::from(obj);
    let bytes = match env.convert_byte_array(&arr) {
        Ok(b) => b,
        Err(e) => return ExecResult::Err(format!("读取扫描输出失败: {}", e)),
    };
    if bytes.len() > 64 * 1024 * 1024 {
        return ExecResult::Err("扫描输出超过安全上限".to_string());
    }
    if bytes.starts_with(b"#CANCELLED") {
        return ExecResult::Cancelled;
    }
    if bytes.starts_with(b"#ERROR\t") {
        let msg = String::from_utf8_lossy(&bytes[b"#ERROR\t".len()..])
            .trim()
            .to_string();
        return ExecResult::Err(if msg.is_empty() {
            "提权扫描命令执行失败".to_string()
        } else {
            msg
        });
    }
    if bytes.is_empty() {
        return ExecResult::Err("提权扫描命令没有返回任何内容".to_string());
    }
    ExecResult::Ok(bytes)
}

struct ParsedRoot {
    root: String,
    exists: bool,
    root_libs: Vec<String>,
    instances: Vec<RawInstance>,
}

fn close_instance(roots: &mut [ParsedRoot], cur: &mut Option<(usize, RawInstance)>) {
    if let Some((ri, mut inst)) = cur.take() {
        if inst.run_dir.is_empty() {
            inst.run_dir = inst.remote.clone();
        }
        if let Some(r) = roots.get_mut(ri) {
            r.instances.push(inst);
        }
    }
}

/// 解析一次脚本调用中多个 root 的组合输出（line-based 协议 + F/V 的定长字节块）。
fn parse_combined_output(data: &[u8]) -> Vec<ParsedRoot> {
    let mut roots: Vec<ParsedRoot> = Vec::new();
    let mut cur: Option<(usize, RawInstance)> = None;
    let mut pos = 0usize;
    while pos < data.len() {
        let start = pos;
        let mut nl = pos;
        while nl < data.len() && data[nl] != b'\n' {
            nl += 1;
        }
        let mut line_end = nl;
        if line_end > start && data[line_end - 1] == b'\r' {
            line_end -= 1;
        }
        let line = String::from_utf8_lossy(&data[start..line_end]).into_owned();
        pos = if nl < data.len() { nl + 1 } else { nl };
        if line.is_empty() {
            continue;
        }
        let (tag, rest) = match line.find('\t') {
            Some(i) => (&line[..i], &line[i + 1..]),
            None => (line.as_str(), ""),
        };
        match tag {
            "R" => {
                close_instance(&mut roots, &mut cur);
                let (root, exists) = match rest.rfind('\t') {
                    Some(i) => (&rest[..i], rest[i + 1..].trim() == "1"),
                    None => (rest, true),
                };
                roots.push(ParsedRoot {
                    root: root.to_string(),
                    exists,
                    root_libs: Vec::new(),
                    instances: Vec::new(),
                });
            }
            "I" => {
                close_instance(&mut roots, &mut cur);
                let mut inst = RawInstance::default();
                let parts: Vec<&str> = rest.split('\t').collect();
                if parts.len() >= 3 {
                    inst.remote = parts[0].to_string();
                    inst.root = parts[1].to_string();
                    inst.kind = parts[2].trim().to_string();
                } else {
                    inst.remote = rest.to_string();
                    inst.root = roots.last().map(|r| r.root.clone()).unwrap_or_default();
                }
                if roots.is_empty() {
                    roots.push(ParsedRoot {
                        root: inst.root.clone(),
                        exists: true,
                        root_libs: Vec::new(),
                        instances: Vec::new(),
                    });
                }
                inst.run_dir = inst.remote.clone();
                cur = Some((roots.len() - 1, inst));
            }
            "JID" => {
                if let Some((_, c)) = cur.as_mut() {
                    let parts: Vec<&str> = rest.splitn(3, '\t').collect();
                    if parts.len() >= 3 {
                        c.meta_jar_id = parts[1].trim().to_string();
                        c.meta_jar_exists = parts[2].trim() == "1";
                    }
                }
            }
            "RUN" => {
                if let Some((_, c)) = cur.as_mut() {
                    let t = rest.trim();
                    if !t.is_empty() {
                        c.run_dir = t.to_string();
                    }
                }
            }
            "JAR" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.jars.push(rest.to_string());
                    }
                }
            }
            "JSON" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.jsons.push(rest.to_string());
                    }
                }
            }
            "X" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.dirs.push(rest.to_string());
                    }
                }
            }
            "F" | "V" => {
                let t2 = rest.rfind('\t');
                let (name, size) = match t2 {
                    Some(i) => (
                        &rest[..i],
                        rest[i + 1..].trim().parse::<usize>().unwrap_or(0),
                    ),
                    None => (rest, 0),
                };
                if size > 8 * 1024 * 1024 {
                    break;
                }
                let end = match pos.checked_add(size) {
                    Some(e) if e <= data.len() => e,
                    _ => break,
                };
                let content = data[pos..end].to_vec();
                pos = end;
                if pos < data.len() && data[pos] == b'\r' {
                    pos += 1;
                }
                if pos < data.len() && data[pos] == b'\n' {
                    pos += 1;
                }
                if let Some((_, c)) = cur.as_mut() {
                    let f = RawFile {
                        name: name.to_string(),
                        data: content,
                    };
                    if tag == "F" {
                        c.root_files.push(f);
                    } else {
                        c.version_files.push(f);
                    }
                }
            }
            "M" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.mods.push(rest.to_string());
                    }
                }
            }
            "MD" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.disabled_mods.push(rest.to_string());
                    }
                }
            }
            "C" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.configs.push(rest.to_string());
                    }
                }
            }
            "J" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.version_jars.push(rest.to_string());
                    }
                }
            }
            "L" | "LS" => {
                if let Some((_, c)) = cur.as_mut() {
                    if !rest.is_empty() {
                        c.libs.push(rest.to_string());
                    }
                } else if let Some(r) = roots.last_mut() {
                    if !rest.is_empty() {
                        r.root_libs.push(rest.to_string());
                    }
                }
            }
            "RL" => {
                if let Some(r) = roots.last_mut() {
                    if !rest.is_empty() {
                        r.root_libs.push(rest.to_string());
                    }
                }
            }
            "E" => close_instance(&mut roots, &mut cur),
            _ => {}
        }
    }
    close_instance(&mut roots, &mut cur);
    // FCL 的 libraries 是根级公共目录：把根级 RL 结果挂到每个 V 实例上
    for r in roots.iter_mut() {
        if r.root_libs.is_empty() {
            continue;
        }
        let libs = r.root_libs.clone();
        for inst in r.instances.iter_mut() {
            if inst.kind == "V" && inst.libs.is_empty() {
                inst.libs = libs.clone();
            }
        }
    }
    roots
}

fn outcomes_for_roots(
    requested: &[String],
    parsed: Option<Vec<ParsedRoot>>,
    err: Option<String>,
) -> Vec<RootOutcome> {
    if let Some(e) = err {
        return requested
            .iter()
            .map(|r| RootOutcome {
                root: r.clone(),
                exists: false,
                error: e.clone(),
                instances: Vec::new(),
            })
            .collect();
    }
    let mut parsed = parsed.unwrap_or_default();
    let mut out = Vec::with_capacity(requested.len());
    for r in requested {
        let norm = {
            let t = r.trim_end_matches('/');
            if t.is_empty() { "/" } else { t }
        };
        let found = parsed.iter().position(|p| p.root == norm).or_else(|| {
            parsed
                .iter()
                .position(|p| p.root.trim_end_matches('/') == norm)
        });
        match found {
            Some(i) => {
                let p = parsed.remove(i);
                out.push(RootOutcome {
                    root: r.clone(),
                    exists: p.exists,
                    error: String::new(),
                    instances: p.instances,
                });
            }
            None => out.push(RootOutcome {
                root: r.clone(),
                exists: false,
                error: "未返回扫描结果".to_string(),
                instances: Vec::new(),
            }),
        }
    }
    out
}

fn process_instance(raw: &RawInstance, gpu_mods: Option<&[Option<GpuMod>]>) -> InstOut {
    let name = raw
        .remote
        .rsplit('/')
        .next()
        .unwrap_or(raw.remote.as_str())
        .to_string();
    let fcl = raw.kind == "V";
    let d = detect_raw_gpu(raw, gpu_mods);
    let (valid, reason, jar_id) = validate(raw, &d);
    InstOut {
        name,
        mc_version: if d.mc_version.is_empty() {
            "未识别".to_string()
        } else {
            d.mc_version.clone()
        },
        loader: if d.loader.is_empty() {
            "未识别".to_string()
        } else {
            d.loader.clone()
        },
        loader_version: d.loader_version.clone(),
        mod_count: d.mod_count,
        disabled_mod_count: d.disabled_mod_count,
        config_count: d.config_count,
        fcl_version: fcl,
        valid,
        invalid_reason: reason,
        version_path: raw.remote.clone(),
        run_path: if raw.run_dir.is_empty() {
            raw.remote.clone()
        } else {
            raw.run_dir.clone()
        },
        jar_id,
        has_optifine: d.has_optifine,
        mod_names: d.mod_names,
        disabled_mod_names: d.disabled_mod_names,
    }
}

fn sanitize(s: &str) -> String {
    s.replace(['\t', '\n', '\r', '\u{1e}'], " ")
}

fn timestamp_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

struct GpuReport {
    used: bool,
    available: bool,
    count: usize,
    name: String,
    kind: String,
    error: String,
}

/// 已完成（或已处理）的根目录输出，用于最终 TSV 与断点续扫。
#[derive(Debug, Clone)]
struct DoneRoot {
    root: String,
    exists: bool,
    error: String,
    instances: Vec<InstOut>,
}

fn root_line(root: &str, exists: bool, error: &str) -> String {
    format!(
        "ROOT\t{}\t{}\t{}\n",
        sanitize(root),
        if exists { 1 } else { 0 },
        sanitize(error)
    )
}

fn inst_line(i: &InstOut) -> String {
    let mods: String = i
        .mod_names
        .iter()
        .map(|n| sanitize(n))
        .collect::<Vec<_>>()
        .join("\u{1e}");
    let dmods: String = i
        .disabled_mod_names
        .iter()
        .map(|n| sanitize(n))
        .collect::<Vec<_>>()
        .join("\u{1e}");
    format!(
        "INST\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\n",
        sanitize(&i.name),
        sanitize(&i.mc_version),
        sanitize(&i.loader),
        sanitize(&i.loader_version),
        i.mod_count,
        i.disabled_mod_count,
        i.config_count,
        if i.fcl_version { 1 } else { 0 },
        if i.valid { 1 } else { 0 },
        sanitize(&i.invalid_reason),
        sanitize(&i.version_path),
        sanitize(&i.run_path),
        sanitize(&i.jar_id),
        if i.has_optifine { 1 } else { 0 },
        mods,
        dmods
    )
}

fn split_list(s: &str) -> Vec<String> {
    if s.is_empty() {
        return Vec::new();
    }
    s.split('\u{1e}')
        .filter(|x| !x.is_empty())
        .map(|x| x.to_string())
        .collect()
}

fn parse_inst_line(f: &[&str]) -> Option<InstOut> {
    if f.len() < 17 {
        return None;
    }
    Some(InstOut {
        name: f[1].to_string(),
        mc_version: f[2].to_string(),
        loader: f[3].to_string(),
        loader_version: f[4].to_string(),
        mod_count: f[5].parse().unwrap_or(0),
        disabled_mod_count: f[6].parse().unwrap_or(0),
        config_count: f[7].parse().unwrap_or(0),
        fcl_version: f[8].trim() == "1",
        valid: f[9].trim() == "1",
        invalid_reason: f[10].to_string(),
        version_path: f[11].to_string(),
        run_path: f[12].to_string(),
        jar_id: f[13].to_string(),
        has_optifine: f[14].trim() == "1",
        mod_names: split_list(f[15]),
        disabled_mod_names: split_list(f[16]),
    })
}

fn norm_root(r: &str) -> String {
    let t = r.trim_end_matches('/');
    if t.is_empty() { "/".to_string() } else { t.to_string() }
}

fn checkpoint_path(work_root: &Path) -> PathBuf {
    if work_root.as_os_str().is_empty() {
        return PathBuf::from("scan_checkpoint.tsv");
    }
    work_root.join("scan_checkpoint.tsv")
}

fn load_checkpoint(path: &Path) -> BTreeMap<String, DoneRoot> {
    let mut map: BTreeMap<String, DoneRoot> = BTreeMap::new();
    let text = match fs::read_to_string(path) {
        Ok(t) => t,
        Err(_) => return map,
    };
    let mut last_key: Option<String> = None;
    for line in text.lines() {
        if line.is_empty() {
            continue;
        }
        let f: Vec<&str> = line.split('\t').collect();
        match f[0] {
            "ROOT" if f.len() >= 4 => {
                let root = f[1].to_string();
                let key = norm_root(&root);
                map.insert(
                    key.clone(),
                    DoneRoot {
                        root,
                        exists: f[2].trim() == "1",
                        error: f[3].to_string(),
                        instances: Vec::new(),
                    },
                );
                last_key = Some(key);
            }
            "INST" => {
                if let Some(k) = last_key.as_ref() {
                    if let Some(inst) = parse_inst_line(&f) {
                        if let Some(r) = map.get_mut(k) {
                            r.instances.push(inst);
                        }
                    }
                }
            }
            _ => {}
        }
    }
    map
}

fn write_checkpoint(path: &Path, map: &BTreeMap<String, DoneRoot>) {
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let mut s = String::new();
    for r in map.values() {
        if !r.error.is_empty() {
            continue;
        }
        s.push_str(&root_line(&r.root, r.exists, &r.error));
        for i in &r.instances {
            s.push_str(&inst_line(i));
        }
    }
    let tmp = path.with_extension("tsv.tmp");
    if fs::write(&tmp, s.as_bytes()).is_ok() {
        let _ = fs::rename(&tmp, path);
    }
}

fn build_text(
    elapsed_ms: u128,
    threads: usize,
    cancelled: bool,
    gpu: &GpuReport,
    roots: &[DoneRoot],
    instances: &[InstOut],
) -> String {
    let mut s = String::with_capacity(1024 + instances.len() * 160);
    s.push_str(&format!(
        "META\t{}\t{}\t{}\t{}\t{}\t{}\n",
        elapsed_ms,
        threads,
        if cancelled { 1 } else { 0 },
        timestamp_ms(),
        SCANNER_VERSION,
        instances.len()
    ));
    s.push_str(&format!(
        "GPU\t{}\t{}\t{}\t{}\t{}\t{}\n",
        if gpu.used { 1 } else { 0 },
        if gpu.available { 1 } else { 0 },
        gpu.count,
        sanitize(&gpu.name),
        sanitize(&gpu.kind),
        sanitize(&gpu.error)
    ));
    for r in roots {
        s.push_str(&root_line(&r.root, r.exists, &r.error));
    }
    for i in instances {
        s.push_str(&inst_line(i));
    }
    s
}

pub fn run(
    env: &mut JNIEnv<'_>,
    roots: &[String],
    work_root: &Path,
    want_threads: usize,
    cancel: Arc<AtomicBool>,
    use_gpu: bool,
    task_id: i64,
) -> ScanOutput {
    let started = Instant::now();
    let auto_threads = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(4);
    let threads = if want_threads == 0 {
        auto_threads
    } else {
        want_threads
    }
    .clamp(1, 32);

    progress::set(task_id, progress::PHASE_ENUM, 0);
    if roots.is_empty() {
        let gpu = GpuReport {
            used: false,
            available: false,
            count: 0,
            name: String::new(),
            kind: String::new(),
            error: String::new(),
        };
        progress::set(task_id, progress::PHASE_DONE, 1000);
        return ScanOutput {
            text: build_text(started.elapsed().as_millis(), threads, false, &gpu, &[], &[]),
        };
    }

    // 去重（保持顺序）
    let mut unique: Vec<String> = Vec::with_capacity(roots.len());
    for r in roots {
        if !unique.contains(r) {
            unique.push(r.clone());
        }
    }
    let total_roots = unique.len();
    let requested_norm: HashSet<String> = unique.iter().map(|r| norm_root(r)).collect();
    let ckpt_path = checkpoint_path(work_root);

    // 1) 读取断点续扫记录：已完成根目录及其实例结果可直接复用
    let loaded = load_checkpoint(&ckpt_path);
    let mut checkpoint_map: BTreeMap<String, DoneRoot> = BTreeMap::new();
    let mut all_map: BTreeMap<String, DoneRoot> = BTreeMap::new();
    for (k, v) in loaded {
        if v.error.is_empty() {
            checkpoint_map.insert(k.clone(), v.clone());
        }
        all_map.insert(k, v);
    }
    let mut seen_remote: HashSet<String> = HashSet::new();
    for (k, v) in &all_map {
        if requested_norm.contains(k) {
            for i in &v.instances {
                seen_remote.insert(i.version_path.clone());
            }
        }
    }
    let mut finished_roots = unique
        .iter()
        .filter(|r| checkpoint_map.contains_key(&norm_root(r)))
        .count();

    // GPU 初始化一次
    let gpu_info: GpuInfo = if use_gpu {
        gpu::init()
    } else {
        GpuInfo {
            available: false,
            name: String::new(),
            kind: String::new(),
            error: "未启用".to_string(),
        }
    };
    let mut gpu_report = GpuReport {
        used: false,
        available: gpu_info.available,
        count: 0,
        name: gpu_info.name.clone(),
        kind: gpu_info.kind.clone(),
        error: if use_gpu {
            gpu_info.error.clone()
        } else {
            "未启用".to_string()
        },
    };

    let mut cancelled = cancel.load(Ordering::Relaxed);

    // 2) 逐根目录枚举 + 识别，每完成一个根目录立即写入断点文件
    if !cancelled {
        for root in &unique {
            let key = norm_root(root);
            if checkpoint_map.contains_key(&key) {
                continue;
            }
            if cancel.load(Ordering::Relaxed) {
                cancelled = true;
                break;
            }
            progress::set(task_id, progress::PHASE_ENUM, 0);

            let mut script = String::from(SCAN_SCRIPT);
            script.push_str("\nscan_root ");
            script.push_str(&shell_quote(root));
            script.push('\n');

            let bytes = match java_exec(env, task_id, &script) {
                ExecResult::Cancelled => {
                    cancelled = true;
                    break;
                }
                ExecResult::Err(msg) => {
                    all_map.insert(
                        key,
                        DoneRoot {
                            root: root.clone(),
                            exists: false,
                            error: msg,
                            instances: Vec::new(),
                        },
                    );
                    finished_roots += 1;
                    continue;
                }
                ExecResult::Ok(b) => b,
            };

            let parsed = parse_combined_output(&bytes);
            let raw_outcome = outcomes_for_roots(std::slice::from_ref(root), Some(parsed), None)
                .into_iter()
                .next()
                .unwrap_or(RootOutcome {
                    root: root.clone(),
                    exists: false,
                    error: "未返回扫描结果".to_string(),
                    instances: Vec::new(),
                });
            if !raw_outcome.error.is_empty() {
                all_map.insert(
                    key,
                    DoneRoot {
                        root: root.clone(),
                        exists: raw_outcome.exists,
                        error: raw_outcome.error,
                        instances: Vec::new(),
                    },
                );
                finished_roots += 1;
                continue;
            }

            let mut raw_list: Vec<RawInstance> = Vec::new();
            for inst in raw_outcome.instances {
                if seen_remote.insert(inst.remote.clone()) {
                    raw_list.push(inst);
                }
            }

            // GPU 加速：当前根目录下的模组文件名批量分类
            let mut gpu_mods_root: Option<Vec<Vec<Option<GpuMod>>>> = None;
            if use_gpu && gpu_info.available && !raw_list.is_empty() && !cancel.load(Ordering::Relaxed) {
                let names: Vec<Vec<String>> = raw_list
                    .iter()
                    .map(|r| {
                        let mut all: Vec<&String> =
                            r.mods.iter().chain(r.disabled_mods.iter()).collect();
                        all.sort();
                        all.into_iter().cloned().collect()
                    })
                    .collect();
                let count: usize = names.iter().map(|v| v.len()).sum();
                gpu_report.count += count;
                if count > 0 {
                    progress::set(task_id, progress::PHASE_GPU, 0);
                    match gpu::classify_batch(&names) {
                        Some(res) => {
                            gpu_report.used = true;
                            gpu_report.error.clear();
                            gpu_mods_root = Some(res);
                        }
                        None => {
                            gpu_report.error = "GPU 计算失败，已回退 CPU".to_string();
                        }
                    }
                }
            }

            // 线程池并行识别当前根目录实例
            let total = raw_list.len();
            let mut inst_out: Vec<Option<InstOut>> = (0..total).map(|_| None).collect();
            let base_permille = ((finished_roots as f64 / total_roots as f64) * 1000.0) as i32;
            let span = 1000.0 / total_roots as f64;
            progress::set(task_id, progress::PHASE_DETECT, base_permille);
            if total > 0 && !cancel.load(Ordering::Relaxed) {
                let slots: Vec<Mutex<Option<InstOut>>> =
                    (0..total).map(|_| Mutex::new(None)).collect();
                let next_inst = AtomicUsize::new(0);
                let done_inst = AtomicUsize::new(0);
                let det_workers = threads.min(total);
                let slots_ref = &slots;
                let raw_ref = &raw_list;
                let gpu_ref = &gpu_mods_root;
                std::thread::scope(|scope| {
                    for _ in 0..det_workers {
                        scope.spawn(|| loop {
                            let i = next_inst.fetch_add(1, Ordering::SeqCst);
                            if i >= total || cancel.load(Ordering::Relaxed) {
                                break;
                            }
                            let gm = gpu_ref.as_ref().map(|v| v[i].as_slice());
                            let out = process_instance(&raw_ref[i], gm);
                            if let Ok(mut slot) = slots_ref[i].lock() {
                                *slot = Some(out);
                            }
                            let done = done_inst.fetch_add(1, Ordering::Relaxed) + 1;
                            let pm = base_permille
                                + ((done as f64 / total as f64) * span) as i32;
                            progress::set(task_id, progress::PHASE_DETECT, pm.min(1000));
                        });
                    }
                });
                for (i, slot) in slots.into_iter().enumerate() {
                    inst_out[i] = slot.into_inner().unwrap_or(None);
                }
            }
            if cancel.load(Ordering::Relaxed) {
                cancelled = true;
                break;
            }
            let instances: Vec<InstOut> = inst_out.into_iter().flatten().collect();
            let done_root = DoneRoot {
                root: root.clone(),
                exists: raw_outcome.exists,
                error: String::new(),
                instances,
            };
            all_map.insert(key.clone(), done_root.clone());
            checkpoint_map.insert(key, done_root);
            write_checkpoint(&ckpt_path, &checkpoint_map);
            finished_roots += 1;
        }
    }

    // 3) 汇总输出：按请求顺序排列根目录与实例
    let mut out_roots: Vec<DoneRoot> = Vec::new();
    let mut out_instances: Vec<InstOut> = Vec::new();
    for root in &unique {
        let key = norm_root(root);
        if let Some(d) = all_map.get(&key) {
            let mut dd = d.clone();
            dd.root = root.clone();
            out_instances.extend(dd.instances.iter().cloned());
            out_roots.push(dd);
        } else if !cancelled {
            out_roots.push(DoneRoot {
                root: root.clone(),
                exists: false,
                error: "未返回扫描结果".to_string(),
                instances: Vec::new(),
            });
        }
    }

    if !cancelled {
        let _ = fs::remove_file(&ckpt_path);
    }

    progress::set(task_id, progress::PHASE_FINISH, 1000);
    let text = build_text(
        started.elapsed().as_millis(),
        threads,
        cancelled,
        &gpu_report,
        &out_roots,
        &out_instances,
    );
    progress::set(task_id, progress::PHASE_DONE, 1000);
    ScanOutput { text }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_combined_output_with_files() {
        let mut data: Vec<u8> = Vec::new();
        data.extend_from_slice(b"R\t/storage/x\t1\n");
        data.extend_from_slice(b"I\t/storage/x/versions/pack\t/storage/x\tV\n");
        data.extend_from_slice(b"X\tmods\n");
        data.extend_from_slice(b"F\tinstance.cfg\t14\nname=Test Pack\n");
        data.extend_from_slice(b"V\tpack/pack.json\t2\n{}");
        data.extend_from_slice(b"\n");
        data.extend_from_slice(b"M\ta.jar\n");
        data.extend_from_slice(b"MD\tb.jar.disabled\n");
        data.extend_from_slice(b"C\tcfg.toml\n");
        data.extend_from_slice(b"J\tpack/pack.jar\n");
        data.extend_from_slice(b"JID\tpack\t1.20.1\t1\n");
        data.extend_from_slice(b"RUN\t/storage/x\n");
        data.extend_from_slice(b"E\n");
        data.extend_from_slice(b"RL\t/storage/x/libraries/net/minecraftforge/forge/1.20.1-47.2.0\n");
        data.extend_from_slice(b"R\t/storage/y\t0\n");

        let roots = parse_combined_output(&data);
        assert_eq!(roots.len(), 2);
        assert!(roots[0].exists);
        assert_eq!(roots[0].root, "/storage/x");
        assert_eq!(roots[0].instances.len(), 1);
        let it = &roots[0].instances[0];
        assert_eq!(it.remote, "/storage/x/versions/pack");
        assert_eq!(it.kind, "V");
        assert_eq!(it.run_dir, "/storage/x");
        assert_eq!(it.meta_jar_id, "1.20.1");
        assert!(it.meta_jar_exists);
        assert_eq!(it.root_files.len(), 1);
        assert_eq!(it.root_files[0].data, b"name=Test Pack");
        assert_eq!(it.version_files.len(), 1);
        assert_eq!(it.version_files[0].data, b"{}");
        assert_eq!(it.mods, vec!["a.jar"]);
        assert_eq!(it.disabled_mods, vec!["b.jar.disabled"]);
        assert_eq!(it.configs, vec!["cfg.toml"]);
        assert_eq!(it.version_jars, vec!["pack/pack.jar"]);
        assert_eq!(it.libs.len(), 1);
        assert!(it.libs[0].ends_with("/forge/1.20.1-47.2.0"));
        assert!(!roots[1].exists);
        assert!(roots[1].instances.is_empty());
    }

    #[test]
    fn checkpoint_roundtrip() {
        let mut map: BTreeMap<String, DoneRoot> = BTreeMap::new();
        let inst = InstOut {
            name: "Test".into(),
            mc_version: "1.20.1".into(),
            loader: "Fabric".into(),
            loader_version: "0.15.0".into(),
            mod_count: 2,
            disabled_mod_count: 1,
            config_count: 3,
            fcl_version: true,
            valid: true,
            invalid_reason: String::new(),
            version_path: "/x/versions/Test".into(),
            run_path: "/x/versions/Test".into(),
            jar_id: "Test".into(),
            has_optifine: false,
            mod_names: vec!["a.jar".into(), "b.jar".into()],
            disabled_mod_names: vec!["c.jar.disabled".into()],
        };
        map.insert(
            "/x".into(),
            DoneRoot {
                root: "/x".into(),
                exists: true,
                error: String::new(),
                instances: vec![inst],
            },
        );
        let dir = std::env::temp_dir().join(format!("packscanner_ckpt_{}", std::process::id()));
        let path = dir.join("scan_checkpoint.tsv");
        write_checkpoint(&path, &map);
        let loaded = load_checkpoint(&path);
        let r = loaded.get("/x").expect("checkpoint root");
        assert!(r.exists);
        assert_eq!(r.instances.len(), 1);
        let i = &r.instances[0];
        assert_eq!(i.name, "Test");
        assert_eq!(i.mc_version, "1.20.1");
        assert_eq!(i.mod_names, vec!["a.jar", "b.jar"]);
        assert_eq!(i.disabled_mod_names, vec!["c.jar.disabled"]);
        let _ = fs::remove_dir_all(&dir);
    }
}
