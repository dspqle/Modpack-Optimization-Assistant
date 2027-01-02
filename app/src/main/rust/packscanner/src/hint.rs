//! 版本号 / 加载器提示解析：移植自 OptimizerEngine 中的正则规则，避免引入 regex 依赖。

#[derive(Debug, Default)]
pub struct LoaderHint {
    pub mc: Option<String>,
    pub loader: String,
    pub loader_ver: String,
}

fn at(b: &[u8], i: usize) -> Option<u8> {
    b.get(i).copied()
}

/// 在 `b[i..]` 精确匹配 `1.\d+.\d+`
fn mc_ver_at(b: &[u8], i: usize) -> Option<usize> {
    if at(b, i) != Some(b'1') || at(b, i + 1) != Some(b'.') {
        return None;
    }
    let mut j = i + 2;
    let s = j;
    while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
        j += 1;
    }
    if j == s || at(b, j) != Some(b'.') {
        return None;
    }
    j += 1;
    let s2 = j;
    while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
        j += 1;
    }
    if j == s2 {
        return None;
    }
    Some(j)
}

/// 首个 `1.\d+.\d+`
pub fn first_mc_ver(s: &str) -> Option<String> {
    let b = s.as_bytes();
    for i in 0..b.len() {
        if let Some(end) = mc_ver_at(b, i) {
            return Some(String::from_utf8_lossy(&b[i..end]).into_owned());
        }
    }
    None
}

/// `(?:forge|neoforge|fabric|quilt)[-_]?(1.\d+.\d+)` 的 group(1)
fn loader_mc_ver(low: &str) -> Option<String> {
    let b = low.as_bytes();
    for i in 0..b.len() {
        for kw in ["forge", "neoforge", "fabric", "quilt"] {
            if b[i..].starts_with(kw.as_bytes()) {
                let mut j = i + kw.len();
                if matches!(at(b, j), Some(b'-') | Some(b'_')) {
                    j += 1;
                }
                if let Some(end) = mc_ver_at(b, j) {
                    return Some(low[j..end].to_string());
                }
            }
        }
    }
    None
}

/// `neoforge[-_]?(2[0-9].\d+)` 的 group(1)
fn neo_mc_ver(low: &str) -> Option<String> {
    let b = low.as_bytes();
    let mut from = 0;
    while let Some(pos) = low[from..].find("neoforge") {
        let mut j = from + pos + "neoforge".len();
        if matches!(at(b, j), Some(b'-') | Some(b'_')) {
            j += 1;
        }
        if at(b, j) == Some(b'2') && at(b, j + 1).map_or(false, |c| c.is_ascii_digit()) && at(b, j + 2) == Some(b'.') {
            let mut k = j + 3;
            let st = k;
            while at(b, k).map_or(false, |c| c.is_ascii_digit()) {
                k += 1;
            }
            if k > st {
                return Some(low[j..k].to_string());
            }
        }
        from = from + pos + 1;
    }
    None
}

pub fn neo_to_mc(neo: &str) -> String {
    let mut parts = neo.split('.');
    let major = match parts.next().and_then(|p| p.parse::<i32>().ok()) {
        Some(v) => v,
        None => return String::new(),
    };
    let minor = match parts.next().and_then(|p| p.parse::<i32>().ok()) {
        Some(v) => v,
        None => return String::new(),
    };
    // NeoForge 正式版本号从 20.x 起（对应 MC 1.20.x）；早期 FML 独立版本号(4.x)不换算
    if !(20..=99).contains(&major) {
        return String::new();
    }
    if minor == 0 {
        format!("1.{}", major)
    } else {
        format!("1.{}.{}", major, minor)
    }
}

/// 从 `b[i..]` 精确匹配 `\d+\.\d+(?:\.\d+)+`
fn num_ver_at(b: &[u8], i: usize) -> Option<usize> {
    let mut j = i;
    let s = j;
    while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
        j += 1;
    }
    if j == s || at(b, j) != Some(b'.') {
        return None;
    }
    j += 1;
    let s2 = j;
    while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
        j += 1;
    }
    if j == s2 {
        return None;
    }
    let mut groups = 1; // 已匹配 `\d+\.\d+`
    loop {
        if at(b, j) != Some(b'.') || !at(b, j + 1).map_or(false, |c| c.is_ascii_digit()) {
            break;
        }
        j += 1;
        while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
            j += 1;
        }
        groups += 1;
    }
    if groups >= 2 {
        Some(j)
    } else {
        None
    }
}

/// 首个 `\d+\.\d+(?:\.\d+)+`
pub fn first_num_ver(s: &str) -> Option<String> {
    let b = s.as_bytes();
    for i in 0..b.len() {
        if let Some(end) = num_ver_at(b, i) {
            return Some(s[i..end].to_string());
        }
    }
    None
}

/// 首个 `1.\d+(?:\.\d+)?-` 前缀（Forge 版本中的 MC 段）
pub fn forge_mc_prefix(ver: &str) -> String {
    let b = ver.as_bytes();
    if at(b, 0) != Some(b'1') || at(b, 1) != Some(b'.') {
        return String::new();
    }
    let mut j = 2;
    let s = j;
    while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
        j += 1;
    }
    if j == s {
        return String::new();
    }
    if at(b, j) == Some(b'.') {
        let s2 = j + 1;
        let mut k = s2;
        while at(b, k).map_or(false, |c| c.is_ascii_digit()) {
            k += 1;
        }
        if k == s2 {
            return String::new();
        }
        j = k;
    }
    if at(b, j) == Some(b'-') {
        return ver[..j].to_string();
    }
    String::new()
}

/// 去掉 Forge 版本开头的 `1.x(.y)-`
pub fn strip_forge_mc_prefix(ver: &str) -> String {
    let p = forge_mc_prefix(ver);
    if p.is_empty() {
        ver.to_string()
    } else {
        ver[p.len() + 1..].to_string()
    }
}

fn parse_version_with_suffix(rest: &str) -> Option<String> {
    // `\d+\.\d+(?:\.\d+)*(?:-(?:alpha|beta|rc)\d*)?`
    let b = rest.as_bytes();
    for start in 0..b.len() {
        if !at(b, start).map_or(false, |c| c.is_ascii_digit()) {
            continue;
        }
        let mut j = start;
        while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
            j += 1;
        }
        if at(b, j) != Some(b'.') {
            continue;
        }
        j += 1;
        let s2 = j;
        while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
            j += 1;
        }
        if j == s2 {
            continue;
        }
        loop {
            if at(b, j) != Some(b'.') || !at(b, j + 1).map_or(false, |c| c.is_ascii_digit()) {
                break;
            }
            j += 1;
            while at(b, j).map_or(false, |c| c.is_ascii_digit()) {
                j += 1;
            }
        }
        let base_end = j;
        if at(b, j) == Some(b'-') {
            let mut k = j + 1;
            let low_rest = &rest[j + 1..];
            let mut matched = false;
            for kw in ["alpha", "beta", "rc"] {
                if low_rest.len() >= kw.len() && low_rest[..kw.len()].eq_ignore_ascii_case(kw) {
                    k = j + 1 + kw.len();
                    while at(b, k).map_or(false, |c| c.is_ascii_digit()) {
                        k += 1;
                    }
                    matched = true;
                    break;
                }
            }
            if matched {
                return Some(rest[start..k].to_string());
            }
        }
        return Some(rest[start..base_end].to_string());
    }
    None
}

fn forge_ver(low: &str) -> String {
    let b = low.as_bytes();
    let mut from = 0;
    while let Some(pos) = low[from..].find("forge") {
        let mut j = from + pos + "forge".len();
        if matches!(at(b, j), Some(b'-') | Some(b'_')) {
            j += 1;
        }
        if let Some(mc_end) = mc_ver_at(b, j) {
            if matches!(at(b, mc_end), Some(b'-') | Some(b'_')) {
                j = mc_end + 1;
            }
        }
        if let Some(end) = num_ver_at(b, j) {
            return low[j..end].to_string();
        }
        from = from + pos + 1;
    }
    String::new()
}

fn fabric_ver(low: &str) -> String {
    let b = low.as_bytes();
    let mut from = 0;
    while let Some(pos) = low[from..].find("fabric") {
        let mut j = from + pos + "fabric".len();
        if matches!(at(b, j), Some(b'-') | Some(b'_')) {
            j += 1;
        }
        if low[j..].starts_with("loader") {
            j += "loader".len();
            if matches!(at(b, j), Some(b'-') | Some(b'_')) {
                j += 1;
            }
        }
        if let Some(end) = num_ver_at(b, j) {
            return low[j..end].to_string();
        }
        from = from + pos + 1;
    }
    if low.contains("fabric-loader") {
        if let Some(v) = first_num_ver(low) {
            return v;
        }
    }
    String::new()
}

/// 解析任意文本中的 MC 版本与加载器提示（对应 parseLoaderHint）
pub fn parse_loader_hint(text: &str) -> LoaderHint {
    let mut h = LoaderHint::default();
    if text.is_empty() {
        return h;
    }
    let low = text.to_lowercase();

    let mut mc = loader_mc_ver(&low);
    if mc.is_none() {
        mc = first_mc_ver(&low);
    }
    if mc.is_none() {
        if let Some(n) = neo_mc_ver(&low) {
            let converted = neo_to_mc(&n);
            if !converted.is_empty() {
                mc = Some(converted);
            }
        }
    }

    if low.contains("cleanroom") {
        h.loader = "Cleanroom".to_string();
        if let Some(idx) = low.find("cleanroom") {
            let rest = &low[idx + "cleanroom".len()..];
            if let Some(v) = parse_version_with_suffix(rest) {
                h.loader_ver = v;
            }
        }
        if mc.is_none() {
            mc = Some("1.12.2".to_string());
        }
    } else if low.contains("neoforge") {
        h.loader = "NeoForge".to_string();
        if let Some(idx) = low.find("neoforge") {
            if let Some(v) = first_num_ver(&low[idx..]) {
                h.loader_ver = v;
            }
        }
    } else if low.contains("forge") {
        h.loader = "Forge".to_string();
        h.loader_ver = forge_ver(&low);
    } else if low.contains("fabric") {
        h.loader = "Fabric".to_string();
        h.loader_ver = fabric_ver(&low);
    } else if low.contains("quilt") {
        h.loader = "Quilt".to_string();
        if let Some(v) = first_num_ver(&low) {
            if !v.starts_with("1.") {
                h.loader_ver = v;
            }
        }
    }

    h.mc = mc;
    h
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mc_and_loader_patterns() {
        assert_eq!(first_mc_ver("pack-1.20.1-forge"), Some("1.20.1".into()));
        let h = parse_loader_hint("1.20.1-forge-47.4.0");
        assert_eq!(h.mc.as_deref(), Some("1.20.1"));
        assert_eq!(h.loader, "Forge");
        assert_eq!(h.loader_ver, "47.4.0");

        let h = parse_loader_hint("fabric-loader-0.15.11-1.20.4");
        assert_eq!(h.mc.as_deref(), Some("1.20.4"));
        assert_eq!(h.loader, "Fabric");
        assert_eq!(h.loader_ver, "0.15.11");

        // NeoForge 2x 版本换算
        let h = parse_loader_hint("neoforge-20.4.237");
        assert_eq!(h.mc.as_deref(), Some("1.20.4"));
        assert_eq!(h.loader, "NeoForge");
        assert_eq!(h.loader_ver, "20.4.237");

        let h = parse_loader_hint("cleanroom-0.3.6-alpha");
        assert_eq!(h.mc.as_deref(), Some("1.12.2"));
        assert_eq!(h.loader, "Cleanroom");
        assert_eq!(h.loader_ver, "0.3.6-alpha");

        let h = parse_loader_hint("quilt-loader-0.26.0-beta.1");
        assert_eq!(h.loader, "Quilt");
        assert_eq!(h.loader_ver, "0.26.0");
    }

    #[test]
    fn forge_prefix() {
        assert_eq!(forge_mc_prefix("1.20.1-47.4.0"), "1.20.1");
        assert_eq!(strip_forge_mc_prefix("1.20.1-47.4.0"), "47.4.0");
        assert_eq!(strip_forge_mc_prefix("47.4.0"), "47.4.0");
        assert_eq!(neo_to_mc("20.4.1"), "1.20.4");
        assert_eq!(neo_to_mc("20.0.1"), "1.20");
        assert_eq!(neo_to_mc("4.2.0"), "");
    }

    #[test]
    fn library_path_hints() {
        let h = parse_loader_hint("libraries/net/minecraftforge/forge/1.20.1-47.2.0/forge.jar");
        assert_eq!(h.mc.as_deref(), Some("1.20.1"));
        assert_eq!(h.loader, "Forge");
    }
}
