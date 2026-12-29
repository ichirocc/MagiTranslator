//! GGUF reader (the subset llama.cpp's PLaMo 3 model uses): metadata and tensor descriptors.

use std::collections::HashMap;

#[derive(Debug, Clone)]
pub enum Value {
    U(u64),
    I(i64),
    F(f64),
    Bool(bool),
    Str(String),
    Arr(Vec<Value>),
}

impl Value {
    pub fn as_u64(&self) -> Option<u64> {
        match self {
            Value::U(v) => Some(*v),
            Value::I(v) if *v >= 0 => Some(*v as u64),
            _ => None,
        }
    }
    pub fn as_f64(&self) -> Option<f64> {
        match self {
            Value::F(v) => Some(*v),
            Value::U(v) => Some(*v as f64),
            Value::I(v) => Some(*v as f64),
            _ => None,
        }
    }
    pub fn as_str(&self) -> Option<&str> {
        match self {
            Value::Str(s) => Some(s),
            _ => None,
        }
    }
    pub fn as_arr(&self) -> Option<&[Value]> {
        match self {
            Value::Arr(a) => Some(a),
            _ => None,
        }
    }
}

#[derive(Debug, Clone)]
pub struct TensorInfo {
    pub name: String,
    /// ggml order: ne[0] is the innermost (row length)
    pub dims: Vec<u64>,
    pub ggml_type: u32,
    /// byte offset inside the data section
    pub offset: u64,
}

pub struct Gguf {
    pub kv: HashMap<String, Value>,
    pub tensors: Vec<TensorInfo>,
    /// the whole file; tensor data starts at `data_start`
    pub bytes: Bytes,
    pub data_start: usize,
}

/// Elements reserved in advance from a count read in the file, at most.
const MAX_PREALLOC: usize = 1 << 16;

struct Cur<'a> {
    b: &'a [u8],
    p: usize,
}

impl<'a> Cur<'a> {
    fn take(&mut self, n: usize) -> Result<&'a [u8], String> {
        let end = self.p.checked_add(n).filter(|&e| e <= self.b.len()).ok_or("GGUF: truncated")?;
        let s = &self.b[self.p..end];
        self.p = end;
        Ok(s)
    }
    fn u32(&mut self) -> Result<u32, String> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }
    fn u64(&mut self) -> Result<u64, String> {
        Ok(u64::from_le_bytes(self.take(8)?.try_into().unwrap()))
    }
    fn string(&mut self) -> Result<String, String> {
        let n = self.u64()? as usize;
        Ok(String::from_utf8_lossy(self.take(n)?).into_owned())
    }
    fn value(&mut self, t: u32, depth: u32) -> Result<Value, String> {
        Ok(match t {
            0 => Value::U(self.take(1)?[0] as u64),
            1 => Value::I(self.take(1)?[0] as i8 as i64),
            2 => Value::U(u16::from_le_bytes(self.take(2)?.try_into().unwrap()) as u64),
            3 => Value::I(i16::from_le_bytes(self.take(2)?.try_into().unwrap()) as i64),
            4 => Value::U(self.u32()? as u64),
            5 => Value::I(self.u32()? as i32 as i64),
            6 => Value::F(f32::from_le_bytes(self.take(4)?.try_into().unwrap()) as f64),
            7 => Value::Bool(self.take(1)?[0] != 0),
            8 => Value::Str(self.string()?),
            9 => {
                if depth > 2 {
                    return Err("GGUF: nested arrays too deep".into());
                }
                let at = self.u32()?;
                let n = self.u64()? as usize;
                if n > self.b.len() {
                    return Err("GGUF: array too long".into());
                }
                // capacity from the file is capped: a corrupt count asked for terabytes, and a failed allocation
                // aborts the process (no panic to catch); every element takes at least a byte, so a real array
                // grows past the cap as it is read
                let mut v = Vec::with_capacity(n.min(MAX_PREALLOC));
                for _ in 0..n {
                    v.push(self.value(at, depth + 1)?);
                }
                Value::Arr(v)
            }
            10 => Value::U(self.u64()?),
            11 => Value::I(self.u64()? as i64),
            12 => Value::F(f64::from_le_bytes(self.take(8)?.try_into().unwrap())),
            _ => return Err(format!("GGUF: unknown value type {t}")),
        })
    }
}

/// The file's bytes: memory-mapped read-only (as llama.cpp's LLAMA_LOAD_MODE_MMAP: the weights stay in the
/// page cache instead of a 0.6-1.8 GB heap copy), or owned when mapping is not available.
pub enum Bytes {
    Owned(Vec<u8>),
    #[cfg(unix)]
    Mapped(*const u8, usize),
}

// SAFETY: a private read-only mapping (or an owned Vec): never written, unmapped only in Drop
unsafe impl Send for Bytes {}
unsafe impl Sync for Bytes {}

#[cfg(unix)]
extern "C" {
    fn mmap(addr: *mut std::ffi::c_void, len: usize, prot: i32, flags: i32, fd: i32, off: i64) -> *mut std::ffi::c_void;
    fn munmap(addr: *mut std::ffi::c_void, len: usize) -> i32;
}

impl std::ops::Deref for Bytes {
    type Target = [u8];
    fn deref(&self) -> &[u8] {
        match self {
            Bytes::Owned(v) => v,
            #[cfg(unix)]
            // SAFETY: mmap gave `n` readable bytes at `p`, mapped until Drop
            Bytes::Mapped(p, n) => unsafe { std::slice::from_raw_parts(*p, *n) },
        }
    }
}

impl Drop for Bytes {
    fn drop(&mut self) {
        #[cfg(unix)]
        // SAFETY: the mapping made in `open`, unmapped once; no slice of it outlives `self`
        if let Bytes::Mapped(p, n) = *self { unsafe { munmap(p as *mut _, n); } }
    }
}

impl Bytes {
    pub fn map(path: &str) -> Result<Bytes, String> {
        #[cfg(unix)]
        {
            use std::os::fd::AsRawFd;
            let f = std::fs::File::open(path).map_err(|e| format!("{path}: {e}"))?;
            let n = f.metadata().map_err(|e| format!("{path}: {e}"))?.len() as usize;
            if n > 0 {
                // PROT_READ = 1, MAP_PRIVATE = 2 (Linux / Android)
                // SAFETY: a new private read-only mapping of an open file; the result is checked before use
                let p = unsafe { mmap(std::ptr::null_mut(), n, 1, 2, f.as_raw_fd(), 0) };
                if p as isize != -1 && !p.is_null() { return Ok(Bytes::Mapped(p as *const u8, n)); }
            }
        }
        Ok(Bytes::Owned(std::fs::read(path).map_err(|e| format!("{path}: {e}"))?))
    }
}

impl Gguf {
    pub fn load(path: &str) -> Result<Gguf, String> {
        Self::parse_bytes(Bytes::map(path)?)
    }

    pub fn parse(bytes: Vec<u8>) -> Result<Gguf, String> { Self::parse_bytes(Bytes::Owned(bytes)) }

    fn parse_bytes(bytes: Bytes) -> Result<Gguf, String> {
        let mut c = Cur { b: &bytes, p: 0 };
        if c.take(4)? != b"GGUF" {
            return Err("not a GGUF file".into());
        }
        let version = c.u32()?;
        if version < 2 {
            return Err(format!("GGUF version {version} not supported"));
        }
        let nt = c.u64()? as usize;
        let nkv = c.u64()? as usize;
        let mut kv = HashMap::new();
        for _ in 0..nkv {
            let k = c.string()?;
            let t = c.u32()?;
            let v = c.value(t, 0)?;
            kv.insert(k, v);
        }
        if nt > c.b.len() { return Err("GGUF: tensor count larger than the file".into()); }
        let mut tensors = Vec::with_capacity(nt.min(MAX_PREALLOC));
        for _ in 0..nt {
            let name = c.string()?;
            let nd = c.u32()? as usize;
            if nd > 4 {
                return Err("GGUF: too many dimensions".into());
            }
            let mut dims = Vec::with_capacity(nd);
            for _ in 0..nd {
                dims.push(c.u64()?);
            }
            // some writers pad the dimensions with 1s (a vector as [n, 1, 1, 1])
            while dims.len() > 1 && dims.last() == Some(&1) { dims.pop(); }
            let ggml_type = c.u32()?;
            let offset = c.u64()?;
            tensors.push(TensorInfo { name, dims, ggml_type, offset });
        }
        let align = kv.get("general.alignment").and_then(|v| v.as_u64()).unwrap_or(32) as usize;
        if align == 0 || align > 1 << 20 { return Err(format!("GGUF: alignment {align}")); }   // 0 divided by zero
        let data_start = (c.p + align - 1) / align * align;
        Ok(Gguf { kv, tensors, bytes, data_start })
    }

    pub fn get(&self, k: &str) -> Option<&Value> {
        self.kv.get(k)
    }

    pub fn tensor(&self, name: &str) -> Option<&TensorInfo> {
        self.tensors.iter().find(|t| t.name == name)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn header(nt: u64, nkv: u64) -> Vec<u8> {
        let mut b = b"GGUF".to_vec();
        b.extend_from_slice(&3u32.to_le_bytes());
        b.extend_from_slice(&nt.to_le_bytes());
        b.extend_from_slice(&nkv.to_le_bytes());
        b
    }

    #[test]
    fn huge_counts_are_errors_not_aborts() {
        // a tensor count of 2^40: refused before any allocation (it used to reserve ~70 TB and abort)
        assert!(Gguf::parse(header(1 << 40, 0)).is_err());
        // an array of 2^40 elements in a one-entry header: capped reservation, then "truncated"
        let mut b = header(0, 1);
        b.extend_from_slice(&1u64.to_le_bytes());
        b.push(b'k');
        b.extend_from_slice(&9u32.to_le_bytes());   // array
        b.extend_from_slice(&4u32.to_le_bytes());   // of u32
        b.extend_from_slice(&(1u64 << 40).to_le_bytes());
        assert!(Gguf::parse(b).is_err());
    }

    #[test]
    fn zero_alignment_is_an_error() {
        let mut b = header(0, 1);
        let k = b"general.alignment";
        b.extend_from_slice(&(k.len() as u64).to_le_bytes());
        b.extend_from_slice(k);
        b.extend_from_slice(&4u32.to_le_bytes());
        b.extend_from_slice(&0u32.to_le_bytes());
        assert!(Gguf::parse(b).is_err());
    }
}
