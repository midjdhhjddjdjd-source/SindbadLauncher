//! Native hashing for the launcher: the two mod fingerprints, plus SHA-256
//! over a mapped file for runtime pack verification.
//!
//! Original description follows.
//!
//! Native implementation of the two mod fingerprints the launcher needs:
//! the SHA-1 of the whole file (Modrinth) and the CurseForge MurmurHash2
//! computed over the file with ASCII whitespace bytes removed.
//!
//! The Kotlin implementation reads the file twice and does two per-byte
//! loops; here the file is mapped once and both hashes are computed over
//! the same mapping.

use std::panic::{catch_unwind, AssertUnwindSafe};

const M32: u32 = 0x5bd1_e995;
const R32: u32 = 24;

/// Bytes CurseForge's fingerprint removes before hashing: \t, \n, \r, space.
const SKIP: [bool; 256] = {
    let mut table = [false; 256];
    table[0x09] = true;
    table[0x0a] = true;
    table[0x0d] = true;
    table[0x20] = true;
    table
};

/// CurseForge fingerprint: MurmurHash2 over the file with whitespace removed,
/// seeded with 1, with the filtered length mixed into the initial state.
pub fn curseforge_murmur2(data: &[u8]) -> u32 {
    let filtered_len = data.iter().filter(|b| !SKIP[**b as usize]).count() as u32;
    let mut h: u32 = 1 ^ filtered_len;

    let mut buf = [0u8; 4];
    let mut filled = 0usize;
    for &byte in data {
        if SKIP[byte as usize] {
            continue;
        }
        buf[filled] = byte;
        filled += 1;
        if filled == 4 {
            let mut k = u32::from_le_bytes(buf);
            k = k.wrapping_mul(M32);
            k ^= k >> R32;
            k = k.wrapping_mul(M32);
            h = h.wrapping_mul(M32);
            h ^= k;
            filled = 0;
        }
    }

    match filled {
        3 => {
            h ^= (buf[2] as u32) << 16;
            h ^= (buf[1] as u32) << 8;
            h ^= buf[0] as u32;
            h = h.wrapping_mul(M32);
        }
        2 => {
            h ^= (buf[1] as u32) << 8;
            h ^= buf[0] as u32;
            h = h.wrapping_mul(M32);
        }
        1 => {
            h ^= buf[0] as u32;
            h = h.wrapping_mul(M32);
        }
        _ => {}
    }

    h ^= h >> 13;
    h = h.wrapping_mul(M32);
    h ^= h >> 15;
    h
}

/// 分块版的 CurseForge 指纹。语义和 `curseforge_murmur2` 完全一样，只是过滤后的
/// 总长度要在第二遍之前先数出来，所以调用方先扫一遍。
pub struct CurseforgeStream {
    h: u32,
    buf: [u8; 4],
    filled: usize,
}

impl CurseforgeStream {
    pub fn new(filtered_len: u32) -> Self {
        Self { h: 1 ^ filtered_len, buf: [0u8; 4], filled: 0 }
    }

    pub fn update(&mut self, data: &[u8]) {
        for &byte in data {
            if SKIP[byte as usize] {
                continue;
            }
            self.buf[self.filled] = byte;
            self.filled += 1;
            if self.filled == 4 {
                let mut k = u32::from_le_bytes(self.buf);
                k = k.wrapping_mul(M32);
                k ^= k >> R32;
                k = k.wrapping_mul(M32);
                self.h = self.h.wrapping_mul(M32);
                self.h ^= k;
                self.filled = 0;
            }
        }
    }

    pub fn finish(mut self) -> u32 {
        match self.filled {
            3 => {
                self.h ^= (self.buf[2] as u32) << 16;
                self.h ^= (self.buf[1] as u32) << 8;
                self.h ^= self.buf[0] as u32;
                self.h = self.h.wrapping_mul(M32);
            }
            2 => {
                self.h ^= (self.buf[1] as u32) << 8;
                self.h ^= self.buf[0] as u32;
                self.h = self.h.wrapping_mul(M32);
            }
            1 => {
                self.h ^= self.buf[0] as u32;
                self.h = self.h.wrapping_mul(M32);
            }
            _ => {}
        }
        self.h ^= self.h >> 13;
        self.h = self.h.wrapping_mul(M32);
        self.h ^= self.h >> 15;
        self.h
    }
}

/// SHA-1 over the whole file, as the Modrinth fingerprint needs.
pub fn sha1(data: &[u8]) -> [u8; 20] {
    let mut state: [u32; 5] = [0x6745_2301, 0xefcd_ab89, 0x98ba_dcfe, 0x1032_5476, 0xc3d2_e1f0];

    let mut chunks = data.chunks_exact(64);
    for chunk in &mut chunks {
        compress(&mut state, chunk);
    }

    // Tail: the remainder, the 0x80 marker, zero padding and the bit length.
    let remainder = chunks.remainder();
    let mut tail = [0u8; 128];
    tail[..remainder.len()].copy_from_slice(remainder);
    tail[remainder.len()] = 0x80;
    let tail_len = if remainder.len() < 56 { 64 } else { 128 };
    let bits = (data.len() as u64).wrapping_mul(8);
    tail[tail_len - 8..tail_len].copy_from_slice(&bits.to_be_bytes());
    for chunk in tail[..tail_len].chunks_exact(64) {
        compress(&mut state, chunk);
    }

    let mut out = [0u8; 20];
    for (i, word) in state.iter().enumerate() {
        out[i * 4..i * 4 + 4].copy_from_slice(&word.to_be_bytes());
    }
    out
}

/// 分块版 SHA-1：和 `sha1` 同一条压缩函数，只是把尾巴留到 `finish` 处理。
pub struct Sha1Stream {
    state: [u32; 5],
    pending: [u8; 64],
    pending_len: usize,
    total: u64,
}

impl Sha1Stream {
    pub fn new() -> Self {
        Self {
            state: [0x6745_2301, 0xefcd_ab89, 0x98ba_dcfe, 0x1032_5476, 0xc3d2_e1f0],
            pending: [0u8; 64],
            pending_len: 0,
            total: 0,
        }
    }

    pub fn update(&mut self, mut data: &[u8]) {
        self.total += data.len() as u64;

        if self.pending_len > 0 {
            let need = 64 - self.pending_len;
            let take = need.min(data.len());
            self.pending[self.pending_len..self.pending_len + take].copy_from_slice(&data[..take]);
            self.pending_len += take;
            data = &data[take..];
            if self.pending_len == 64 {
                let block = self.pending;
                compress(&mut self.state, &block);
                self.pending_len = 0;
            }
        }

        let mut chunks = data.chunks_exact(64);
        for chunk in &mut chunks {
            compress(&mut self.state, chunk);
        }
        let remainder = chunks.remainder();
        if !remainder.is_empty() {
            self.pending[..remainder.len()].copy_from_slice(remainder);
            self.pending_len = remainder.len();
        }
    }

    pub fn finish(mut self) -> [u8; 20] {
        let mut tail = [0u8; 128];
        let remainder = self.pending_len;
        tail[..remainder].copy_from_slice(&self.pending[..remainder]);
        tail[remainder] = 0x80;
        let tail_len = if remainder < 56 { 64 } else { 128 };
        let bits = self.total.wrapping_mul(8);
        tail[tail_len - 8..tail_len].copy_from_slice(&bits.to_be_bytes());
        for chunk in tail[..tail_len].chunks_exact(64) {
            compress(&mut self.state, chunk);
        }

        let mut out = [0u8; 20];
        for (i, word) in self.state.iter().enumerate() {
            out[i * 4..i * 4 + 4].copy_from_slice(&word.to_be_bytes());
        }
        out
    }
}

fn compress(state: &mut [u32; 5], block: &[u8]) {
    let mut w = [0u32; 80];
    for i in 0..16 {
        w[i] = u32::from_be_bytes([block[i * 4], block[i * 4 + 1], block[i * 4 + 2], block[i * 4 + 3]]);
    }
    for i in 16..80 {
        w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
    }

    let mut a = state[0];
    let mut b = state[1];
    let mut c = state[2];
    let mut d = state[3];
    let mut e = state[4];

    for (i, word) in w.iter().enumerate() {
        let (f, k) = match i {
            0..=19 => ((b & c) | ((!b) & d), 0x5a82_7999u32),
            20..=39 => (b ^ c ^ d, 0x6ed9_eba1),
            40..=59 => ((b & c) | (b & d) | (c & d), 0x8f1b_bcdc),
            _ => (b ^ c ^ d, 0xca62_c1d6),
        };
        let tmp = a
            .rotate_left(5)
            .wrapping_add(f)
            .wrapping_add(e)
            .wrapping_add(k)
            .wrapping_add(*word);
        e = d;
        d = c;
        c = b.rotate_left(30);
        b = a;
        a = tmp;
    }

    state[0] = state[0].wrapping_add(a);
    state[1] = state[1].wrapping_add(b);
    state[2] = state[2].wrapping_add(c);
    state[3] = state[3].wrapping_add(d);
    state[4] = state[4].wrapping_add(e);
}

/// Both fingerprints for one file, through the bounded streaming passes.
/// No mapping: a file being written while it is hashed must not be able to kill us.
pub fn fingerprints_of_file(path: &str) -> Result<(String, u32), String> {
    fingerprints_streaming(path)
}



/// 分块读一个文件，每块交给回调；读到的总字节数和调用方给的长度对不上就报错，
/// 绝不拿一份不完整的字节去算指纹。缓冲区固定 256 KiB，不随文件大小增长。
fn for_each_chunk(
    path: &str,
    expected: u64,
    mut handle: impl FnMut(&[u8]),
) -> Result<(), String> {
    use std::io::Read;

    let mut file = std::fs::File::open(path).map_err(|e| format!("open {path}: {e}"))?;
    let mut buf = vec![0u8; 256 * 1024];
    let mut total: u64 = 0;
    loop {
        let read = file.read(&mut buf).map_err(|e| format!("read {path}: {e}"))?;
        if read == 0 {
            break;
        }
        handle(&buf[..read]);
        total += read as u64;
    }
    if total != expected {
        return Err(format!("{path} changed while reading: {total} of {expected} bytes"));
    }
    Ok(())
}

/// 两个指纹：第一遍算 SHA-1 和过滤后的长度，第二遍算 MurmurHash2。
/// 两遍都用固定大小的缓冲，内存占用和文件大小无关。
pub fn fingerprints_streaming(path: &str) -> Result<(String, u32), String> {
    let expected = std::fs::metadata(path).map_err(|e| format!("stat {path}: {e}"))?.len();
    fingerprints_streaming_with_len(path, expected)
}

/// 和上面一样，但长度由调用方给出。分开写是为了让“文件在读之前就变短了”这件事
/// 能在单元测试里确定性地构造出来。
pub fn fingerprints_streaming_with_len(path: &str, expected: u64) -> Result<(String, u32), String> {
    let mut sha = Sha1Stream::new();
    let mut filtered: u64 = 0;
    for_each_chunk(path, expected, |chunk| {
        sha.update(chunk);
        filtered += chunk.iter().filter(|b| !SKIP[**b as usize]).count() as u64;
    })?;

    let mut murmur = CurseforgeStream::new(filtered as u32);
    for_each_chunk(path, expected, |chunk| murmur.update(chunk))?;

    let digest = sha.finish();
    let mut hex = String::with_capacity(40);
    for byte in digest {
        hex.push_str(&format!("{:02x}", byte));
    }
    Ok((hex, murmur.finish()))
}

/// SHA-256 of a whole file. Same bytes the Kotlin `MessageDigest` path produces;
/// the point is one mapping and one pass instead of a 64 KiB copy loop.
pub fn sha256(data: &[u8]) -> [u8; 32] {
    let mut hasher = Sha256State::new();
    hasher.update(data);
    hasher.finish()
}

/// 增量 SHA-256，给分块读文件用。
pub struct Sha256State(sha2::Sha256);

impl Sha256State {
    pub fn new() -> Self {
        use sha2::Digest;
        Self(sha2::Sha256::new())
    }

    pub fn update(&mut self, data: &[u8]) {
        use sha2::Digest;
        self.0.update(data);
    }

    pub fn finish(self) -> [u8; 32] {
        use sha2::Digest;
        self.0.finalize().into()
    }
}

// The JNI entry is compiled for every target: the JVM parity test loads a
// host build of this library, and the app loads the Android build.
mod jni_bridge {
    use super::*;
    use sha2::Digest as _;
    use jni::objects::{JByteArray, JObject, JString};
    use jni::sys::{jboolean, JNI_FALSE, JNI_TRUE};
    use jni::JNIEnv;


    /// Fills `out` with the 32 raw SHA-256 bytes of the file at `path`.
    /// Returns false and throws `java/io/IOException` when the file cannot be read.
    #[no_mangle]
    pub extern "system" fn Java_com_movtery_zalithlauncher_utils_file_NativeSha256_hash(
        mut env: JNIEnv,
        _this: JObject,
        path: JString,
        out: JByteArray,
    ) -> jboolean {
        let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
            let path: String = env
                .get_string(&path)
                .map_err(|e| format!("bad path: {e}"))?
                .into();
            // 这里刻意不用 mmap：文件如果在校验过程中被截断，映射访问会触发 SIGBUS，
            // 那是进程崩溃，Kotlin 侧的 try/catch 兜不住。改成定长缓冲读，
            // 读到的字节数和 fstat 的长度对不上就报错，调用方退回 Kotlin。
            let mut file = std::fs::File::open(&path).map_err(|e| format!("open {path}: {e}"))?;
            let expected = file.metadata().map_err(|e| format!("stat {path}: {e}"))?.len();
            let mut hasher = Sha256State::new();
            let mut buf = vec![0u8; 256 * 1024];
            let mut total: u64 = 0;
            loop {
                let read = std::io::Read::read(&mut file, &mut buf)
                    .map_err(|e| format!("read {path}: {e}"))?;
                if read == 0 {
                    break;
                }
                hasher.update(&buf[..read]);
                total += read as u64;
            }
            if total != expected {
                return Err(format!("{path} changed while hashing: {total} of {expected} bytes"));
            }
            let digest = hasher.finish();
            let bytes: Vec<i8> = digest.iter().map(|b| *b as i8).collect();
            env.set_byte_array_region(&out, 0, &bytes)
                .map_err(|e| format!("write result: {e}"))?;
            Ok(())
        }));

        match outcome {
            Ok(Ok(())) => JNI_TRUE,
            Ok(Err(message)) => {
                let _ = env.throw_new("java/io/IOException", message);
                JNI_FALSE
            }
            Err(_) => {
                let _ = env.throw_new("java/lang/RuntimeException", "native sha256 panicked");
                JNI_FALSE
            }
        }
    }

    /// Fills `out` with 20 bytes of SHA-1 followed by the 8 byte big-endian
    /// MurmurHash2 value. Returns false and throws `java/io/IOException` when
    /// the file cannot be read.
    #[no_mangle]
    pub extern "system" fn Java_com_movtery_zalithlauncher_utils_file_NativeFmHash_compute(
        mut env: JNIEnv,
        _this: JObject,
        path: JString,
        out: JByteArray,
    ) -> jboolean {
        let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
            let path: String = env
                .get_string(&path)
                .map_err(|e| format!("bad path: {e}"))?
                .into();
            // 不用 mmap：模组文件正在被下载或替换时，映射访问会触发 SIGBUS 直接杀掉进程，
            // Kotlin 侧的 try/catch 兜不住。分块读，字节数和 fstat 长度对不上就报错，
            // 调用方退回 Kotlin 实现。
            let (hex, murmur) = fingerprints_streaming(&path)?;
            let digest: [u8; 20] = {
                let mut out = [0u8; 20];
                for (i, slot) in out.iter_mut().enumerate() {
                    *slot = u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).unwrap_or(0);
                }
                out
            };
            let murmur = murmur as u64;

            let mut bytes = [0i8; 28];
            for (i, byte) in digest.iter().enumerate() {
                bytes[i] = *byte as i8;
            }
            bytes[20..28].copy_from_slice(&murmur.to_be_bytes().map(|b| b as i8));
            env.set_byte_array_region(&out, 0, &bytes)
                .map_err(|e| format!("write result: {e}"))?;
            Ok(())
        }));

        match outcome {
            Ok(Ok(())) => JNI_TRUE,
            Ok(Err(message)) => {
                let _ = env.throw_new("java/io/IOException", message);
                JNI_FALSE
            }
            Err(_) => {
                let _ = env.throw_new("java/io/IOException", "native fmhash panicked");
                JNI_FALSE
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Expected values come from the Kotlin reference implementation, which the
    // JVM parity test also checks against this library on every build.
    #[test]
    fn sha1_matches_known_vectors() {
        assert_eq!(
            to_hex(&sha1(b"")),
            "da39a3ee5e6b4b0d3255bfef95601890afd80709"
        );
        assert_eq!(
            to_hex(&sha1(b"abc")),
            "a9993e364706816aba3e25717850c26c9cd0d89d"
        );
        assert_eq!(
            to_hex(&sha1(b"hello world\n")),
            "22596363b3de40b06f981fb85d82312e8c0ed511"
        );
        // 56 bytes: forces the two-block tail path.
        let fifty_six = vec![b'a'; 56];
        assert_eq!(to_hex(&sha1(&fifty_six)), "c2db330f6083854c99d4b5bfb6e8f29f201be699");
    }

    #[test]
    fn curseforge_murmur2_matches_kotlin_vectors() {
        assert_eq!(curseforge_murmur2(b""), 1_540_447_798);
        assert_eq!(curseforge_murmur2(b" \t\n\r  \n\t"), 1_540_447_798);
        assert_eq!(curseforge_murmur2(&[0xFF; 7]), 1_109_629_449);
        assert_eq!(curseforge_murmur2(b"abc"), 1_621_425_345);
        assert_eq!(curseforge_murmur2(b"hello world\n"), 2_824_650_221);
        assert_eq!(curseforge_murmur2(&[0x00, 0x01, 0x02, 0x03]), 3_050_564_819);
    }

    fn to_hex(bytes: &[u8]) -> String {
        let mut out = String::with_capacity(bytes.len() * 2);
        for byte in bytes {
            out.push_str(&format!("{:02x}", byte));
        }
        out
    }
}

#[cfg(test)]
mod streaming_tests {
    use super::*;

    /// 确定性的伪随机数据，混入被过滤的空白字节，覆盖 4 字节分组跨界和 SHA-1 的
    /// 64 字节块尾巴。
    fn corpus(len: usize, seed: u64) -> Vec<u8> {
        let mut state = seed | 1;
        let mut out = Vec::with_capacity(len);
        for _ in 0..len {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            let byte = (state & 0xFF) as u8;
            // 每 7 个字节里塞一个要过滤的空白，让过滤后的长度和文件长度不一致
            out.push(if out.len() % 7 == 3 { b' ' } else { byte });
        }
        out
    }

    fn write_temp(name: &str, bytes: &[u8]) -> (String, std::path::PathBuf) {
        let path = std::env::temp_dir().join(format!("fmhash-{name}-{}.bin", std::process::id()));
        std::fs::write(&path, bytes).expect("write fixture");
        (path.to_string_lossy().to_string(), path)
    }

    /// 分块实现必须和整块实现给出完全一样的指纹，包括过滤、分组尾巴和长度。
    #[test]
    fn streaming_matches_whole_slice() {
        for len in [0usize, 1, 2, 3, 4, 5, 63, 64, 65, 127, 128, 129, 4096, 262_144 + 7] {
            let data = corpus(len, len as u64 + 1);
            let (path, file) = write_temp("parity", &data);

            let expected_sha = sha1(&data);
            let mut expected_hex = String::new();
            for byte in expected_sha {
                expected_hex.push_str(&format!("{:02x}", byte));
            }
            let expected_murmur = curseforge_murmur2(&data);

            let (hex, murmur) = fingerprints_streaming(&path).expect("streaming fingerprints");
            assert_eq!(hex, expected_hex, "SHA-1 differs at {len} bytes");
            assert_eq!(murmur, expected_murmur, "MurmurHash2 differs at {len} bytes");

            std::fs::remove_file(&file).ok();
        }
    }

    /// 确定性夹具：先记下长度，再把文件截短，然后按旧长度去读。要求拒绝，不要求复现崩溃。
    #[test]
    fn refuses_a_file_that_shrank_after_the_length_was_taken() {
        let data = corpus(4096, 99);
        let (path, file) = write_temp("short", &data);
        let expected = std::fs::metadata(&file).expect("stat fixture").len();

        std::fs::OpenOptions::new()
            .write(true)
            .open(&file)
            .expect("reopen fixture")
            .set_len(1024)
            .expect("truncate fixture");

        let outcome = fingerprints_streaming_with_len(&path, expected);
        assert!(outcome.is_err(), "a short read must be refused, got {outcome:?}");

        std::fs::remove_file(&file).ok();
    }
}
