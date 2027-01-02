//! Streaming native OGG/Vorbis decoder FFI (`tml_vorbis_*`) exported from `libmain.so`.
//!
//! Replaces pure-C# `NVorbis.VorbisReader` decoding in `Terraria.Audio.OGGAudioTrack`
//! and `AsyncAudioDecodePatch` with a zero-GC streaming `libvorbisfile` backend driven
//! by C# `Stream` callbacks (`[UnmanagedCallersOnly]`).
//!
//! Rust owns the decoder handle lifecycle, `LOOPSTART` / `LOOPEND` Vorbis comment
//! parsing, sample-accurate loop wrapping, `OV_HOLE` recovery, and bounded EOF safety,
//! while a tiny C shim (`vorbis_shim.c`) bridges the ABI-dependent `OggVorbis_File`
//! struct from `vorbis/vorbisfile.h`.

use core::ffi::c_void;

pub const VORBIS_DECODER_ABI_VERSION: u32 = 1;
const OV_HOLE: i32 = -3;
const MAX_HOLE_RETRIES: u32 = 8;
const MAX_LOOP_WRAPS_PER_CHUNK: u32 = 4;

pub type StreamReadCb = extern "C" fn(userdata: usize, dst: *mut u8, max_bytes: usize) -> usize;
pub type StreamSeekCb = extern "C" fn(userdata: usize, offset: i64, whence: i32) -> i32;
pub type StreamTellCb = extern "C" fn(userdata: usize) -> i64;

#[repr(C)]
#[derive(Copy, Clone, Debug, Default, PartialEq, Eq)]
pub struct VorbisStreamInfo {
    pub sample_rate: i32,
    pub channels: i32,
    pub loop_start: i32,
    pub loop_end: i32,
}

#[cfg(all(target_os = "android", not(test)))]
extern "C" {
    fn tml_vf_is_available() -> i32;
    fn tml_vf_open(
        userdata: usize,
        read_cb: StreamReadCb,
        seek_cb: StreamSeekCb,
        tell_cb: StreamTellCb,
        out_sample_rate: *mut i32,
        out_channels: *mut i32,
    ) -> *mut c_void;
    fn tml_vf_comment_count(vf: *mut c_void) -> i32;
    fn tml_vf_comment_at(vf: *mut c_void, index: i32, out_len: *mut i32) -> *const u8;
    fn tml_vf_read_pcm16(vf: *mut c_void, dst: *mut u8, max_bytes: i32) -> i32;
    fn tml_vf_pcm_tell(vf: *mut c_void) -> i64;
    fn tml_vf_pcm_seek(vf: *mut c_void, sample_pos: i64) -> i32;
    fn tml_vf_close(vf: *mut c_void);
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_is_available() -> i32 {
    0
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_open(
    _userdata: usize,
    _read_cb: StreamReadCb,
    _seek_cb: StreamSeekCb,
    _tell_cb: StreamTellCb,
    _out_sample_rate: *mut i32,
    _out_channels: *mut i32,
) -> *mut c_void {
    core::ptr::null_mut()
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_comment_count(_vf: *mut c_void) -> i32 {
    0
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_comment_at(_vf: *mut c_void, _index: i32, _out_len: *mut i32) -> *const u8 {
    core::ptr::null()
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_read_pcm16(_vf: *mut c_void, _dst: *mut u8, _max_bytes: i32) -> i32 {
    -1
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_pcm_tell(_vf: *mut c_void) -> i64 {
    -1
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_pcm_seek(_vf: *mut c_void, _sample_pos: i64) -> i32 {
    -1
}

#[cfg(any(not(target_os = "android"), test))]
#[allow(dead_code)]
unsafe fn tml_vf_close(_vf: *mut c_void) {}

/// Abstract low-level Vorbis reader trait so the streaming loop, loop-point clamping,
/// and `OV_HOLE` recovery logic are 100% unit-testable without host `libvorbisfile`.
trait VorbisBackend {
    fn read_pcm16(&mut self, dst: &mut [u8]) -> i32;
    fn pcm_tell(&self) -> i64;
    fn pcm_seek(&mut self, sample_pos: i64) -> i32;
}

struct NativeVorbisBackend {
    vf: *mut c_void,
}

impl VorbisBackend for NativeVorbisBackend {
    #[inline]
    fn read_pcm16(&mut self, dst: &mut [u8]) -> i32 {
        let len = dst.len().min(i32::MAX as usize) as i32;
        if len <= 0 {
            return 0;
        }
        unsafe { tml_vf_read_pcm16(self.vf, dst.as_mut_ptr(), len) }
    }

    #[inline]
    fn pcm_tell(&self) -> i64 {
        unsafe { tml_vf_pcm_tell(self.vf) }
    }

    #[inline]
    fn pcm_seek(&mut self, sample_pos: i64) -> i32 {
        unsafe { tml_vf_pcm_seek(self.vf, sample_pos) }
    }
}

impl Drop for NativeVorbisBackend {
    fn drop(&mut self) {
        if !self.vf.is_null() {
            unsafe { tml_vf_close(self.vf) };
            self.vf = core::ptr::null_mut();
        }
    }
}

struct VorbisTrackState {
    backend: NativeVorbisBackend,
    frame_bytes: usize,
    loop_start: i64,
    loop_end: i64,
}

/// Parses Vorbis `LOOPSTART=<int>` and `LOOPEND=<int>` tags using the exact
/// first-valid-value semantics of `Terraria.Audio.OGGAudioTrack.FindLoops()`.
pub(crate) fn parse_loop_tags<'a, I>(comments: I) -> (i32, i32)
where
    I: IntoIterator<Item = &'a [u8]>,
{
    let mut loop_start: Option<i32> = None;
    let mut loop_end: Option<i32> = None;

    for raw in comments {
        let Some(eq_pos) = raw.iter().position(|&b| b == b'=') else {
            continue;
        };
        let key = &raw[..eq_pos];
        let val = &raw[eq_pos + 1..];

        if loop_start.is_none() && key.eq_ignore_ascii_case(b"LOOPSTART") {
            if let Some(parsed) = parse_ascii_i32(val) {
                loop_start = Some(parsed);
            }
        } else if loop_end.is_none() && key.eq_ignore_ascii_case(b"LOOPEND") {
            if let Some(parsed) = parse_ascii_i32(val) {
                loop_end = Some(parsed);
            }
        }
        if loop_start.is_some() && loop_end.is_some() {
            break;
        }
    }

    (loop_start.unwrap_or(0), loop_end.unwrap_or(0))
}

fn parse_ascii_i32(bytes: &[u8]) -> Option<i32> {
    let s = core::str::from_utf8(bytes).ok()?.trim();
    s.parse::<i32>().ok()
}

/// Fills `dst` with signed 16-bit little-endian interleaved PCM, honoring sample-accurate
/// `loop_start` / `loop_end` wrap points and recovering from `OV_HOLE` gaps.
fn fill_pcm16_chunk<B: VorbisBackend>(
    backend: &mut B,
    frame_bytes: usize,
    loop_start: i64,
    loop_end: i64,
    dst: &mut [u8],
) -> i32 {
    if frame_bytes == 0 || dst.is_empty() {
        return 0;
    }

    let total_len = dst.len();
    let mut written = 0usize;
    let mut hole_retries = 0u32;
    let mut wraps = 0u32;
    let target_loop_start = loop_start.max(0);

    while written < total_len {
        let mut to_read = total_len - written;

        if loop_end > 0 {
            let cur_pcm = backend.pcm_tell();
            if cur_pcm >= loop_end {
                if wraps >= MAX_LOOP_WRAPS_PER_CHUNK {
                    dst[written..].fill(0);
                    return total_len as i32;
                }
                wraps += 1;
                if backend.pcm_seek(target_loop_start) != 0 {
                    dst[written..].fill(0);
                    return -1;
                }
                continue;
            }
            if cur_pcm >= 0 {
                let remaining_frames = (loop_end - cur_pcm) as u64;
                let max_before_loop = remaining_frames.saturating_mul(frame_bytes as u64);
                if max_before_loop < (to_read as u64) {
                    to_read = (max_before_loop as usize).max(frame_bytes);
                    if to_read > total_len - written {
                        to_read = total_len - written;
                    }
                }
            }
        }

        let n = backend.read_pcm16(&mut dst[written..written + to_read]);
        if n > 0 {
            written += n as usize;
            hole_retries = 0;
            continue;
        }

        if n == OV_HOLE && hole_retries < MAX_HOLE_RETRIES {
            hole_retries += 1;
            continue;
        }

        if n == 0 {
            // Reached end of Ogg bitstream: wrap back to loop_start (0 if untagged).
            if wraps >= MAX_LOOP_WRAPS_PER_CHUNK {
                dst[written..].fill(0);
                return total_len as i32;
            }
            wraps += 1;
            if backend.pcm_seek(target_loop_start) != 0 {
                dst[written..].fill(0);
                return -1;
            }
            continue;
        }

        // Unrecoverable decoder or I/O error.
        dst[written..].fill(0);
        return -1;
    }

    written as i32
}

/// Reports native streaming Vorbis ABI version (`1` when `libvorbisfile` is linked, `0` otherwise).
#[no_mangle]
pub extern "C" fn tml_vorbis_abi_version() -> u32 {
    if unsafe { tml_vf_is_available() } != 0 {
        VORBIS_DECODER_ABI_VERSION
    } else {
        0
    }
}

/// Opens a streaming Ogg Vorbis decoder backed by caller-provided read/seek/tell callbacks.
/// Populates `out_info` (`sample_rate`, `channels`, `loop_start`, `loop_end`) and returns an
/// opaque heap handle, or null on unsupported format / decode failure.
#[no_mangle]
pub unsafe extern "C" fn tml_vorbis_open(
    userdata: usize,
    read_cb: Option<StreamReadCb>,
    seek_cb: Option<StreamSeekCb>,
    tell_cb: Option<StreamTellCb>,
    out_info: *mut VorbisStreamInfo,
) -> *mut c_void {
    let (Some(read_cb), Some(seek_cb), Some(tell_cb)) = (read_cb, seek_cb, tell_cb) else {
        return core::ptr::null_mut();
    };
    if out_info.is_null() || tml_vf_is_available() == 0 {
        return core::ptr::null_mut();
    }

    let mut sample_rate = 0i32;
    let mut channels = 0i32;
    let vf = tml_vf_open(
        userdata,
        read_cb,
        seek_cb,
        tell_cb,
        &mut sample_rate,
        &mut channels,
    );
    if vf.is_null() {
        return core::ptr::null_mut();
    }

    // FNA DynamicSoundEffectInstance only accepts Mono (1) or Stereo (2).
    if sample_rate <= 0 || (channels != 1 && channels != 2) {
        tml_vf_close(vf);
        return core::ptr::null_mut();
    }

    let comment_count = tml_vf_comment_count(vf).max(0);
    let mut loop_start = 0i32;
    let mut loop_end = 0i32;
    if comment_count > 0 {
        let mut raw_comments = Vec::with_capacity((comment_count as usize).min(64));
        for i in 0..comment_count {
            let mut clen = 0i32;
            let cptr = tml_vf_comment_at(vf, i, &mut clen);
            if !cptr.is_null() && clen > 0 {
                raw_comments.push(core::slice::from_raw_parts(cptr, clen as usize));
            }
        }
        let (ls, le) = parse_loop_tags(raw_comments);
        loop_start = ls;
        loop_end = le;
    }

    *out_info = VorbisStreamInfo {
        sample_rate,
        channels,
        loop_start,
        loop_end,
    };

    let state = Box::new(VorbisTrackState {
        backend: NativeVorbisBackend { vf },
        frame_bytes: (channels as usize) * 2,
        loop_start: loop_start as i64,
        loop_end: loop_end as i64,
    });
    Box::into_raw(state) as *mut c_void
}

/// Decodes exactly `byte_len` bytes of signed 16-bit little-endian interleaved PCM into `dst`,
/// wrapping seamlessly at `LOOPEND` / EOF back to `LOOPSTART`.
/// Returns `byte_len` on success, or `-1` on invalid arguments / fatal decode error.
#[no_mangle]
pub unsafe extern "C" fn tml_vorbis_read_pcm16(
    handle: *mut c_void,
    dst: *mut u8,
    byte_len: i32,
) -> i32 {
    if handle.is_null() || dst.is_null() || byte_len <= 0 {
        return -1;
    }
    let state = &mut *(handle as *mut VorbisTrackState);
    let buf = core::slice::from_raw_parts_mut(dst, byte_len as usize);
    fill_pcm16_chunk(
        &mut state.backend,
        state.frame_bytes,
        state.loop_start,
        state.loop_end,
        buf,
    )
}

/// Seeks the decoder to `sample_pos` (PCM frames per channel; `0` for `OGGAudioTrack.Reuse()`).
/// Returns `0` on success, `-1` on failure.
#[no_mangle]
pub unsafe extern "C" fn tml_vorbis_seek_pcm(handle: *mut c_void, sample_pos: i64) -> i32 {
    if handle.is_null() || sample_pos < 0 {
        return -1;
    }
    let state = &mut *(handle as *mut VorbisTrackState);
    if state.backend.pcm_seek(sample_pos) == 0 {
        0
    } else {
        -1
    }
}

/// Closes and frees a decoder handle opened by `tml_vorbis_open`. Safe to call with null.
#[no_mangle]
pub unsafe extern "C" fn tml_vorbis_close(handle: *mut c_void) {
    if !handle.is_null() {
        drop(Box::from_raw(handle as *mut VorbisTrackState));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct MockVorbis {
        frames: Vec<[u8; 4]>, // stereo 16-bit PCM frames (4 bytes each)
        pos: usize,
        inject_hole_once: bool,
        seek_calls: Vec<i64>,
    }

    impl VorbisBackend for MockVorbis {
        fn read_pcm16(&mut self, dst: &mut [u8]) -> i32 {
            if self.inject_hole_once {
                self.inject_hole_once = false;
                return OV_HOLE;
            }
            if self.pos >= self.frames.len() {
                return 0;
            }
            let max_frames = dst.len() / 4;
            let avail = self.frames.len() - self.pos;
            let take = max_frames.min(avail).min(2); // simulate short vorbis packet reads
            for i in 0..take {
                dst[i * 4..(i + 1) * 4].copy_from_slice(&self.frames[self.pos + i]);
            }
            self.pos += take;
            (take * 4) as i32
        }

        fn pcm_tell(&self) -> i64 {
            self.pos as i64
        }

        fn pcm_seek(&mut self, sample_pos: i64) -> i32 {
            self.seek_calls.push(sample_pos);
            let p = sample_pos.max(0) as usize;
            if p <= self.frames.len() {
                self.pos = p;
                0
            } else {
                -1
            }
        }
    }

    #[test]
    fn parse_loop_tags_is_case_insensitive_and_ignores_invalid_values() {
        let comments: [&[u8]; 5] = [
            b"ARTIST=DM DOKURO",
            b"loopstart=12345",
            b"LOOPEND=not_a_number",
            b"LoopEnd= 98765 ",
            b"LOOPSTART=99999", // first valid value wins
        ];
        assert_eq!(parse_loop_tags(comments), (12345, 98765));
    }

    #[test]
    fn fill_pcm16_wraps_at_loop_end_and_recovers_from_ov_hole() {
        let frames: Vec<[u8; 4]> = (0u8..10).map(|i| [i, i + 10, i + 20, i + 30]).collect();
        let mut mock = MockVorbis {
            frames,
            pos: 0,
            inject_hole_once: true,
            seek_calls: Vec::new(),
        };

        // Stereo (4 bytes/frame), loop_start=2, loop_end=6, request 8 frames (32 bytes):
        // Expect frames: 0, 1, 2, 3, 4, 5, then wrap to 2 -> 2, 3!
        let mut out = [0xAAu8; 32];
        let n = fill_pcm16_chunk(&mut mock, 4, 2, 6, &mut out);
        assert_eq!(n, 32);
        assert_eq!(mock.seek_calls, vec![2]);
        let expected_ids: [u8; 8] = [0, 1, 2, 3, 4, 5, 2, 3];
        for (i, &id) in expected_ids.iter().enumerate() {
            assert_eq!(&out[i * 4..(i + 1) * 4], &[id, id + 10, id + 20, id + 30]);
        }
    }

    #[test]
    fn fill_pcm16_wraps_on_eof_to_zero_when_untagged() {
        let frames: Vec<[u8; 4]> = (0u8..3).map(|i| [i, 0, 0, 0]).collect();
        let mut mock = MockVorbis {
            frames,
            pos: 0,
            inject_hole_once: false,
            seek_calls: Vec::new(),
        };
        let mut out = [0u8; 20]; // 5 frames -> 0, 1, 2, 0, 1
        let n = fill_pcm16_chunk(&mut mock, 4, 0, 0, &mut out);
        assert_eq!(n, 20);
        assert_eq!(mock.seek_calls, vec![0]);
        let got: Vec<u8> = (0..5).map(|i| out[i * 4]).collect();
        assert_eq!(got, vec![0, 1, 2, 0, 1]);
    }

    #[test]
    fn fill_pcm16_zero_fills_empty_stream_without_infinite_loop() {
        let mut mock = MockVorbis {
            frames: Vec::new(),
            pos: 0,
            inject_hole_once: false,
            seek_calls: Vec::new(),
        };
        let mut out = [0xFFu8; 16];
        let n = fill_pcm16_chunk(&mut mock, 4, 0, 0, &mut out);
        assert_eq!(n, 16);
        assert_eq!(out, [0u8; 16]);
    }
}
