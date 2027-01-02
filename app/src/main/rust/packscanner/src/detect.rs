//! 整合包实例识别：等价移植 OptimizerEngine.detect 与 InstanceActivity 的有效性校验规则。

use std::collections::BTreeMap;
#[cfg(test)]
use std::fs;
#[cfg(test)]
use std::path::{Path, PathBuf};

use crate::gpu::{GpuMod, FLAG_CLEANROOM_RELAUNCHER, FLAG_DISABLED, FLAG_MOD_FILE, FLAG_OLD, FLAG_OPTIFINE};
use crate::hint::*;
use crate::json::Json;
use crate::model::*;

const MAX_JSON: u64 = 4 * 1024 * 1024;
const MAX_INI: u64 = 512 * 1024;
const META_JSON: [&str; 7] = [
    "manifest.json",
    "modrinth.index.json",
    "mmc-pack.json",
    "instance.json",
    "version.json",
    "options.json",
    "launcher_profiles.json",
];

#[cfg(test)]
fn file_name(p: &Path) -> String {
    p.file_name().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default()
}

#[cfg(test)]
fn sorted_entries(dir: &Path) -> Vec<PathBuf> {
    let mut v: Vec<PathBuf> = match fs::read_dir(dir) {
        Ok(rd) => rd.filter_map(|e| e.ok().map(|e| e.path())).collect(),
        Err(_) => Vec::new(),
    };
    v.sort_by(|a, b| a.file_name().cmp(&b.file_name()));
    v
}

fn parse_json_bytes(data: &[u8]) -> Option<Json> {
    if data.len() as u64 > MAX_JSON {
        return None;
    }
    Json::parse(&String::from_utf8_lossy(data))
}

#[cfg(test)]
fn read_json(path: &Path) -> Option<Json> {
    let md = fs::metadata(path).ok()?;
    if !md.is_file() || md.len() > MAX_JSON {
        return None;
    }
    let data = fs::read(path).ok()?;
    parse_json_bytes(&data)
}

fn apply_hint(text: &str, d: &mut DetectResult, conf: i32) {
    let h = parse_loader_hint(text);
    if let Some(mc) = h.mc {
        d.set_mc(&mc, conf);
    }
    if !h.loader.is_empty() {
        d.set_loader(&h.loader, &h.loader_ver, conf);
    }
}

fn parse_modpack_json(jo: &Json, d: &mut DetectResult, conf: i32) {
    d.is_modpack = true;
    let nm = jo.opt_str("name");
    let ver = jo.opt_str("version");
    let typ = jo.opt_str("type");
    if !nm.is_empty() {
        d.modpack_name = nm.clone();
        d.set_name(&nm, conf);
    }
    if !ver.is_empty() {
        d.modpack_version = ver;
    }
    if !typ.is_empty() {
        d.modpack_type = typ;
    }
}

#[cfg(test)]
fn parse_modpack_cfg(path: &Path, d: &mut DetectResult, conf: i32) {
    if let Some(jo) = read_json(path) {
        parse_modpack_json(&jo, d, conf);
    }
}

fn parse_fcl_libraries(libs: &[Json], d: &mut DetectResult, conf: i32) {
    for lib in libs {
        let name = lib.opt_str("name");
        if name.is_empty() {
            continue;
        }
        let p: Vec<&str> = name.split(':').collect();
        if p.len() < 2 {
            continue;
        }
        let group = p[0].to_lowercase();
        let artifact = p[1].to_lowercase();
        let ver = if p.len() >= 3 { p[2].to_string() } else { String::new() };

        if group == "net.fabricmc" && artifact == "fabric-loader" {
            d.set_loader("Fabric", &ver, conf);
        } else if group == "net.minecraftforge" && (artifact == "forge" || artifact == "fmlloader") {
            let mc = forge_mc_prefix(&ver);
            if !mc.is_empty() {
                d.set_mc(&mc, conf);
            }
            d.set_loader("Forge", &strip_forge_mc_prefix(&ver), conf);
        } else if group.starts_with("net.neoforged")
            && (artifact == "neoforge"
                || artifact == "core"
                || artifact == "loader"
                || group.contains("fancymodloader"))
        {
            let mc_prefix = forge_mc_prefix(&ver);
            let lv = strip_forge_mc_prefix(&ver);
            d.set_loader("NeoForge", &lv, conf);
            if !mc_prefix.is_empty() {
                d.set_mc(&mc_prefix, conf);
            } else {
                let mc = neo_to_mc(&lv);
                if !mc.is_empty() {
                    d.set_mc(&mc, conf);
                }
            }
        } else if group == "org.quiltmc" && artifact == "quilt-loader" {
            d.set_loader("Quilt", &ver, conf);
        } else if group.starts_with("com.cleanroommc") && artifact.contains("cleanroom") {
            d.set_loader("Cleanroom", &ver, conf);
            d.set_mc("1.12.2", conf);
        } else if group.contains("optifine") && !artifact.contains("launchwrapper") {
            d.has_optifine = true;
        } else if group == "net.minecraft"
            && (artifact == "client" || artifact == "minecraft")
            && !ver.is_empty()
        {
            if let Some(mc) = first_mc_ver(&ver) {
                d.set_mc(&mc, conf);
            }
        }
    }
}

#[cfg(test)]
fn parse_json_file(path: &Path, d: &mut DetectResult, conf: i32) -> bool {
    let jo = match read_json(path) {
        Some(j) => j,
        None => return false,
    };
    parse_json_named(&file_name(path).to_lowercase(), &jo, d, conf)
}

fn parse_json_named(fname: &str, jo: &Json, d: &mut DetectResult, conf: i32) -> bool {
    let fname = fname.to_lowercase();
    let nm = jo.opt_str("name");
    if !nm.is_empty() {
        d.set_name(&nm, conf);
        if fname == "manifest.json" || fname == "modrinth.index.json" {
            d.modpack_name = nm;
            d.is_modpack = true;
            if d.modpack_type.is_empty() {
                d.modpack_type = if fname == "manifest.json" {
                    "CurseForge".to_string()
                } else {
                    "Modrinth".to_string()
                };
            }
            let mut mv = jo.opt_str("version");
            if mv.is_empty() {
                mv = jo.opt_str("versionId");
            }
            if !mv.is_empty() {
                d.modpack_version = mv;
            }
        }
    }

    if jo.has("minecraft") {
        if let Some(mc) = jo.opt_obj("minecraft") {
            let v = mc.opt_str("version");
            if !v.is_empty() {
                d.set_mc(&v, conf);
            }
            if let Some(ml) = mc.opt_arr("modLoaders") {
                for o in ml {
                    let id = match o {
                        Json::Obj(_) => o.opt_str("id"),
                        Json::Str(s) => s.clone(),
                        _ => String::new(),
                    };
                    apply_hint(&id, d, conf);
                }
            }
        }
    }

    if let Some(dep) = jo.opt_obj("dependencies") {
        let v = dep.opt_str("minecraft");
        if !v.is_empty() {
            d.set_mc(&v, conf);
        }
        if dep.has("fabric-loader") {
            d.set_loader("Fabric", &dep.opt_str("fabric-loader"), conf);
        } else if dep.has("neoforge") {
            d.set_loader("NeoForge", &dep.opt_str("neoforge"), conf);
        } else if dep.has("forge") {
            d.set_loader("Forge", &dep.opt_str("forge"), conf);
        } else if dep.has("quilt-loader") {
            d.set_loader("Quilt", &dep.opt_str("quilt-loader"), conf);
        } else if dep.has("cleanroom") {
            d.set_loader("Cleanroom", &dep.opt_str("cleanroom"), conf);
        }
    }

    if let Some(arr) = jo.opt_arr("modLoaders") {
        for o in arr {
            match o {
                Json::Str(s) => apply_hint(s, d, conf),
                Json::Obj(_) => apply_hint(&o.opt_str("id"), d, conf),
                _ => {}
            }
        }
    }

    if let Some(arr) = jo.opt_arr("components") {
        for c in arr {
            if !matches!(c, Json::Obj(_)) {
                continue;
            }
            let uid = c.opt_str("uid").to_lowercase();
            let ver = c.opt_str("version");
            if uid == "net.minecraft" && !ver.is_empty() {
                d.set_mc(&ver, conf);
            } else if uid == "net.minecraftforge" {
                d.set_loader("Forge", &ver, conf);
            } else if uid == "net.neoforged" {
                d.set_loader("NeoForge", &ver, conf);
            } else if uid == "net.fabricmc.fabric-loader" {
                d.set_loader("Fabric", &ver, conf);
            } else if uid == "org.quiltmc.quilt-loader" {
                d.set_loader("Quilt", &ver, conf);
            }
        }
    }

    if jo.has("inheritsFrom") {
        let inh = jo.opt_str("inheritsFrom");
        if !inh.is_empty() {
            d.inherited_from = inh.clone();
            if let Some(mc) = first_mc_ver(&inh) {
                d.set_mc(&mc, conf);
            }
        }
    }

    if jo.has("jar") {
        let j = jo.opt_str("jar");
        if !j.is_empty() {
            d.jar_id = j;
        }
    }

    if jo.has("minecraftVersion") {
        let mv = jo.opt_str("minecraftVersion");
        if let Some(mc) = first_mc_ver(&mv) {
            d.set_mc(&mc, conf);
        }
    }

    if jo.has("id") {
        apply_hint(&jo.opt_str("id"), d, conf);
    }

    if jo.has("mainClass") {
        let main = jo.opt_str("mainClass");
        d.main_class = main.clone();
        if main.contains("cleanroommc") || main.contains("bouncepad") || main.starts_with("top.outlands") {
            d.set_loader("Cleanroom", "", conf);
            d.set_mc("1.12.2", conf);
        } else if main.contains("fabricmc") {
            d.set_loader("Fabric", "", conf);
        } else if main.contains("quiltmc") {
            d.set_loader("Quilt", "", conf);
        } else if main.contains("neoforged") {
            d.set_loader("NeoForge", "", conf);
        } else if main.contains("modlauncher") || main.contains("minecraftforge") {
            d.set_loader("Forge", "", conf);
        }
    }

    if let Some(libs) = jo.opt_arr("libraries") {
        parse_fcl_libraries(libs, d, conf);
    }

    if let Some(patches) = jo.opt_arr("patches") {
        for pj in patches {
            if !matches!(pj, Json::Obj(_)) {
                continue;
            }
            let p_main = pj.opt_str("mainClass");
            let p_uid = pj.opt_str("uid");
            if p_uid.eq_ignore_ascii_case("cleanroom")
                || p_main.contains("cleanroommc")
                || p_main.contains("bouncepad")
                || p_main.starts_with("top.outlands")
            {
                d.set_loader("Cleanroom", "", conf);
                d.set_mc("1.12.2", conf);
            }
            if let Some(libs) = pj.opt_arr("libraries") {
                parse_fcl_libraries(libs, d, conf);
            }
        }
    }

    true
}

#[cfg(test)]
fn parse_ini_name(path: &Path, d: &mut DetectResult, conf: i32) {
    let md = match fs::metadata(path) {
        Ok(m) if m.is_file() && m.len() <= MAX_INI => m,
        _ => return,
    };
    let _ = md;
    let data = match fs::read(path) {
        Ok(v) => v,
        Err(_) => return,
    };
    parse_ini_text(&String::from_utf8_lossy(&data), d, conf);
}

fn parse_ini_text(text: &str, d: &mut DetectResult, conf: i32) {
    for line in text.lines() {
        let t = line.trim_start_matches(|c: char| c.is_whitespace());
        let low = t.to_ascii_lowercase();
        let rest = if low.starts_with("instance name") {
            &t["instance name".len()..]
        } else if low.starts_with("instancename") {
            &t["instancename".len()..]
        } else if low.starts_with("name") {
            &t["name".len()..]
        } else {
            continue;
        };
        let rest = rest.trim_start_matches(|c: char| c.is_whitespace());
        let mut chars = rest.chars();
        match chars.next() {
            Some('=') | Some(':') => {}
            _ => continue,
        }
        let rest = chars.as_str().trim_start_matches(|c: char| c.is_whitespace());
        let rest = rest.strip_prefix('"').or_else(|| rest.strip_prefix('\'')).unwrap_or(rest);
        let value: String = rest
            .chars()
            .take_while(|c| *c != '"' && *c != '\'' && *c != '\r' && *c != '\n')
            .collect();
        if !value.is_empty() {
            d.set_name(&value, conf);
            return;
        }
    }
}

#[cfg(test)]
fn scan_libraries(dir: &Path, d: &mut DetectResult, conf: i32, depth: usize) {
    if depth > 4 {
        return;
    }
    for p in sorted_entries(dir) {
        if !p.is_dir() {
            continue;
        }
        let n = file_name(&p).to_lowercase();
        let com_group = n == "com";
        if com_group
            || n.contains("forge")
            || n.contains("neoforged")
            || n.contains("fabricmc")
            || n.contains("quiltmc")
            || n.contains("cleanroom")
            || n == "minecraft"
        {
            let abs = fs::canonicalize(&p).unwrap_or_else(|_| p.clone());
            let mut hint = abs.to_string_lossy().replace('\\', "/").to_lowercase();
            if let Some(idx) = hint.find("libraries/") {
                hint = hint[idx..].to_string();
            }
            apply_hint(&hint, d, conf);
            for s in sorted_entries(&p) {
                if s.is_dir() {
                    let sub = format!("{}/{}", hint, file_name(&s).to_lowercase());
                    apply_hint(&sub, d, conf);
                }
            }
        }
        scan_libraries(&p, d, conf, depth + 1);
    }
}

/// 识别镜像目录中的整合包信息
#[cfg(test)]
pub fn detect_dir(dir: &Path, real_name: &str) -> DetectResult {
    let mut d = DetectResult::new(real_name);

    // 1. 整合包元数据（最高可信度）
    parse_modpack_cfg(&dir.join("modpack.cfg"), &mut d, 5);
    parse_json_file(&dir.join("manifest.json"), &mut d, 5);
    parse_json_file(&dir.join("modrinth.index.json"), &mut d, 5);
    parse_json_file(&dir.join("mmc-pack.json"), &mut d, 5);
    parse_ini_name(&dir.join("instance.cfg"), &mut d, 4);
    parse_ini_name(&dir.join("instance.toml"), &mut d, 4);
    parse_json_file(&dir.join("version.json"), &mut d, 3);

    // 2. versions 目录
    let versions = dir.join("versions");
    for f in sorted_entries(&versions) {
        let fnm = file_name(&f);
        if f.is_dir() {
            let canon = f.join(format!("{}.json", fnm));
            if parse_json_file(&canon, &mut d, 4) {
                d.version_json_ok = true;
            }
            for s in sorted_entries(&f) {
                let sn = file_name(&s);
                if sn.ends_with(".json") && sn != format!("{}.json", fnm) {
                    parse_json_file(&s, &mut d, 3);
                } else if sn.ends_with(".jar") {
                    apply_hint(&sn, &mut d, 2);
                }
            }
        } else if fnm.ends_with(".json") {
            parse_json_file(&f, &mut d, 4);
        } else if fnm.ends_with(".jar") {
            apply_hint(&fnm, &mut d, 2);
        }
    }

    // 3. libraries 目录中的加载器与 MC 版本
    let libs = dir.join("libraries");
    if libs.is_dir() {
        scan_libraries(&libs, &mut d, 2, 0);
    }

    // 4. mods 目录：统计模组（含 .litemod 与禁用后缀）
    let mut mod_file_names: Vec<String> = Vec::new();
    for p in sorted_entries(&dir.join("mods")) {
        if !p.is_file() {
            continue;
        }
        let raw = file_name(&p);
        mod_file_names.push(raw.clone());
        let n = raw.to_lowercase();
        let mut base = n.clone();
        let mut disabled = false;
        if n.ends_with(".disabled") {
            base = n[..n.len() - 9].to_string();
            disabled = true;
        } else if n.ends_with(".old") {
            base = n[..n.len() - 4].to_string();
            disabled = true;
        }
        let mod_file = base.ends_with(".jar") || base.ends_with(".zip") || base.ends_with(".litemod");
        if !mod_file {
            continue;
        }
        if disabled {
            d.disabled_mod_count += 1;
            d.disabled_mod_names.push(raw);
            continue;
        }
        d.mod_count += 1;
        d.mod_names.push(raw);
        if base.contains("optifine") {
            d.has_optifine = true;
        }
        apply_hint(&base, &mut d, 2);
        if d.mc_version == "未识别" {
            if let Some(v) = first_mc_ver(&base) {
                d.set_mc(&v, 1);
            }
        }
    }

    let config = dir.join("config");
    if config.is_dir() {
        d.config_count = fs::read_dir(&config).map(|rd| rd.count()).unwrap_or(0);
    }

    // 4.5 CleanroomRelauncher
    let mut relauncher = config.join("relauncher.json").is_file();
    if !relauncher {
        for n in &mod_file_names {
            let low = n.to_lowercase();
            if (low.contains("cleanroom") && low.contains("relauncher"))
                || low.contains("cleanroomrelauncher")
            {
                relauncher = true;
                break;
            }
        }
    }
    if relauncher {
        let mut sel_ver = String::new();
        let rc = config.join("relauncher.json");
        if rc.is_file() {
            if let Ok(md) = fs::metadata(&rc) {
                if md.len() > 0 && md.len() < 256 * 1024 {
                    if let Ok(data) = fs::read(&rc) {
                        if let Some(rj) = Json::parse(&String::from_utf8_lossy(&data)) {
                            if rj.has("enableRelauncher") && !rj.opt_bool("enableRelauncher", true) {
                                relauncher = false;
                            } else {
                                sel_ver = rj.opt_str("selectedVersion");
                            }
                        }
                    }
                }
            }
        }
        if relauncher {
            d.set_loader("Cleanroom", &sel_ver, 5);
            d.set_mc("1.12.2", 5);
        }
    }

    // 5. 名称兜底
    if d.mc_version == "未识别" || d.loader == "未识别" {
        apply_hint(real_name, &mut d, 1);
    }
    if d.pack_name.trim().is_empty() {
        d.pack_name = real_name.to_string();
    }
    d
}

// ===== 内存检测：直接使用扫描脚本输出，不再落盘镜像目录 =====

#[derive(Default)]
struct LibNode {
    children: BTreeMap<String, LibNode>,
}

fn lib_insert(node: &mut LibNode, segs: &[&str]) {
    if let Some((first, rest)) = segs.split_first() {
        let child = node.children.entry((*first).to_string()).or_default();
        lib_insert(child, rest);
    }
}

fn scan_lib_tree(node: &LibNode, path: &str, depth: usize, d: &mut DetectResult, conf: i32) {
    for (name, child) in &node.children {
        let child_depth = depth + 1;
        if child_depth > 4 {
            continue;
        }
        let child_path = if path.is_empty() {
            name.clone()
        } else {
            format!("{}/{}", path, name)
        };
        let n = name.to_lowercase();
        let matched = n == "com"
            || n.contains("forge")
            || n.contains("neoforged")
            || n.contains("fabricmc")
            || n.contains("quiltmc")
            || n.contains("cleanroom")
            || n == "minecraft";
        if matched {
            let hint = format!("libraries/{}", child_path.to_lowercase());
            apply_hint(&hint, d, conf);
            for sname in child.children.keys() {
                let sub = format!("{}/{}", hint, sname.to_lowercase());
                apply_hint(&sub, d, conf);
            }
        }
        scan_lib_tree(child, &child_path, child_depth, d, conf);
    }
}

fn apply_library_paths(libs: &[String], d: &mut DetectResult, conf: i32) {
    if libs.is_empty() {
        return;
    }
    let mut root = LibNode::default();
    for abs in libs {
        let p = abs.replace('\\', "/");
        let start = match p.find("/libraries/") {
            Some(i) => i + "/libraries/".len(),
            None => continue,
        };
        let rel = p[start..].trim_matches('/');
        if rel.is_empty() {
            continue;
        }
        let segs: Vec<&str> = rel.split('/').filter(|x| !x.is_empty()).collect();
        if !segs.is_empty() {
            lib_insert(&mut root, &segs);
        }
    }
    scan_lib_tree(&root, "", 0, d, conf);
}

/// 直接从 RawInstance 识别整合包：与 detect_dir 在镜像目录上的行为等价，但没有任何文件 I/O。
#[allow(dead_code)]
pub fn detect_raw(raw: &RawInstance) -> DetectResult {
    detect_raw_gpu(raw, None)
}

/// 带 GPU 预分类结果的识别：gpu_mods 与内部 all_mods 顺序一致时使用 GPU 小写化与分类标志。
pub fn detect_raw_gpu(raw: &RawInstance, gpu_mods: Option<&[Option<GpuMod>]>) -> DetectResult {
    let real_name = raw
        .remote
        .rsplit('/')
        .next()
        .unwrap_or(raw.remote.as_str())
        .to_string();
    let mut d = DetectResult::new(&real_name);

    // 根目录文件：后出现的覆盖先出现的，与镜像写盘顺序一致
    let mut files: std::collections::HashMap<&str, &[u8]> = std::collections::HashMap::new();
    for f in &raw.root_files {
        files.insert(f.name.as_str(), f.data.as_slice());
    }

    // 1. 整合包元数据
    if let Some(data) = files.get("modpack.cfg") {
        if let Some(jo) = parse_json_bytes(data) {
            parse_modpack_json(&jo, &mut d, 5);
        }
    }
    for (fname, conf) in [
        ("manifest.json", 5),
        ("modrinth.index.json", 5),
        ("mmc-pack.json", 5),
        ("version.json", 3),
    ] {
        if let Some(data) = files.get(fname) {
            if let Some(jo) = parse_json_bytes(data) {
                parse_json_named(fname, &jo, &mut d, conf);
            }
        }
    }
    for (fname, conf) in [("instance.cfg", 4), ("instance.toml", 4)] {
        if let Some(data) = files.get(fname) {
            if data.len() as u64 <= MAX_INI {
                parse_ini_text(&String::from_utf8_lossy(data), &mut d, conf);
            }
        }
    }

    // 2. versions 目录
    #[derive(Default)]
    struct VerDir {
        file_jsons: BTreeMap<String, Vec<u8>>,
        jar_names: Vec<String>,
    }
    let mut ver_dirs: BTreeMap<String, VerDir> = BTreeMap::new();
    let mut ver_root_files: BTreeMap<String, (bool, Vec<u8>)> = BTreeMap::new();
    for vf in &raw.version_files {
        let name = vf.name.as_str();
        match name.split_once('/') {
            Some((first, rest)) => {
                let dir = ver_dirs.entry(first.to_string()).or_default();
                if !rest.contains('/') {
                    dir.file_jsons.insert(rest.to_string(), vf.data.clone());
                }
            }
            None => {
                let is_json = name.to_lowercase().ends_with(".json");
                ver_root_files.insert(name.to_string(), (is_json, vf.data.clone()));
            }
        }
    }
    for j in &raw.version_jars {
        match j.split_once('/') {
            Some((first, rest)) => {
                let dir = ver_dirs.entry(first.to_string()).or_default();
                if !rest.contains('/') {
                    dir.jar_names.push(rest.to_string());
                }
            }
            None => {
                ver_root_files
                    .entry(j.clone())
                    .or_insert_with(|| (false, Vec::new()));
            }
        }
    }
    let mut top_names: Vec<String> = ver_dirs.keys().cloned().collect();
    for k in ver_root_files.keys() {
        if !ver_dirs.contains_key(k) {
            top_names.push(k.clone());
        }
    }
    top_names.sort();

    for name in top_names {
        if let Some(dir) = ver_dirs.get(&name) {
            let canon = format!("{}.json", name);
            if let Some(data) = dir.file_jsons.get(&canon) {
                if let Some(jo) = parse_json_bytes(data) {
                    if parse_json_named(&canon.to_lowercase(), &jo, &mut d, 4) {
                        d.version_json_ok = true;
                    }
                }
            }
            let mut children: Vec<(String, bool)> = Vec::new();
            for k in dir.file_jsons.keys() {
                if *k != canon {
                    children.push((k.clone(), true));
                }
            }
            for k in &dir.jar_names {
                children.push((k.clone(), false));
            }
            children.sort_by(|a, b| a.0.cmp(&b.0));
            for (sn, is_json) in children {
                if is_json {
                    if let Some(data) = dir.file_jsons.get(&sn) {
                        if let Some(jo) = parse_json_bytes(data) {
                            parse_json_named(&sn.to_lowercase(), &jo, &mut d, 3);
                        }
                    }
                } else if sn.to_lowercase().ends_with(".jar") {
                    apply_hint(&sn, &mut d, 2);
                }
            }
        } else if let Some((is_json, data)) = ver_root_files.get(&name) {
            let low = name.to_lowercase();
            if *is_json {
                if let Some(jo) = parse_json_bytes(data) {
                    parse_json_named(&low, &jo, &mut d, 4);
                }
            } else if low.ends_with(".jar") {
                apply_hint(&name, &mut d, 2);
            }
        }
    }

    // 3. libraries 路径提示
    apply_library_paths(&raw.libs, &mut d, 2);

    // 4. mods 统计
    let mut mod_file_names: Vec<String> = Vec::new();
    let mut all_mods: Vec<&String> = raw.mods.iter().chain(raw.disabled_mods.iter()).collect();
    all_mods.sort();
    let gpu_covered = match gpu_mods {
        Some(v) => v.len() == all_mods.len() && v.iter().all(|o| o.is_some()),
        None => false,
    };
    let mut gpu_relauncher = false;
    if gpu_covered {
        if let Some(v) = gpu_mods {
            gpu_relauncher = v
                .iter()
                .filter_map(|o| o.as_ref())
                .any(|g| g.flags & FLAG_CLEANROOM_RELAUNCHER != 0);
        }
    }
    for (idx, raw_name) in all_mods.iter().enumerate() {
        mod_file_names.push((*raw_name).clone());
        let gpu_item = if gpu_covered {
            gpu_mods.and_then(|v| v[idx].as_ref())
        } else {
            None
        };
        let (base, disabled, mod_file, gpu_optifine) = if let Some(g) = gpu_item {
            let f = g.flags;
            let soff = if f & FLAG_DISABLED != 0 {
                9usize
            } else if f & FLAG_OLD != 0 {
                4usize
            } else {
                0usize
            };
            let lower = &g.lower;
            let base = if lower.len() >= soff {
                lower[..lower.len() - soff].to_string()
            } else {
                String::new()
            };
            (
                base,
                (f & (FLAG_DISABLED | FLAG_OLD)) != 0,
                (f & FLAG_MOD_FILE) != 0,
                Some(f & FLAG_OPTIFINE != 0),
            )
        } else {
            let n = (*raw_name).to_lowercase();
            let mut base = n.clone();
            let mut disabled = false;
            if n.ends_with(".disabled") {
                base = n[..n.len() - 9].to_string();
                disabled = true;
            } else if n.ends_with(".old") {
                base = n[..n.len() - 4].to_string();
                disabled = true;
            }
            let mod_file =
                base.ends_with(".jar") || base.ends_with(".zip") || base.ends_with(".litemod");
            (base, disabled, mod_file, None)
        };
        if !mod_file {
            continue;
        }
        if disabled {
            d.disabled_mod_count += 1;
            d.disabled_mod_names.push((*raw_name).clone());
            continue;
        }
        d.mod_count += 1;
        d.mod_names.push((*raw_name).clone());
        let has_optifine = gpu_optifine.unwrap_or_else(|| base.contains("optifine"));
        if has_optifine {
            d.has_optifine = true;
        }
        apply_hint(&base, &mut d, 2);
        if d.mc_version == "未识别" {
            if let Some(v) = first_mc_ver(&base) {
                d.set_mc(&v, 1);
            }
        }
    }

    // config 目录计数
    d.config_count = raw.configs.len();

    // 4.5 CleanroomRelauncher（镜像中该文件无内容，因此不解析 selectedVersion）
    let mut relauncher = raw.configs.iter().any(|c| c == "relauncher.json");
    if !relauncher {
        if gpu_covered {
            relauncher = gpu_relauncher;
        } else {
            for n in &mod_file_names {
                let low = n.to_lowercase();
                if (low.contains("cleanroom") && low.contains("relauncher"))
                    || low.contains("cleanroomrelauncher")
                {
                    relauncher = true;
                    break;
                }
            }
        }
    }
    if relauncher {
        d.set_loader("Cleanroom", "", 5);
        d.set_mc("1.12.2", 5);
    }

    // 5. 名称兜底
    if d.mc_version == "未识别" || d.loader == "未识别" {
        apply_hint(&real_name, &mut d, 1);
    }
    if d.pack_name.trim().is_empty() {
        d.pack_name = real_name;
    }
    d
}

fn base_name(file: &str) -> &str {
    match file.rfind('.') {
        Some(i) if i > 0 => &file[..i],
        _ => file,
    }
}

/// 按启动器规则校验实例是否有效，返回 (valid, invalidReason, effectiveJarId)
pub fn validate(raw: &RawInstance, d: &DetectResult) -> (bool, String, String) {
    let fcl = raw.kind == "V";
    let effective_jar = if !raw.meta_jar_id.is_empty() {
        raw.meta_jar_id.clone()
    } else {
        d.jar_id.clone()
    };
    if fcl {
        if !d.version_json_ok {
            return (false, "版本 json 缺失或无法解析".to_string(), effective_jar);
        }
        if raw.meta_jar_id.is_empty() {
            return (false, "继承版本缺失或无法解析 JAR 名称".to_string(), effective_jar);
        }
        if !raw.meta_jar_exists {
            return (
                false,
                format!("缺少 JAR 文件（versions/{0}/{0}.jar）", raw.meta_jar_id),
                effective_jar,
            );
        }
        return (true, String::new(), effective_jar);
    }

    let jars: Vec<&String> = raw
        .jars
        .iter()
        .filter(|n| n.to_lowercase().ends_with(".jar"))
        .collect();
    let jsons: Vec<&String> = raw
        .jsons
        .iter()
        .filter(|n| {
            let low = n.to_lowercase();
            low.ends_with(".json") && !META_JSON.contains(&low.as_str())
        })
        .collect();
    let has_jar = !jars.is_empty();
    let has_json = !jsons.is_empty();
    if !has_jar || !has_json {
        let reason = if !has_jar && !has_json {
            "缺少 jar 与 json 文件"
        } else if !has_jar {
            "缺少 jar 文件"
        } else {
            "缺少 json 文件"
        };
        return (false, reason.to_string(), effective_jar);
    }
    let mut jb: Vec<&str> = jars.iter().map(|n| base_name(n)).collect();
    let mut nb: Vec<&str> = jsons.iter().map(|n| base_name(n)).collect();
    jb.sort_unstable();
    jb.dedup();
    nb.sort_unstable();
    nb.dedup();
    if jb != nb {
        return (false, "jar 与 json 名称不一致".to_string(), effective_jar);
    }
    (true, String::new(), effective_jar)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn tmp_dir(tag: &str) -> PathBuf {
        let t = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos();
        let p = std::env::temp_dir().join(format!("packscan_test_{}_{}_{}", tag, std::process::id(), t));
        fs::create_dir_all(&p).unwrap();
        p
    }

    #[test]
    fn detects_fcl_forge_version() {
        let d = tmp_dir("fcl");
        let vdir = d.join("versions").join("1.20.1-forge-47.2.0");
        fs::create_dir_all(&vdir).unwrap();
        fs::create_dir_all(d.join("mods")).unwrap();
        fs::create_dir_all(d.join("config")).unwrap();
        fs::write(
            vdir.join("1.20.1-forge-47.2.0.json"),
            r#"{"id":"1.20.1-forge-47.2.0","inheritsFrom":"1.20.1","mainClass":"cpw.mods.modlauncher.Launcher","libraries":[{"name":"net.minecraftforge:forge:1.20.1-47.2.0"}]}"#,
        )
        .unwrap();
        fs::write(d.join("mods").join("jei.jar"), b"x").unwrap();
        fs::write(d.join("mods").join("old.jar.disabled"), b"x").unwrap();
        fs::write(d.join("config").join("a.toml"), b"x").unwrap();

        let r = detect_dir(&d, "Test Pack");
        assert_eq!(r.mc_version, "1.20.1");
        assert_eq!(r.loader, "Forge");
        assert_eq!(r.loader_version, "47.2.0");
        assert_eq!(r.mod_count, 1);
        assert_eq!(r.disabled_mod_count, 1);
        assert_eq!(r.config_count, 1);
        assert!(r.version_json_ok);
        let _ = fs::remove_dir_all(&d);
    }

    #[test]
    fn detects_modrinth_and_packcfg() {
        let d = tmp_dir("mr");
        fs::write(
            d.join("modrinth.index.json"),
            r#"{"formatVersion":1,"game":"minecraft","versionId":"2.1.0","name":"Fabulous","dependencies":{"minecraft":"1.20.4","fabric-loader":"0.15.11"}}"#,
        )
        .unwrap();
        let r = detect_dir(&d, "Fabulous");
        assert_eq!(r.pack_name, "Fabulous");
        assert_eq!(r.modpack_type, "Modrinth");
        assert_eq!(r.modpack_version, "2.1.0");
        assert_eq!(r.mc_version, "1.20.4");
        assert_eq!(r.loader, "Fabric");
        assert_eq!(r.loader_version, "0.15.11");
        let _ = fs::remove_dir_all(&d);
    }

    #[test]
    fn detects_mmc_pack_components() {
        let d = tmp_dir("mmc");
        fs::write(
            d.join("mmc-pack.json"),
            r#"{"name":"MyPack","components":[{"uid":"net.minecraft","version":"1.21.1"},{"uid":"net.neoforged","version":"21.1.72"}]}"#,
        )
        .unwrap();
        let r = detect_dir(&d, "MyPack");
        assert_eq!(r.mc_version, "1.21.1");
        assert_eq!(r.loader, "NeoForge");
        assert_eq!(r.loader_version, "21.1.72");
        let _ = fs::remove_dir_all(&d);
    }

    #[test]
    fn ini_name_parsing() {
        let d = tmp_dir("ini");
        fs::write(d.join("instance.cfg"), "InstanceType=OneSix\nname=My Instance\n").unwrap();
        let r = detect_dir(&d, "fallback");
        assert_eq!(r.pack_name, "My Instance");
        let _ = fs::remove_dir_all(&d);
    }

    #[test]
    fn detect_raw_matches_detect_dir() {
        let vid = "1.20.1-forge-47.2.0";
        let json = r#"{"id":"1.20.1-forge-47.2.0","inheritsFrom":"1.20.1","mainClass":"cpw.mods.modlauncher.Launcher","libraries":[{"name":"net.minecraftforge:forge:1.20.1-47.2.0"}]}"#;
        let cfg = "name=Raw Pack\n";

        // 等价镜像目录（脚本输出落盘后的结构）
        let mir = tmp_dir("rawmir");
        fs::create_dir_all(mir.join("versions").join(vid)).unwrap();
        fs::create_dir_all(mir.join("mods")).unwrap();
        fs::create_dir_all(mir.join("config")).unwrap();
        fs::create_dir_all(mir.join("libraries/net/minecraftforge/forge/1.20.1-47.2.0")).unwrap();
        fs::write(mir.join("instance.cfg"), cfg).unwrap();
        fs::write(mir.join("versions").join(vid).join(format!("{}.json", vid)), json).unwrap();
        fs::write(mir.join("mods/jei.jar"), b"").unwrap();
        fs::write(mir.join("mods/old.jar.disabled"), b"").unwrap();
        fs::write(mir.join("config/a.toml"), b"").unwrap();

        let mut raw = RawInstance::default();
        raw.remote = format!("/src/versions/{}", vid);
        raw.root = "/src".into();
        raw.kind = "V".into();
        raw.dirs = vec!["mods".into(), "config".into(), "versions".into(), "libraries".into()];
        raw.root_files = vec![RawFile {
            name: "instance.cfg".into(),
            data: cfg.as_bytes().to_vec(),
        }];
        raw.version_files = vec![RawFile {
            name: format!("{0}/{0}.json", vid),
            data: json.as_bytes().to_vec(),
        }];
        raw.mods = vec!["jei.jar".into()];
        raw.disabled_mods = vec!["old.jar.disabled".into()];
        raw.configs = vec!["a.toml".into()];
        raw.libs = vec!["/src/libraries/net/minecraftforge/forge/1.20.1-47.2.0".into()];

        let a = detect_dir(&mir, vid);
        let b = detect_raw(&raw);
        assert_eq!(a.pack_name, b.pack_name);
        assert_eq!(a.mc_version, b.mc_version);
        assert_eq!(a.loader, b.loader);
        assert_eq!(a.loader_version, b.loader_version);
        assert_eq!(a.mod_count, b.mod_count);
        assert_eq!(a.disabled_mod_count, b.disabled_mod_count);
        assert_eq!(a.config_count, b.config_count);
        assert_eq!(a.version_json_ok, b.version_json_ok);
        assert_eq!(a.mod_names, b.mod_names);
        assert_eq!(a.disabled_mod_names, b.disabled_mod_names);

        let _ = fs::remove_dir_all(&mir);
    }

    #[test]
    fn detect_raw_gpu_matches_cpu() {
        let mut raw = RawInstance::default();
        raw.remote = "/src/versions/pack".into();
        raw.root = "/src".into();
        raw.kind = "V".into();
        raw.version_files = vec![RawFile {
            name: "pack/pack.json".into(),
            data: br#"{"id":"1.20.1-forge-47.2.0","inheritsFrom":"1.20.1","libraries":[{"name":"net.minecraftforge:forge:1.20.1-47.2.0"}]}"#.to_vec(),
        }];
        raw.mods = vec![
            "Sodium-Fabric-0.5.3.jar".into(),
            "OptiFine_1.20.1.jar".into(),
            "CleanroomRelauncher-1.0.jar".into(),
            "notes.txt".into(),
        ];
        raw.disabled_mods = vec!["Old.jar.disabled".into(), "Bad.jar.old".into()];
        let cpu = detect_raw(&raw);
        let mut all: Vec<&String> = raw.mods.iter().chain(raw.disabled_mods.iter()).collect();
        all.sort();
        let names: Vec<String> = all.into_iter().cloned().collect();
        let groups = vec![names];
        if let Some(gpu_res) = crate::gpu::classify_batch(&groups) {
            let gpu = detect_raw_gpu(&raw, Some(&gpu_res[0]));
            assert_eq!(cpu.mc_version, gpu.mc_version);
            assert_eq!(cpu.loader, gpu.loader);
            assert_eq!(cpu.loader_version, gpu.loader_version);
            assert_eq!(cpu.mod_count, gpu.mod_count);
            assert_eq!(cpu.disabled_mod_count, gpu.disabled_mod_count);
            assert_eq!(cpu.mod_names, gpu.mod_names);
            assert_eq!(cpu.disabled_mod_names, gpu.disabled_mod_names);
            assert_eq!(cpu.has_optifine, gpu.has_optifine);
            assert_eq!(cpu.version_json_ok, gpu.version_json_ok);
        }
    }

    #[test]
    fn validate_rules() {
        let mut raw = RawInstance { kind: "V".into(), ..Default::default() };
        raw.meta_jar_id = "1.20.1".into();
        raw.meta_jar_exists = false;
        let mut d = DetectResult::new("x");
        d.version_json_ok = true;
        let (ok, reason, _) = validate(&raw, &d);
        assert!(!ok);
        assert!(reason.contains("缺少 JAR"));
        raw.meta_jar_exists = true;
        let (ok, _, _) = validate(&raw, &d);
        assert!(ok);

        let mut raw2 = RawInstance { kind: "D".into(), ..Default::default() };
        raw2.jars = vec!["pack.jar".into()];
        raw2.jsons = vec!["pack.json".into()];
        let (ok, _, _) = validate(&raw2, &d);
        assert!(ok);
        raw2.jsons = vec!["other.json".into()];
        let (ok, reason, _) = validate(&raw2, &d);
        assert!(!ok);
        assert_eq!(reason, "jar 与 json 名称不一致");
    }
}
