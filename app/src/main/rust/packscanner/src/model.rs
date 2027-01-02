//! 扫描数据模型。

#[derive(Debug, Clone, Default)]
pub struct RawFile {
    pub name: String,
    pub data: Vec<u8>,
}

#[derive(Debug, Clone, Default)]
pub struct RawInstance {
    /// 设备端实例目录（versions/<id> 或普通实例目录）
    pub remote: String,
    /// 所属 .minecraft 根目录
    pub root: String,
    /// V = FCL/ZL 版本目录, D = 普通实例目录
    pub kind: String,
    pub run_dir: String,
    pub meta_jar_id: String,
    pub meta_jar_exists: bool,
    pub jars: Vec<String>,
    pub jsons: Vec<String>,
    pub dirs: Vec<String>,
    pub root_files: Vec<RawFile>,
    pub version_files: Vec<RawFile>,
    pub version_jars: Vec<String>,
    pub mods: Vec<String>,
    pub disabled_mods: Vec<String>,
    pub configs: Vec<String>,
    pub libs: Vec<String>,
}

#[derive(Debug, Clone)]
pub struct DetectResult {
    pub pack_name: String,
    pub mc_version: String,
    pub loader: String,
    pub loader_version: String,
    pub modpack_name: String,
    pub modpack_version: String,
    pub modpack_type: String,
    pub is_modpack: bool,
    pub inherited_from: String,
    pub main_class: String,
    pub jar_id: String,
    pub version_json_ok: bool,
    pub mod_count: usize,
    pub disabled_mod_count: usize,
    pub config_count: usize,
    pub mod_names: Vec<String>,
    pub disabled_mod_names: Vec<String>,
    pub has_optifine: bool,
    pub(crate) mc_conf: i32,
    pub(crate) loader_conf: i32,
    pub(crate) name_conf: i32,
}

impl DetectResult {
    pub fn new(real_name: &str) -> Self {
        DetectResult {
            pack_name: real_name.to_string(),
            mc_version: "未识别".to_string(),
            loader: "未识别".to_string(),
            loader_version: String::new(),
            modpack_name: String::new(),
            modpack_version: String::new(),
            modpack_type: String::new(),
            is_modpack: false,
            inherited_from: String::new(),
            main_class: String::new(),
            jar_id: String::new(),
            version_json_ok: false,
            mod_count: 0,
            disabled_mod_count: 0,
            config_count: 0,
            mod_names: Vec::new(),
            disabled_mod_names: Vec::new(),
            has_optifine: false,
            mc_conf: 1,
            loader_conf: 0,
            name_conf: 1,
        }
    }

    pub fn set_mc(&mut self, v: &str, conf: i32) {
        if !v.is_empty() && conf >= self.mc_conf {
            self.mc_version = v.to_string();
            self.mc_conf = conf;
        }
    }

    pub fn set_loader(&mut self, v: &str, lv: &str, conf: i32) {
        if v.is_empty() || conf < self.loader_conf {
            return;
        }
        let changed = v != self.loader;
        self.loader = v.to_string();
        if !lv.is_empty() {
            self.loader_version = lv.to_string();
        } else if changed {
            self.loader_version.clear();
        }
        self.loader_conf = conf;
    }

    pub fn set_name(&mut self, v: &str, conf: i32) {
        let t = v.trim();
        if !t.is_empty() && conf >= self.name_conf {
            self.pack_name = t.to_string();
            self.name_conf = conf;
        }
    }
}

#[derive(Debug, Clone)]
pub struct InstOut {
    pub name: String,
    pub mc_version: String,
    pub loader: String,
    pub loader_version: String,
    pub mod_count: usize,
    pub disabled_mod_count: usize,
    pub config_count: usize,
    pub fcl_version: bool,
    pub valid: bool,
    pub invalid_reason: String,
    pub version_path: String,
    pub run_path: String,
    pub jar_id: String,
    pub has_optifine: bool,
    pub mod_names: Vec<String>,
    pub disabled_mod_names: Vec<String>,
}
