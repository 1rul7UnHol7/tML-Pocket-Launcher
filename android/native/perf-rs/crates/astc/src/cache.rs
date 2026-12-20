use super::{AstcSpool, CACHE_BUDGET, HEADER_SIZE, SPOOL_BUDGET};
use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime};

// An open file survives unlink and atomic replacement. Cap both descriptors and
// retained bytes since evicted files still occupy space until the last close.
const MAX_OPEN_ORIGINALS: usize = 128;
const MEMORY_BUDGET: usize = 32 * 1024 * 1024;

#[derive(Default)]
pub(super) struct LiveBudget {
    files: usize,
    file_bytes: usize,
    memory_bytes: usize,
}

pub(super) enum Backing {
    Cached(Mutex<File>, u64),
    Spooled(Arc<Mutex<AstcSpool>>, u64),
    Memory(Vec<u8>),
}

pub(super) struct OriginalData {
    pub(super) backing: Backing,
    budget: Arc<Mutex<LiveBudget>>,
    size: usize,
}

impl OriginalData {
    // The caller supplies the compressed bytes on an encode, or the validated
    // file positioned at the compressed stream on a cache hit.
    pub(super) fn retain(
        budget: &Arc<Mutex<LiveBudget>>,
        spool: Option<&Arc<Mutex<AstcSpool>>>,
        mut cached: Option<File>,
        blocks_len: usize,
        size: usize,
        ram_limit: usize,
        zipped: Vec<u8>,
    ) -> Option<Self> {
        let offset = HEADER_SIZE.checked_add(blocks_len)?;
        let wrap = |backing| Self {
            backing,
            budget: Arc::clone(budget),
            size,
        };
        if let Some(file) = cached.take() {
            let mut live = budget.lock().unwrap_or_else(|e| e.into_inner());
            let total = offset.checked_add(size)?;
            if live.files < MAX_OPEN_ORIGINALS && total <= CACHE_BUDGET - live.file_bytes {
                live.files += 1;
                live.file_bytes += total;
                return Some(wrap(Backing::Cached(Mutex::new(file), offset as u64)));
            }
            cached = Some(file);
        }

        // Once the handle limit is reached, stream hits directly to the
        // unlinked session spool instead of allocating the whole compressed file.
        if let Some(shared) = spool {
            let mut spool = shared.lock().unwrap_or_else(|e| e.into_inner());
            let start = if zipped.is_empty() {
                spool.store(cached.as_mut()?, size as u64)
            } else {
                spool.store(zipped.as_slice(), size as u64)
            };
            if let Some(start) = start {
                return Some(wrap(Backing::Spooled(Arc::clone(shared), start)));
            }
        }
        let mut live = budget.lock().unwrap_or_else(|e| e.into_inner());
        if size > ram_limit || size > MEMORY_BUDGET - live.memory_bytes {
            return None;
        }
        live.memory_bytes += size;
        drop(live);
        // Reserve the budget first. Dropping the guard on any I/O or allocation
        // error releases it, including when compacting a fresh compression buffer.
        let mut memory = wrap(Backing::Memory(Vec::new()));
        if let Backing::Memory(bytes) = &mut memory.backing {
            if zipped.capacity() == size && zipped.len() == size {
                *bytes = zipped;
            } else {
                bytes.try_reserve_exact(size).ok()?;
                if zipped.is_empty() {
                    let file = cached.as_mut()?;
                    file.seek(SeekFrom::Start(offset as u64)).ok()?;
                    bytes.resize(size, 0);
                    file.read_exact(bytes).ok()?;
                } else {
                    bytes.extend_from_slice(&zipped);
                }
            }
        }
        Some(memory)
    }

    pub(super) fn bytes<'a>(&'a self, storage: &'a mut Vec<u8>) -> Option<&'a [u8]> {
        if let Backing::Memory(bytes) = &self.backing {
            return Some(bytes);
        }
        storage.try_reserve_exact(self.size).ok()?;
        storage.resize(self.size, 0);
        let mut read = |file: &mut File, offset| {
            file.seek(SeekFrom::Start(offset)).ok()?;
            file.read_exact(storage).ok()
        };
        match &self.backing {
            Backing::Cached(file, offset) => {
                read(&mut file.lock().unwrap_or_else(|e| e.into_inner()), *offset)?;
            }
            Backing::Spooled(spool, offset) => {
                read(
                    &mut spool.lock().unwrap_or_else(|e| e.into_inner()).file,
                    *offset,
                )?;
            }
            Backing::Memory(_) => unreachable!(),
        }
        Some(storage)
    }
}

impl Drop for OriginalData {
    fn drop(&mut self) {
        match &self.backing {
            Backing::Cached(_, offset) => {
                let mut live = self.budget.lock().unwrap_or_else(|e| e.into_inner());
                live.files -= 1;
                live.file_bytes -= *offset as usize + self.size;
            }
            Backing::Spooled(spool, start) => {
                spool
                    .lock()
                    .unwrap_or_else(|e| e.into_inner())
                    .release(*start, self.size as u64);
            }
            Backing::Memory(_) => {
                self.budget
                    .lock()
                    .unwrap_or_else(|e| e.into_inner())
                    .memory_bytes -= self.size;
            }
        }
    }
}

impl AstcSpool {
    fn store(&mut self, bytes: impl Read, len: u64) -> Option<u64> {
        let hole = self
            .free
            .iter()
            .find(|(_, size)| **size >= len)
            .map(|(&a, &b)| (a, b));
        let (start, capacity) = hole.unwrap_or((self.end, len));
        if len > SPOOL_BUDGET - start {
            return None;
        }
        self.file.seek(SeekFrom::Start(start)).ok()?;
        if std::io::copy(&mut bytes.take(len), &mut self.file).ok()? != len {
            return None;
        }
        if hole.is_some() {
            self.free.remove(&start);
            if capacity > len {
                self.free.insert(start + len, capacity - len);
            }
        } else {
            self.end += len;
        }
        Some(start)
    }

    fn release(&mut self, mut start: u64, len: u64) {
        let mut end = start + len;
        if let Some(right) = self.free.remove(&end) {
            end += right;
        }
        if let Some((&left, &size)) = self.free.range(..start).next_back() {
            if left + size == start {
                self.free.remove(&left);
                start = left;
            }
        }
        if end == self.end {
            self.end = start;
        } else {
            self.free.insert(start, end - start);
        }
    }
}

pub(super) fn is_entry(path: &Path) -> bool {
    entry_hash_len(path) == Some(32)
}

pub(super) fn entry_hash_len(path: &Path) -> Option<usize> {
    if path.extension().and_then(|e| e.to_str()) != Some("ta6") {
        return None;
    }
    let (dims, hash) = path.file_stem()?.to_str()?.split_once('-')?;
    let valid = |v: &str| {
        !v.starts_with('0') && v.bytes().all(|b| b.is_ascii_digit()) && v.parse::<i32>().is_ok()
    };
    (hash.bytes().all(|b| b.is_ascii_hexdigit())
        && dims
            .split_once('x')
            .is_some_and(|(w, h)| valid(w) && valid(h)))
    .then_some(hash.len())
}

pub(super) fn open(path: &Path) -> std::io::Result<File> {
    // Windows requires attribute write access to update the hit timestamp.
    #[cfg(windows)]
    if let Ok(file) = File::options().read(true).write(true).open(path) {
        return Ok(file);
    }
    File::open(path)
}

pub(super) fn touch(file: &File, metadata: &fs::Metadata) {
    // Avoid a metadata write on every hit during a load or mod reload.
    if metadata
        .modified()
        .ok()
        .and_then(|m| m.elapsed().ok())
        .is_some_and(|age| age >= Duration::from_secs(60))
    {
        let _ = file.set_modified(SystemTime::now());
    }
}

// Reconcile external deletions and reclaim in batches only under pressure.
// Serialize with the other writers using the encoder lock.
pub(super) fn make_room(path: &Path, total: usize, tracked: u64) -> Option<u64> {
    reserve(path, total, tracked, CACHE_BUDGET as u64)
}

fn reserve(path: &Path, total: usize, tracked: u64, budget: u64) -> Option<u64> {
    let limit = budget.checked_sub(total as u64)?;
    let replaced = fs::symlink_metadata(path)
        .ok()
        .filter(|m| m.is_file())
        .map_or(0, |m| m.len());
    let others = tracked.saturating_sub(replaced);
    if others <= limit {
        return Some(others);
    }

    let mut files = Vec::new();
    let mut used = 0u64;
    for entry in fs::read_dir(path.parent()?).ok()? {
        let entry = entry.ok()?;
        let candidate = entry.path();
        if candidate == path || !is_entry(&candidate) {
            continue;
        }
        let Ok(metadata) = entry.metadata() else {
            continue;
        };
        if metadata.is_file() {
            used = used.saturating_add(metadata.len());
            files.push((
                metadata.modified().unwrap_or(SystemTime::UNIX_EPOCH),
                candidate,
                metadata.len(),
            ));
        }
    }
    if used > limit {
        files.sort_unstable();
        let target = limit.saturating_sub(budget / 32);
        for (_, victim, size) in files {
            if fs::remove_file(victim).is_ok() {
                used -= size;
                if used <= target {
                    break;
                }
            }
        }
    }
    (used <= limit).then_some(used)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{load_blocks, save_blocks, EncoderInner, TmlAstcOriginal, TmlAstc_Read};
    use std::ptr;

    fn scratch(test: &str) -> std::path::PathBuf {
        let path = std::env::temp_dir().join(format!("tml-astc-{test}-{}", std::process::id()));
        fs::create_dir(&path).unwrap();
        path
    }

    #[test]
    fn reject_bad_lengths_before_reading_the_payload() {
        let dir = scratch("headers");
        let path = dir.join("texture.ta6");
        let mut inner = EncoderInner {
            context: ptr::null_mut(),
            multi_context: ptr::null_mut(),
            cache_bytes: 0,
        };
        let mut blocks = [0; 16];
        let hash = [1, 2];
        save_blocks(&mut inner, &path, hash, &[5; 16], &[6; 64]).unwrap();
        assert_eq!(load_blocks(&path, hash, &mut blocks, 64).unwrap().0, 64);
        let valid = fs::read(&path).unwrap();
        for (declared, actual) in [(0, 0), (u32::MAX, 64), (64, 63), (64, 65), (512, 512)] {
            let mut data = valid.clone();
            data[24..28].copy_from_slice(&declared.to_ne_bytes());
            data.resize(HEADER_SIZE + blocks.len() + actual, 0);
            fs::write(&path, data).unwrap();
            blocks.fill(0);
            assert!(load_blocks(&path, hash, &mut blocks, 64).is_none());
            assert_eq!(blocks, [0; 16]);
        }
        fs::write(&path, &valid[..HEADER_SIZE - 1]).unwrap();
        assert!(load_blocks(&path, hash, &mut blocks, 64).is_none());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn short_successful_decompression_is_not_a_full_image() {
        let budget = Arc::default();
        // The desktop stub copies its input and reports the copied byte count.
        let data = OriginalData::retain(&budget, None, None, 0, 4, 16, vec![1; 4]).unwrap();
        let original = TmlAstcOriginal {
            width: 2,
            height: 2,
            data,
        };
        let mut dst = [0u8; 16];
        assert_eq!(
            unsafe { TmlAstc_Read(&original, 0, 0, 2, 2, dst.as_mut_ptr().cast(), dst.len()) },
            0
        );
    }

    #[test]
    fn exhausted_file_budget_spools_or_uses_bounded_memory() {
        let dir = scratch("fallback");
        let budget = Arc::new(Mutex::new(LiveBudget {
            files: MAX_OPEN_ORIGINALS,
            ..Default::default()
        }));
        let path = dir.join("cached");
        fs::write(&path, [7; 16]).unwrap();
        let spool = Arc::new(Mutex::new(AstcSpool {
            file: File::options()
                .read(true)
                .write(true)
                .create_new(true)
                .open(dir.join("spool"))
                .unwrap(),
            end: 0,
            free: Default::default(),
        }));
        let keep = || {
            OriginalData::retain(
                &budget,
                Some(&spool),
                Some(File::open(&path).unwrap()),
                0,
                16,
                0,
                Vec::new(),
            )
            .unwrap()
        };
        let a = keep();
        let b = keep();
        let c = keep();
        drop(b);
        let d = keep();
        assert_eq!(spool.lock().unwrap().end, 48);
        drop(a);
        drop(d);
        fs::remove_file(&path).unwrap();
        assert_eq!(c.bytes(&mut Vec::new()).unwrap(), &[7; 16]);
        drop(c);
        assert_eq!(spool.lock().unwrap().end, 0);
        drop(spool);

        let mem = OriginalData::retain(&budget, None, None, 0, 16, 16, vec![7; 16]).unwrap();
        assert_eq!(budget.lock().unwrap().memory_bytes, 16);
        assert_eq!(mem.bytes(&mut Vec::new()).unwrap(), &[7; 16]);
        drop(mem);
        assert_eq!(budget.lock().unwrap().memory_bytes, 0);
        assert!(OriginalData::retain(&budget, None, None, 0, 16, 15, vec![7; 16]).is_none());
        budget.lock().unwrap().memory_bytes = MEMORY_BUDGET;
        assert!(OriginalData::retain(&budget, None, None, 0, 16, 16, vec![7; 16]).is_none());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn pressure_keeps_recent_hits_and_recounts_deleted_files() {
        let dir = scratch("pressure");
        let path = |n| dir.join(format!("64x64-{n:032x}.ta6"));
        for i in 1..=3 {
            let f = File::create(path(i)).unwrap();
            f.set_len(32).unwrap();
            f.set_modified(SystemTime::UNIX_EPOCH + Duration::from_secs(100000 + i))
                .unwrap();
        }
        let keep = open(&path(1)).unwrap();
        touch(&keep, &keep.metadata().unwrap());
        drop(keep);
        let unrelated = dir.join("unrelated.ta6");
        fs::write(&unrelated, [9; 80]).unwrap();
        assert_eq!(reserve(&path(4), 24, 96, 96), Some(64));
        assert!(path(1).exists() && !path(2).exists() && path(3).exists() && unrelated.exists());
        fs::remove_file(path(3)).unwrap();
        assert_eq!(reserve(&path(4), 50, 64, 96), Some(32));
        assert!(path(1).exists());
        assert_eq!(reserve(&path(1), 48, 32, 96), Some(0));
        assert_eq!(reserve(&path(4), 97, 32, 96), None);
        fs::remove_dir_all(dir).unwrap();
    }
}
