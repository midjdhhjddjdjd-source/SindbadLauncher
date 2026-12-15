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

/// Both fingerprints for one file, read through a single mapping.
pub fn fingerprints_of_file(path: &str) -> std::io::Result<(String, u32)> {
    let file = std::fs::File::open(path)?;
    let map = unsafe { memmap2::Mmap::map(&file)? };
    let digest = sha1(&map);
    let mut hex = String::with_capacity(40);
    for byte in digest {
        hex.push_str(&format!("{:02x}", byte));
    }
    Ok((hex, curseforge_murmur2(&map)))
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
            let file = std::fs::File::open(&path).map_err(|e| format!("open {path}: {e}"))?;
            let map = unsafe { memmap2::Mmap::map(&file) }.map_err(|e| format!("mmap {path}: {e}"))?;

            let digest = sha1(&map);
            let murmur = curseforge_murmur2(&map) as u64;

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
