//! 极简 JSON 解析器：仅覆盖扫描元数据所需的 org.json 语义（对象/数组/字符串/数字/布尔/null）。

#[derive(Debug, Clone, PartialEq)]
pub enum Json {
    Null,
    Bool(bool),
    Num(f64),
    Str(String),
    Arr(Vec<Json>),
    Obj(Vec<(String, Json)>),
}

impl Json {
    pub fn parse(input: &str) -> Option<Json> {
        let mut p = Parser { b: input.as_bytes(), i: 0 };
        p.skip_ws();
        let v = p.value()?;
        p.skip_ws();
        if p.i != p.b.len() {
            return None;
        }
        Some(v)
    }

    pub fn get(&self, key: &str) -> Option<&Json> {
        if let Json::Obj(entries) = self {
            // 与 org.json JSONObject 一致：重复键以最后一次出现为准
            for (k, v) in entries.iter().rev() {
                if k == key {
                    return Some(v);
                }
            }
        }
        None
    }

    pub fn has(&self, key: &str) -> bool {
        self.get(key).is_some()
    }

    /// 对应 JSONObject.optString(key, "")：字符串原样返回，数字/布尔转文本，其余返回空串
    pub fn opt_str(&self, key: &str) -> String {
        match self.get(key) {
            Some(Json::Str(s)) => s.clone(),
            Some(Json::Num(n)) => {
                if n.fract() == 0.0 && *n >= i64::MIN as f64 && *n <= i64::MAX as f64 {
                    format!("{}", *n as i64)
                } else {
                    format!("{}", n)
                }
            }
            Some(Json::Bool(b)) => b.to_string(),
            _ => String::new(),
        }
    }

    pub fn opt_obj(&self, key: &str) -> Option<&Json> {
        match self.get(key) {
            Some(v @ Json::Obj(_)) => Some(v),
            _ => None,
        }
    }

    pub fn opt_arr(&self, key: &str) -> Option<&[Json]> {
        match self.get(key) {
            Some(Json::Arr(a)) => Some(a.as_slice()),
            _ => None,
        }
    }

    pub fn opt_bool(&self, key: &str, def: bool) -> bool {
        match self.get(key) {
            Some(Json::Bool(b)) => *b,
            Some(Json::Num(n)) => *n != 0.0,
            Some(Json::Str(s)) => s.eq_ignore_ascii_case("true"),
            _ => def,
        }
    }

}

struct Parser<'a> {
    b: &'a [u8],
    i: usize,
}

impl<'a> Parser<'a> {
    fn skip_ws(&mut self) {
        while self.i < self.b.len() && matches!(self.b[self.i], b' ' | b'\t' | b'\n' | b'\r') {
            self.i += 1;
        }
    }

    fn peek(&self) -> Option<u8> {
        self.b.get(self.i).copied()
    }

    fn value(&mut self) -> Option<Json> {
        self.skip_ws();
        match self.peek()? {
            b'{' => self.object(),
            b'[' => self.array(),
            b'"' => self.string().map(Json::Str),
            b't' => {
                self.literal(b"true")?;
                Some(Json::Bool(true))
            }
            b'f' => {
                self.literal(b"false")?;
                Some(Json::Bool(false))
            }
            b'n' => {
                self.literal(b"null")?;
                Some(Json::Null)
            }
            _ => self.number(),
        }
    }

    fn literal(&mut self, lit: &[u8]) -> Option<()> {
        if self.b.get(self.i..self.i + lit.len())? == lit {
            self.i += lit.len();
            Some(())
        } else {
            None
        }
    }

    fn object(&mut self) -> Option<Json> {
        self.i += 1; // {
        let mut out = Vec::new();
        self.skip_ws();
        if self.peek() == Some(b'}') {
            self.i += 1;
            return Some(Json::Obj(out));
        }
        loop {
            self.skip_ws();
            if self.peek() != Some(b'"') {
                return None;
            }
            let key = self.string()?;
            self.skip_ws();
            if self.peek() != Some(b':') {
                return None;
            }
            self.i += 1;
            let val = self.value()?;
            out.push((key, val));
            self.skip_ws();
            match self.peek()? {
                b',' => {
                    self.i += 1;
                }
                b'}' => {
                    self.i += 1;
                    return Some(Json::Obj(out));
                }
                _ => return None,
            }
        }
    }

    fn array(&mut self) -> Option<Json> {
        self.i += 1; // [
        let mut out = Vec::new();
        self.skip_ws();
        if self.peek() == Some(b']') {
            self.i += 1;
            return Some(Json::Arr(out));
        }
        loop {
            let val = self.value()?;
            out.push(val);
            self.skip_ws();
            match self.peek()? {
                b',' => {
                    self.i += 1;
                }
                b']' => {
                    self.i += 1;
                    return Some(Json::Arr(out));
                }
                _ => return None,
            }
        }
    }

    fn string(&mut self) -> Option<String> {
        // 进入时指向开头的双引号
        self.i += 1;
        let mut out = String::new();
        let mut seg_start = self.i;
        loop {
            if self.i >= self.b.len() {
                return None;
            }
            match self.b[self.i] {
                b'"' => {
                    out.push_str(&String::from_utf8_lossy(&self.b[seg_start..self.i]));
                    self.i += 1;
                    return Some(out);
                }
                b'\\' => {
                    out.push_str(&String::from_utf8_lossy(&self.b[seg_start..self.i]));
                    self.i += 1;
                    let esc = *self.b.get(self.i)?;
                    self.i += 1;
                    match esc {
                        b'"' => out.push('"'),
                        b'\\' => out.push('\\'),
                        b'/' => out.push('/'),
                        b'b' => out.push('\u{0008}'),
                        b'f' => out.push('\u{000C}'),
                        b'n' => out.push('\n'),
                        b'r' => out.push('\r'),
                        b't' => out.push('\t'),
                        b'u' => {
                            let hi = self.hex4()?;
                            let ch = if (0xD800..=0xDBFF).contains(&hi) {
                                // 代理对
                                if self.b.get(self.i) == Some(&b'\\')
                                    && self.b.get(self.i + 1) == Some(&b'u')
                                {
                                    self.i += 2;
                                    let lo = self.hex4()?;
                                    if (0xDC00..=0xDFFF).contains(&lo) {
                                        let cp = 0x10000
                                            + (((hi as u32) - 0xD800) << 10)
                                            + ((lo as u32) - 0xDC00);
                                        char::from_u32(cp).unwrap_or('\u{FFFD}')
                                    } else {
                                        '\u{FFFD}'
                                    }
                                } else {
                                    '\u{FFFD}'
                                }
                            } else {
                                char::from_u32(hi as u32).unwrap_or('\u{FFFD}')
                            };
                            out.push(ch);
                        }
                        other => out.push(other as char),
                    }
                    seg_start = self.i;
                }
                _ => self.i += 1,
            }
        }
    }

    fn hex4(&mut self) -> Option<u16> {
        let s = self.b.get(self.i..self.i + 4)?;
        let mut v: u16 = 0;
        for &c in s {
            let d = match c {
                b'0'..=b'9' => (c - b'0') as u16,
                b'a'..=b'f' => (c - b'a' + 10) as u16,
                b'A'..=b'F' => (c - b'A' + 10) as u16,
                _ => return None,
            };
            v = (v << 4) | d;
        }
        self.i += 4;
        Some(v)
    }

    fn number(&mut self) -> Option<Json> {
        let start = self.i;
        if self.peek() == Some(b'-') {
            self.i += 1;
        }
        while let Some(c) = self.peek() {
            if c.is_ascii_digit() || matches!(c, b'.' | b'e' | b'E' | b'+' | b'-') {
                self.i += 1;
            } else {
                break;
            }
        }
        if self.i == start {
            return None;
        }
        let s = std::str::from_utf8(&self.b[start..self.i]).ok()?;
        s.parse::<f64>().ok().map(Json::Num)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_manifest() {
        let txt = r#"{"name":"Test Pack","version":"1.0","minecraft":{"version":"1.20.1","modLoaders":[{"id":"forge-47.2.0","primary":true}]}}"#;
        let j = Json::parse(txt).unwrap();
        assert_eq!(j.opt_str("name"), "Test Pack");
        let mc = j.opt_obj("minecraft").unwrap();
        assert_eq!(mc.opt_str("version"), "1.20.1");
        let ml = mc.opt_arr("modLoaders").unwrap();
        assert_eq!(ml[0].opt_str("id"), "forge-47.2.0");
    }

    #[test]
    fn handles_escapes_and_bad_input() {
        let j = Json::parse(r#"{"a":"x\"y\n\u4e2d"}"#).unwrap();
        assert_eq!(j.opt_str("a"), "x\"y\n中");
        assert!(Json::parse("{bad").is_none());
    }
}
