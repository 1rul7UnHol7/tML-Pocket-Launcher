#include "astc_texture.h"

#include <astcenc.h>
#include <zlib.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <filesystem>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <thread>
#include <unistd.h>
#ifdef __ANDROID__
#include <dlfcn.h>
#include <pthread.h>
#include <sys/resource.h>
#endif
#include <vector>

struct TmlAstcSpool
{
    std::mutex mutex;
    FILE *file;
    long end = 0;

    explicit TmlAstcSpool(FILE *file) : file(file) {}
    ~TmlAstcSpool() { std::fclose(file); }
};

struct TmlAstcJob
{
    astcenc_context *context = nullptr;
    astcenc_image *image = nullptr;
    const astcenc_swizzle *swizzle = nullptr;
    uint8_t *blocks = nullptr;
    size_t blockSize = 0;
    astcenc_error result = ASTCENC_SUCCESS;
};

struct TmlAstcWriteJob
{
    std::string path;
    uint64_t contentHash[2] = { 0, 0 };
    std::unique_ptr<uint8_t[]> blocks;
    size_t blockSize = 0;
    uint8_t *zipped = nullptr;
    uLong compressedSize = 0;
    std::unique_ptr<uint8_t[]> rawRgba;
    size_t rawRgbaSize = 0;
    size_t reservedBytes = 0;
    int blockDim = 6;

    TmlAstcWriteJob() = default;
    TmlAstcWriteJob(const TmlAstcWriteJob &) = delete;
    TmlAstcWriteJob &operator=(const TmlAstcWriteJob &) = delete;
    TmlAstcWriteJob(TmlAstcWriteJob &&other) noexcept
        : path(std::move(other.path)),
          contentHash{ other.contentHash[0], other.contentHash[1] },
          blocks(std::move(other.blocks)),
          blockSize(other.blockSize),
          zipped(other.zipped),
          compressedSize(other.compressedSize),
          rawRgba(std::move(other.rawRgba)),
          rawRgbaSize(other.rawRgbaSize),
          reservedBytes(other.reservedBytes),
          blockDim(other.blockDim)
    {
        other.zipped = nullptr;
        other.blockSize = 0;
        other.compressedSize = 0;
        other.rawRgbaSize = 0;
        other.reservedBytes = 0;
    }
    TmlAstcWriteJob &operator=(TmlAstcWriteJob &&other) noexcept
    {
        if (this != &other)
        {
            std::free(zipped);
            path = std::move(other.path);
            contentHash[0] = other.contentHash[0];
            contentHash[1] = other.contentHash[1];
            blocks = std::move(other.blocks);
            blockSize = other.blockSize;
            zipped = other.zipped;
            compressedSize = other.compressedSize;
            rawRgba = std::move(other.rawRgba);
            rawRgbaSize = other.rawRgbaSize;
            reservedBytes = other.reservedBytes;
            blockDim = other.blockDim;
            other.zipped = nullptr;
            other.blockSize = 0;
            other.compressedSize = 0;
            other.rawRgbaSize = 0;
            other.reservedBytes = 0;
        }
        return *this;
    }
    ~TmlAstcWriteJob() { std::free(zipped); }
};

struct TmlAstcWriteQueue
{
    std::mutex mutex;
    std::condition_variable cv;
    std::condition_variable drainedCv;
    std::deque<TmlAstcWriteJob> jobs;
    size_t queuedBytes = 0;
    size_t activeWrites = 0;
    bool shutdown = false;

    void waitUntilDrained()
    {
        std::unique_lock<std::mutex> lk(mutex);
        drainedCv.wait(lk, [&]() { return jobs.empty() && activeWrites == 0; });
    }
};

struct TmlAstcBlockContexts
{
    astcenc_context *single = nullptr;
    astcenc_context *multi = nullptr;
};

struct TmlAstcEncoder
{
    std::mutex mutex;
    astcenc_context *context = nullptr;
    astcenc_context *multiContext = nullptr;
    TmlAstcBlockContexts blockContexts[3]; // 0=4x4, 1=6x6, 2=8x8
    unsigned int multiThreads = 1;
    std::mutex poolMutex;
    std::condition_variable poolCv;
    std::condition_variable doneCv;
    std::vector<std::thread> workers;
    TmlAstcJob activeJob;
    uint64_t jobGeneration = 0;
    unsigned int remainingWorkers = 0;
    bool shutdownPool = false;
    bool adaptiveEnabled = true;
    char directory[1024];
    size_t cacheBytes = 0;
    std::shared_ptr<TmlAstcSpool> spool;
    std::shared_ptr<TmlAstcWriteQueue> writeQueue;
    std::thread writeWorker;
};

struct TmlAstcOriginal
{
    int width;
    int height;
    uLong compressedSize;
    uint8_t *zipped;
    std::shared_ptr<TmlAstcSpool> spool;
    std::weak_ptr<TmlAstcWriteQueue> writeQueue;
    std::string cachePath;
    long offset = 0;
    long cacheOffset = 0;
    uint64_t contentHash[2] = { 0, 0 };
    int blockDim = 6;
};

namespace
{
constexpr int kBlock = 6;
constexpr size_t kMultiThreadPixelThreshold = 16384; // >= 128x128 benefits from parallel ASTC encoding
constexpr size_t kCacheBudget = 768 * 1024 * 1024;
constexpr size_t kMaxPendingWriteBytes = 32 * 1024 * 1024;
constexpr long kSpoolBudget = 384 * 1024 * 1024;
constexpr std::array<char, 4> kMagic = { 'T', 'A', '6', '2' };
constexpr size_t kHeaderSize = kMagic.size() + sizeof(uint64_t) * 2 + sizeof(uint32_t) * 2;

inline std::array<char, 4> magicForBlockDim(int blockDim)
{
    if (blockDim == 4) return { 'T', 'A', '4', '2' };
    if (blockDim == 8) return { 'T', 'A', '8', '2' };
    return kMagic;
}

inline const char *extForBlockDim(int blockDim)
{
    if (blockDim == 4) return "ta4";
    if (blockDim == 8) return "ta8";
    return "ta6";
}

inline int slotForBlockDim(int blockDim)
{
    if (blockDim == 4) return 0;
    if (blockDim == 8) return 2;
    return 1;
}

inline int chooseAdaptiveBlockDim(int width, int height, uint32_t allowedMask, bool adaptiveEnabled)
{
    if (allowedMask == 0) return 0;
    if (!adaptiveEnabled)
    {
        if (allowedMask & TML_ASTC_BLOCK_6x6) return 6;
        if (allowedMask & TML_ASTC_BLOCK_4x4) return 4;
        if (allowedMask & TML_ASTC_BLOCK_8x8) return 8;
        return 0;
    }

    const size_t pixels = static_cast<size_t>(width) * static_cast<size_t>(height);
    const int maxDim = std::max(width, height);

    // Crisp pixel-art sprites & UI: 4x4 (8 bpp, 4x VRAM & texture-cache reduction, virtually lossless).
    if ((allowedMask & TML_ASTC_BLOCK_4x4) && (pixels <= 16384u || maxDim <= 128))
        return 4;

    // Large backdrops/parallax/sky sheets: 8x8 (2 bpp, 16x VRAM reduction).
    if ((allowedMask & TML_ASTC_BLOCK_8x8) && pixels >= 524288u && maxDim >= 1024)
        return 8;

    // Medium sprite sheets, tilesets, bosses & effects: 6x6 (3.56 bpp, 9x VRAM reduction).
    if (allowedMask & TML_ASTC_BLOCK_6x6)
        return 6;
    if (allowedMask & TML_ASTC_BLOCK_4x4)
        return 4;
    if (allowedMask & TML_ASTC_BLOCK_8x8)
        return 8;
    return 0;
}

bool ensureBlockContexts(TmlAstcEncoder &encoder, int blockDim, astcenc_context **singleOut, astcenc_context **multiOut)
{
    const int slot = slotForBlockDim(blockDim);
    auto &entry = encoder.blockContexts[slot];
    if (!entry.single)
    {
        astcenc_config cfg;
        if (astcenc_config_init(ASTCENC_PRF_LDR, blockDim, blockDim, 1, ASTCENC_PRE_FASTEST, 0, &cfg) != ASTCENC_SUCCESS)
            return false;
        if (astcenc_context_alloc(&cfg, 1, &entry.single, nullptr) != ASTCENC_SUCCESS)
        {
            entry.single = nullptr;
            return false;
        }
        if (encoder.multiThreads >= 2u && !encoder.workers.empty())
        {
            if (astcenc_context_alloc(&cfg, encoder.multiThreads, &entry.multi, nullptr) != ASTCENC_SUCCESS)
            {
                entry.multi = nullptr;
            }
        }
    }
    *singleOut = entry.single;
    *multiOut = entry.multi;
    return entry.single != nullptr;
}

inline uint64_t mix64(uint64_t x)
{
    x ^= x >> 30;
    x *= 0xbf58476d1ce4e5b9ULL;
    x ^= x >> 27;
    x *= 0x94d049bb133111ebULL;
    return x ^ (x >> 31);
}

void computeContentHash(const uint8_t *data, size_t size, int width, int height, uint64_t out[2])
{
    uint64_t h1 = 0x9e3779b97f4a7c15ULL ^ (static_cast<uint64_t>(width) << 32) ^ static_cast<uint64_t>(height);
    uint64_t h2 = 0xc2b2ae3d27d4eb4fULL ^ static_cast<uint64_t>(size);
    size_t i = 0;
    for (; i + 16 <= size; i += 16)
    {
        uint64_t a, b;
        std::memcpy(&a, data + i, 8);
        std::memcpy(&b, data + i + 8, 8);
        h1 = mix64(h1 ^ a) + (b * 0x9e3779b185ebca87ULL);
        h2 = mix64(h2 ^ b) + (a * 0xc2b2ae3d27d4eb4fULL);
    }
    for (; i + 8 <= size; i += 8)
    {
        uint64_t a;
        std::memcpy(&a, data + i, 8);
        h1 = mix64(h1 ^ a);
        h2 = mix64(h2 + a);
    }
    if (i < size)
    {
        uint64_t tail = 0;
        std::memcpy(&tail, data + i, size - i);
        h1 = mix64(h1 ^ tail);
        h2 = mix64(h2 ^ (tail * 0x94d049bb133111ebULL));
    }
    out[0] = mix64(h1 ^ static_cast<uint64_t>(size));
    out[1] = mix64(h2 ^ (h1 >> 17));
}

bool isFullHashCacheStem(const std::string &stem)
{
    const auto dash = stem.rfind('-');
    return dash != std::string::npos && (stem.size() - dash - 1) == 32;
}

bool appendToSpool(TmlAstcEncoder &encoder, TmlAstcOriginal &original,
    const uint8_t *zipped, uLong compressedSize)
{
    if (!encoder.spool || !zipped || compressedSize == 0) return false;
    auto &spool = *encoder.spool;
    std::lock_guard<std::mutex> spoolLock(spool.mutex);
    if (spool.end >= kSpoolBudget || compressedSize > static_cast<uLong>(kSpoolBudget - spool.end))
        return false;
    std::clearerr(spool.file);
    if (std::fseek(spool.file, spool.end, SEEK_SET) == 0 &&
        std::fwrite(zipped, 1, compressedSize, spool.file) == compressedSize)
    {
        original.spool = encoder.spool;
        original.offset = spool.end;
        spool.end += static_cast<long>(compressedSize);
        return true;
    }
    return false;
}

bool loadBlocks(const char *path, int blockDim, const uint64_t expectedHash[2], uint8_t *blocks, size_t blockSize,
    uLong *compressedSizeOut, std::unique_ptr<uint8_t[]> *zippedOut)
{
    FILE *file = std::fopen(path, "rb");
    if (!file) return false;

    const std::array<char, 4> expectedMagic = magicForBlockDim(blockDim);
    std::array<char, 4> magic;
    uint64_t storedHash[2];
    uint32_t checksum = 0;
    uint32_t storedCompressedSize = 0;
    bool valid = std::fread(magic.data(), 1, magic.size(), file) == magic.size() && magic == expectedMagic &&
        std::fread(storedHash, sizeof(uint64_t), 2, file) == 2 &&
        storedHash[0] == expectedHash[0] && storedHash[1] == expectedHash[1] &&
        std::fread(&checksum, sizeof(checksum), 1, file) == 1 &&
        std::fread(&storedCompressedSize, sizeof(storedCompressedSize), 1, file) == 1 &&
        storedCompressedSize > 0 &&
        std::fread(blocks, 1, blockSize, file) == blockSize && !std::ferror(file) &&
        checksum == crc32(0, blocks, static_cast<uInt>(blockSize));
    std::unique_ptr<uint8_t[]> zipped;
    if (valid)
    {
        if (zippedOut != nullptr)
        {
            zipped.reset(new (std::nothrow) uint8_t[storedCompressedSize]);
            valid = zipped != nullptr &&
                std::fread(zipped.get(), 1, storedCompressedSize, file) == storedCompressedSize &&
                std::fgetc(file) == EOF && !std::ferror(file);
        }
        else if (std::fseek(file, 0, SEEK_END) != 0)
        {
            valid = false;
        }
        else
        {
            long totalLen = std::ftell(file);
            long expectedLen = static_cast<long>(kHeaderSize + blockSize + storedCompressedSize);
            valid = totalLen == expectedLen;
        }
    }
    std::fclose(file);
    if (valid)
    {
        *compressedSizeOut = static_cast<uLong>(storedCompressedSize);
        if (zippedOut != nullptr) *zippedOut = std::move(zipped);
    }
    return valid;
}

bool writeBlocksFile(const char *path, int blockDim, const uint64_t contentHash[2],
    const uint8_t *blocks, size_t blockSize, const uint8_t *zipped, uLong compressedSize)
{
    // Publish complete files atomically so a killed process leaves a usable cache on the next launch.
    // Use an atomic per-write sequence so async writeWorker and synchronous fallback never collide.
    static std::atomic<uint64_t> tmpSeq{ 0 };
    char temporary[1184];
    int len = std::snprintf(
        temporary,
        sizeof(temporary),
        "%s.%llu.tmp",
        path,
        static_cast<unsigned long long>(tmpSeq.fetch_add(1, std::memory_order_relaxed) + 1));
    if (len < 0 || static_cast<size_t>(len) >= sizeof(temporary)) return false;
    FILE *file = std::fopen(temporary, "wb");
    if (!file) return false;
    const std::array<char, 4> fileMagic = magicForBlockDim(blockDim);
    uint32_t checksum = crc32(0, blocks, static_cast<uInt>(blockSize));
    uint32_t compressedSize32 = static_cast<uint32_t>(compressedSize);
    bool ok = std::fwrite(fileMagic.data(), 1, fileMagic.size(), file) == fileMagic.size() &&
        std::fwrite(contentHash, sizeof(uint64_t), 2, file) == 2 &&
        std::fwrite(&checksum, sizeof(checksum), 1, file) == 1 &&
        std::fwrite(&compressedSize32, sizeof(compressedSize32), 1, file) == 1 &&
        std::fwrite(blocks, 1, blockSize, file) == blockSize &&
        std::fwrite(zipped, 1, compressedSize, file) == compressedSize;
    if (std::fclose(file) == 0 && ok && std::rename(temporary, path) == 0)
    {
        return true;
    }
    std::remove(temporary);
    return false;
}

bool saveBlocks(TmlAstcEncoder &encoder, const char *path, int blockDim, const uint64_t contentHash[2],
    const TmlAstcOriginal &original, const uint8_t *blocks, size_t blockSize)
{
    size_t total = kHeaderSize + blockSize + original.compressedSize;
    std::error_code error;
    auto previous = std::filesystem::file_size(path, error);
    size_t existing = error ? 0 : static_cast<size_t>(previous);
    const size_t otherFiles = encoder.cacheBytes - (existing < encoder.cacheBytes ? existing : encoder.cacheBytes);
    if (otherFiles >= kCacheBudget || total > kCacheBudget - otherFiles) return false;

    if (writeBlocksFile(path, blockDim, contentHash, blocks, blockSize, original.zipped, original.compressedSize))
    {
        encoder.cacheBytes = otherFiles + total;
        return true;
    }
    return false;
}

bool enqueueSaveBlocks(TmlAstcEncoder &encoder, const char *path, int blockDim, const uint64_t contentHash[2],
    TmlAstcOriginal &original, const uint8_t *blocks, size_t blockSize)
{
    if (!encoder.writeQueue || !original.zipped || original.compressedSize == 0) return false;
    const size_t total = kHeaderSize + blockSize + original.compressedSize;
    const size_t payloadBytes = blockSize + original.compressedSize;
    if (payloadBytes > kMaxPendingWriteBytes) return false;

    std::error_code error;
    auto previous = std::filesystem::file_size(path, error);
    size_t existing = error ? 0 : static_cast<size_t>(previous);
    const size_t otherFiles = encoder.cacheBytes - (existing < encoder.cacheBytes ? existing : encoder.cacheBytes);
    if (otherFiles >= kCacheBudget || total > kCacheBudget - otherFiles) return false;

    auto &queue = *encoder.writeQueue;
    {
        std::lock_guard<std::mutex> qlk(queue.mutex);
        if (queue.shutdown || queue.queuedBytes + payloadBytes > kMaxPendingWriteBytes)
        {
            return false;
        }
    }

    std::unique_ptr<uint8_t[]> blocksCopy(new (std::nothrow) uint8_t[blockSize]);
    if (!blocksCopy) return false;
    std::memcpy(blocksCopy.get(), blocks, blockSize);

    TmlAstcWriteJob job;
    job.path = path;
    job.contentHash[0] = contentHash[0];
    job.contentHash[1] = contentHash[1];
    job.blocks = std::move(blocksCopy);
    job.blockSize = blockSize;
    job.zipped = original.zipped;
    job.compressedSize = original.compressedSize;
    job.reservedBytes = total > existing ? (total - existing) : 0;
    job.blockDim = blockDim;

    {
        std::lock_guard<std::mutex> qlk(queue.mutex);
        if (queue.shutdown || queue.queuedBytes + payloadBytes > kMaxPendingWriteBytes)
        {
            // Release ownership back to original before job destructor runs.
            job.zipped = nullptr;
            return false;
        }
        queue.queuedBytes += payloadBytes;
        queue.jobs.push_back(std::move(job));
    }
    original.zipped = nullptr;
    encoder.cacheBytes = otherFiles + total;
    queue.cv.notify_one();
    return true;
}

bool enqueueSaveBlocksRaw(TmlAstcEncoder &encoder, const char *path, int blockDim, const uint64_t contentHash[2],
    const uint8_t *blocks, size_t blockSize, const void *rgba, size_t rgbaSize)
{
    if (!encoder.writeQueue || !rgba || rgbaSize == 0 || rgbaSize > UINT32_MAX) return false;
    const size_t payloadBytes = blockSize + rgbaSize;
    if (payloadBytes > kMaxPendingWriteBytes) return false;

    const size_t estTotal = kHeaderSize + blockSize + (rgbaSize / 2) + 64;
    std::error_code error;
    auto previous = std::filesystem::file_size(path, error);
    size_t existing = error ? 0 : static_cast<size_t>(previous);
    const size_t otherFiles = encoder.cacheBytes - (existing < encoder.cacheBytes ? existing : encoder.cacheBytes);
    if (otherFiles >= kCacheBudget || estTotal > kCacheBudget - otherFiles) return false;

    auto &queue = *encoder.writeQueue;
    {
        std::lock_guard<std::mutex> qlk(queue.mutex);
        if (queue.shutdown || queue.queuedBytes + payloadBytes > kMaxPendingWriteBytes)
        {
            return false;
        }
    }

    std::unique_ptr<uint8_t[]> blocksCopy(new (std::nothrow) uint8_t[blockSize]);
    std::unique_ptr<uint8_t[]> rawCopy(new (std::nothrow) uint8_t[rgbaSize]);
    if (!blocksCopy || !rawCopy) return false;
    std::memcpy(blocksCopy.get(), blocks, blockSize);
    std::memcpy(rawCopy.get(), rgba, rgbaSize);

    TmlAstcWriteJob job;
    job.path = path;
    job.contentHash[0] = contentHash[0];
    job.contentHash[1] = contentHash[1];
    job.blocks = std::move(blocksCopy);
    job.blockSize = blockSize;
    job.rawRgba = std::move(rawCopy);
    job.rawRgbaSize = rgbaSize;
    job.reservedBytes = estTotal > existing ? (estTotal - existing) : 0;
    job.blockDim = blockDim;

    {
        std::lock_guard<std::mutex> qlk(queue.mutex);
        if (queue.shutdown || queue.queuedBytes + payloadBytes > kMaxPendingWriteBytes)
        {
            return false;
        }
        queue.queuedBytes += payloadBytes;
        queue.jobs.push_back(std::move(job));
    }
    encoder.cacheBytes = otherFiles + estTotal;
    queue.cv.notify_one();
    return true;
}
}

TmlAstcEncoder *TmlAstc_CreateEncoder(const char *cacheDirectory, int originalsOnDisk)
{
    astcenc_config config;
    if (astcenc_config_init(ASTCENC_PRF_LDR, kBlock, kBlock, 1, ASTCENC_PRE_FASTEST, 0, &config) != ASTCENC_SUCCESS)
        return nullptr;
    auto *encoder = new (std::nothrow) TmlAstcEncoder{};
    if (!encoder) return nullptr;
    if (astcenc_context_alloc(&config, 1, &encoder->context, nullptr) != ASTCENC_SUCCESS)
    {
        delete encoder;
        return nullptr;
    }
    encoder->blockContexts[1].single = encoder->context;
    const char *adaptiveEnv = std::getenv("TML_ASTC_ADAPTIVE");
    encoder->adaptiveEnabled = !(adaptiveEnv && std::strcmp(adaptiveEnv, "0") == 0);
    const unsigned int hwThreads = std::thread::hardware_concurrency();
    const unsigned int multiThreads = std::clamp(hwThreads / 2u, 1u, 4u);
    if (multiThreads >= 2u &&
        astcenc_context_alloc(&config, multiThreads, &encoder->multiContext, nullptr) == ASTCENC_SUCCESS)
    {
        encoder->blockContexts[1].multi = encoder->multiContext;
        encoder->multiThreads = multiThreads;
        encoder->workers.reserve(multiThreads - 1u);
        for (unsigned int tid = 1u; tid < multiThreads; ++tid)
        {
            encoder->workers.emplace_back([encoder, tid]() {
#ifdef __ANDROID__
                // Main render thread blocks on doneCv for these workers; keep normal priority to avoid LITTLE-core priority inversion.
                pthread_setname_np(pthread_self(), "tml-astc");
#endif
                uint64_t seenGen = 0;
                while (true)
                {
                    TmlAstcJob job;
                    {
                        std::unique_lock<std::mutex> lk(encoder->poolMutex);
                        encoder->poolCv.wait(lk, [&]() {
                            return encoder->shutdownPool || encoder->jobGeneration != seenGen;
                        });
                        if (encoder->shutdownPool) return;
                        seenGen = encoder->jobGeneration;
                        job = encoder->activeJob;
                    }
                    astcenc_error err = astcenc_compress_image(
                        job.context, job.image, job.swizzle, job.blocks, job.blockSize, tid);
                    {
                        std::lock_guard<std::mutex> lk(encoder->poolMutex);
                        if (err != ASTCENC_SUCCESS && encoder->activeJob.result == ASTCENC_SUCCESS)
                        {
                            encoder->activeJob.result = err;
                        }
                        if (--encoder->remainingWorkers == 0)
                        {
                            encoder->doneCv.notify_one();
                        }
                    }
                }
            });
        }
    }
    if (cacheDirectory && *cacheDirectory && std::strlen(cacheDirectory) < sizeof(encoder->directory))
    {
        std::error_code error;
        std::vector<std::filesystem::path> legacyFiles;
        const std::filesystem::directory_iterator end;
        for (std::filesystem::directory_iterator entry(cacheDirectory, error); !error && entry != end; entry.increment(error))
        {
            const auto ext = entry->path().extension();
            if (ext != ".ta6" && ext != ".ta4" && ext != ".ta8") continue;
            if (!isFullHashCacheStem(entry->path().stem().string()))
            {
                legacyFiles.push_back(entry->path());
                continue;
            }
            std::error_code sizeError;
            auto size = entry->file_size(sizeError);
            if (!sizeError) encoder->cacheBytes += static_cast<size_t>(size);
        }
        for (const auto &legacy : legacyFiles)
        {
            std::error_code rmError;
            std::filesystem::remove(legacy, rmError);
        }
        if (!error)
        {
            std::strcpy(encoder->directory, cacheDirectory);
            encoder->writeQueue = std::make_shared<TmlAstcWriteQueue>();
            std::shared_ptr<TmlAstcWriteQueue> queueRef = encoder->writeQueue;
            encoder->writeWorker = std::thread([queueRef]() {
#ifdef __ANDROID__
                pthread_setname_np(pthread_self(), "tml-astc-io");
                using PinLittleFn = int (*)(const char*, int);
                auto pin_little = reinterpret_cast<PinLittleFn>(
                    dlsym(RTLD_DEFAULT, "tml_pin_background_thread_little"));
                if (!pin_little || !pin_little("tml-astc-io", 10)) {
                    setpriority(PRIO_PROCESS, 0, 10);
                }
#endif
                while (true)
                {
                    TmlAstcWriteJob job;
                    {
                        std::unique_lock<std::mutex> lk(queueRef->mutex);
                        queueRef->cv.wait(lk, [&]() {
                            return queueRef->shutdown || !queueRef->jobs.empty();
                        });
                        if (queueRef->jobs.empty())
                        {
                            if (queueRef->shutdown) return;
                            continue;
                        }
                        job = std::move(queueRef->jobs.front());
                        queueRef->jobs.pop_front();
                        queueRef->activeWrites++;
                    }
                    const size_t payloadBytes = job.blockSize + (job.rawRgba ? job.rawRgbaSize : job.compressedSize);
                    if (job.rawRgba)
                    {
                        uLong compSize = compressBound(static_cast<uLong>(job.rawRgbaSize));
                        std::unique_ptr<uint8_t[]> compBuf(new (std::nothrow) uint8_t[compSize]);
                        if (compBuf &&
                            compress2(
                                compBuf.get(),
                                &compSize,
                                job.rawRgba.get(),
                                static_cast<uLong>(job.rawRgbaSize),
                                Z_BEST_SPEED) == Z_OK)
                        {
                            writeBlocksFile(
                                job.path.c_str(),
                                job.blockDim,
                                job.contentHash,
                                job.blocks.get(),
                                job.blockSize,
                                compBuf.get(),
                                compSize);
                        }
                    }
                    else
                    {
                        writeBlocksFile(
                            job.path.c_str(),
                            job.blockDim,
                            job.contentHash,
                            job.blocks.get(),
                            job.blockSize,
                            job.zipped,
                            job.compressedSize);
                    }
                    {
                        std::lock_guard<std::mutex> lk(queueRef->mutex);
                        if (queueRef->queuedBytes >= payloadBytes)
                            queueRef->queuedBytes -= payloadBytes;
                        else
                            queueRef->queuedBytes = 0;
                        queueRef->activeWrites--;
                        if (queueRef->jobs.empty() && queueRef->activeWrites == 0)
                        {
                            queueRef->drainedCv.notify_all();
                        }
                    }
                }
            });
        }
    }
    if (originalsOnDisk && encoder->directory[0])
    {
        char path[1100];
        std::snprintf(path, sizeof(path), "%s/.originals-XXXXXX", encoder->directory);
        const int fd = mkstemp(path);
        if (fd >= 0)
        {
            // Open descriptors survive texture reloads and cache removal. The
            // anonymous file is reclaimed when the renderer and textures close.
            const bool unlinked = unlink(path) == 0;
            FILE *file = unlinked ? fdopen(fd, "w+b") : nullptr;
            if (file)
            {
                auto *spool = new (std::nothrow) TmlAstcSpool(file);
                if (spool) encoder->spool.reset(spool);
                else std::fclose(file);
            }
            else close(fd);
        }
    }
    return encoder;
}

void TmlAstc_DestroyEncoder(TmlAstcEncoder *encoder)
{
    if (!encoder) return;
    if (encoder->writeQueue)
    {
        {
            std::lock_guard<std::mutex> lk(encoder->writeQueue->mutex);
            encoder->writeQueue->shutdown = true;
        }
        encoder->writeQueue->cv.notify_all();
    }
    if (encoder->writeWorker.joinable())
    {
        encoder->writeWorker.join();
    }
    if (!encoder->workers.empty())
    {
        {
            std::lock_guard<std::mutex> lk(encoder->poolMutex);
            encoder->shutdownPool = true;
        }
        encoder->poolCv.notify_all();
        for (auto &worker : encoder->workers)
        {
            if (worker.joinable()) worker.join();
        }
        encoder->workers.clear();
    }
    for (int slot = 0; slot < 3; ++slot)
    {
        if (encoder->blockContexts[slot].multi) astcenc_context_free(encoder->blockContexts[slot].multi);
        if (encoder->blockContexts[slot].single) astcenc_context_free(encoder->blockContexts[slot].single);
    }
    delete encoder;
}

TmlAstcOriginal *TmlAstc_Encode(TmlAstcEncoder *encoder, int width, int height,
    const void *rgba, size_t rgbaSize, uint8_t **blocks, size_t *blockSize)
{
    return TmlAstc_EncodeAdaptive(
        encoder, width, height, rgba, rgbaSize, TML_ASTC_BLOCK_6x6, blocks, blockSize, nullptr);
}

TmlAstcOriginal *TmlAstc_EncodeAdaptive(TmlAstcEncoder *encoder, int width, int height,
    const void *rgba, size_t rgbaSize, uint32_t allowedBlocksMask,
    uint8_t **blocks, size_t *blockSize, int *outBlockDim)
{
    *blocks = nullptr;
    *blockSize = 0;
    if (outBlockDim) *outBlockDim = 0;
    if (!encoder || width <= 0 || height <= 0 || !rgba ||
        static_cast<uint64_t>(width) * height != rgbaSize / 4 ||
        rgbaSize % 4 != 0 || rgbaSize > UINT32_MAX) return nullptr;

    const int blockDim = chooseAdaptiveBlockDim(width, height, allowedBlocksMask, encoder->adaptiveEnabled);
    if (blockDim == 0) return nullptr;

    size_t tileCount = ((static_cast<size_t>(width) + static_cast<size_t>(blockDim) - 1) / static_cast<size_t>(blockDim)) *
        ((static_cast<size_t>(height) + static_cast<size_t>(blockDim) - 1) / static_cast<size_t>(blockDim));
    *blockSize = tileCount * 16;
    if (*blockSize + sizeof(TmlAstcOriginal) >= rgbaSize) return nullptr;

    auto *original = new (std::nothrow) TmlAstcOriginal{width, height, 0, nullptr, {}, {}, {}, 0, 0, { 0, 0 }, blockDim};
    if (!original) return nullptr;

    *blocks = static_cast<uint8_t *>(std::malloc(*blockSize));
    if (!*blocks)
    {
        TmlAstc_FreeOriginal(original);
        return nullptr;
    }

    uint64_t contentHash[2] = { 0, 0 };
    char path[1120];
    bool cache = encoder->directory[0] != '\0';
    if (cache)
    {
        computeContentHash(static_cast<const uint8_t *>(rgba), rgbaSize, width, height, contentHash);
        int len = std::snprintf(path, sizeof(path), "%s/%dx%d-%016llx%016llx.%s",
            encoder->directory, width, height,
            static_cast<unsigned long long>(contentHash[0]),
            static_cast<unsigned long long>(contentHash[1]),
            extForBlockDim(blockDim));
        cache = len > 0 && static_cast<size_t>(len) < sizeof(path);
    }

    uLong cachedCompressedSize = 0;
    if (cache && loadBlocks(path, blockDim, contentHash, *blocks, *blockSize, &cachedCompressedSize, nullptr))
    {
        // Fast warm-cache hit: read directly from the .ta4/.ta6/.ta8 file on rare GetData
        // calls instead of re-reading and re-writing the compressed payload to spool.
        original->compressedSize = cachedCompressedSize;
        original->contentHash[0] = contentHash[0];
        original->contentHash[1] = contentHash[1];
        original->cachePath = path;
        original->cacheOffset = static_cast<long>(kHeaderSize + *blockSize);
        original->writeQueue = encoder->writeQueue;
        if (outBlockDim) *outBlockDim = blockDim;
        return original;
    }

    const uLong ramBudget = static_cast<uLong>(rgbaSize - *blockSize - sizeof(TmlAstcOriginal));
    const bool canOffload = cache || encoder->spool != nullptr;

    {
        std::lock_guard<std::mutex> lock(encoder->mutex);
        astcenc_context *singleCtx = nullptr;
        astcenc_context *multiCtx = nullptr;
        if (!ensureBlockContexts(*encoder, blockDim, &singleCtx, &multiCtx))
        {
            TmlAstc_FreeBlocks(*blocks);
            *blocks = nullptr;
            TmlAstc_FreeOriginal(original);
            return nullptr;
        }
        void *planes[] = { const_cast<void *>(rgba) };
        astcenc_image image = { static_cast<unsigned>(width), static_cast<unsigned>(height), 1, ASTCENC_TYPE_U8, planes };
        const astcenc_swizzle swizzle = { ASTCENC_SWZ_R, ASTCENC_SWZ_G, ASTCENC_SWZ_B, ASTCENC_SWZ_A };
        astcenc_error result = ASTCENC_SUCCESS;
        const size_t pixelCount = static_cast<size_t>(width) * static_cast<size_t>(height);
        if (multiCtx && !encoder->workers.empty() && pixelCount >= kMultiThreadPixelThreshold)
        {
            {
                std::lock_guard<std::mutex> lk(encoder->poolMutex);
                encoder->activeJob = { multiCtx, &image, &swizzle, *blocks, *blockSize, ASTCENC_SUCCESS };
                encoder->remainingWorkers = static_cast<unsigned int>(encoder->workers.size());
                ++encoder->jobGeneration;
            }
            encoder->poolCv.notify_all();
            result = astcenc_compress_image(multiCtx, &image, &swizzle, *blocks, *blockSize, 0);
            {
                std::unique_lock<std::mutex> lk(encoder->poolMutex);
                encoder->doneCv.wait(lk, [&]() { return encoder->remainingWorkers == 0; });
                if (result == ASTCENC_SUCCESS)
                {
                    result = encoder->activeJob.result;
                }
            }
            astcenc_compress_reset(multiCtx);
        }
        else
        {
            result = astcenc_compress_image(singleCtx, &image, &swizzle, *blocks, *blockSize, 0);
            astcenc_compress_reset(singleCtx);
        }
        if (result != ASTCENC_SUCCESS)
        {
            TmlAstc_FreeBlocks(*blocks);
            *blocks = nullptr;
            TmlAstc_FreeOriginal(original);
            return nullptr;
        }

        // Fast async path: offload both zlib compress2() and .ta4/.ta6/.ta8 disk write to tml-astc-io.
        if (cache && enqueueSaveBlocksRaw(*encoder, path, blockDim, contentHash, *blocks, *blockSize, rgba, rgbaSize))
        {
            original->compressedSize = 0;
            original->cachePath = path;
            original->cacheOffset = static_cast<long>(kHeaderSize + *blockSize);
            original->contentHash[0] = contentHash[0];
            original->contentHash[1] = contentHash[1];
            original->writeQueue = encoder->writeQueue;
            if (outBlockDim) *outBlockDim = blockDim;
            return original;
        }

        const uLong maxCompressed = canOffload ? compressBound(static_cast<uLong>(rgbaSize)) : ramBudget;
        original->compressedSize = maxCompressed;
        original->zipped = static_cast<uint8_t *>(std::malloc(original->compressedSize));
        if (!original->zipped ||
            compress2(original->zipped, &original->compressedSize, static_cast<const uint8_t *>(rgba), rgbaSize,
                Z_BEST_SPEED) != Z_OK)
        {
            TmlAstc_FreeBlocks(*blocks);
            *blocks = nullptr;
            TmlAstc_FreeOriginal(original);
            return nullptr;
        }

        bool offloaded = false;
        if (cache)
        {
            if (enqueueSaveBlocks(*encoder, path, blockDim, contentHash, *original, *blocks, *blockSize))
            {
                original->cachePath = path;
                original->cacheOffset = static_cast<long>(kHeaderSize + *blockSize);
                original->contentHash[0] = contentHash[0];
                original->contentHash[1] = contentHash[1];
                original->writeQueue = encoder->writeQueue;
                offloaded = true;
            }
            else if (saveBlocks(*encoder, path, blockDim, contentHash, *original, *blocks, *blockSize))
            {
                original->cachePath = path;
                original->cacheOffset = static_cast<long>(kHeaderSize + *blockSize);
                original->contentHash[0] = contentHash[0];
                original->contentHash[1] = contentHash[1];
                offloaded = true;
            }
        }

        if (!offloaded && appendToSpool(*encoder, *original, original->zipped, original->compressedSize))
        {
            offloaded = true;
        }

        if (offloaded)
        {
            std::free(original->zipped);
            original->zipped = nullptr;
            if (outBlockDim) *outBlockDim = blockDim;
            return original;
        }

        if (original->compressedSize > ramBudget)
        {
            TmlAstc_FreeBlocks(*blocks);
            *blocks = nullptr;
            TmlAstc_FreeOriginal(original);
            return nullptr;
        }
        if (original->compressedSize < maxCompressed)
        {
            auto *shrunk = static_cast<uint8_t *>(std::realloc(original->zipped, original->compressedSize));
            if (shrunk) original->zipped = shrunk;
        }
    }
    if (outBlockDim) *outBlockDim = blockDim;
    return original;
}

void TmlAstc_FreeOriginal(TmlAstcOriginal *original)
{
    if (!original) return;
    std::free(original->zipped);
    delete original;
}

void TmlAstc_FreeBlocks(uint8_t *blocks)
{
    std::free(blocks);
}

int TmlAstc_Read(const TmlAstcOriginal *original, int x, int y, int width, int height,
    void *destination, size_t destinationSize)
{
    if (!original || !destination) return 0;
    if (x < 0 || y < 0 || width <= 0 || height <= 0 || x > original->width || y > original->height ||
        width > original->width - x || height > original->height - y ||
        static_cast<size_t>(width) * height > destinationSize / 4) return 0;

    std::unique_ptr<uint8_t[]> stored;
    uint8_t *zipped = original->zipped;
    uLong compressedSize = original->compressedSize;
    if (!zipped && original->spool && compressedSize > 0)
    {
        stored.reset(new (std::nothrow) uint8_t[compressedSize]);
        if (stored)
        {
            std::lock_guard<std::mutex> spoolLock(original->spool->mutex);
            FILE *file = original->spool->file;
            std::clearerr(file);
            if (std::fflush(file) == 0 && std::fseek(file, original->offset, SEEK_SET) == 0 &&
                std::fread(stored.get(), 1, compressedSize, file) == compressedSize)
            {
                zipped = stored.get();
            }
        }
    }
    if (!zipped && !original->cachePath.empty())
    {
        if (auto queue = original->writeQueue.lock())
        {
            queue->waitUntilDrained();
        }
        FILE *file = std::fopen(original->cachePath.c_str(), "rb");
        if (!file)
        {
            return 0;
        }
        const std::array<char, 4> expectedMagic = magicForBlockDim(original->blockDim);
        std::array<char, 4> magic;
        uint64_t storedHash[2] = { 0, 0 };
        uint32_t checksum = 0;
        uint32_t storedCompressedSize = 0;
        bool readOk = std::fread(magic.data(), 1, magic.size(), file) == magic.size() && magic == expectedMagic &&
            std::fread(storedHash, sizeof(uint64_t), 2, file) == 2 &&
            storedHash[0] == original->contentHash[0] && storedHash[1] == original->contentHash[1] &&
            std::fread(&checksum, sizeof(checksum), 1, file) == 1 &&
            std::fread(&storedCompressedSize, sizeof(storedCompressedSize), 1, file) == 1 &&
            storedCompressedSize > 0 &&
            (compressedSize == 0 || storedCompressedSize == static_cast<uint32_t>(compressedSize)) &&
            std::fseek(file, original->cacheOffset, SEEK_SET) == 0;
        if (readOk)
        {
            stored.reset(new (std::nothrow) uint8_t[storedCompressedSize]);
            readOk = stored != nullptr &&
                std::fread(stored.get(), 1, storedCompressedSize, file) == storedCompressedSize &&
                !std::ferror(file);
        }
        std::fclose(file);
        if (!readOk) return 0;
        compressedSize = storedCompressedSize;
        zipped = stored.get();
    }
    if (!zipped || compressedSize == 0) return 0;

    uLongf count = static_cast<size_t>(original->width) * original->height * 4;
    if (width == original->width && height == original->height)
        return uncompress(static_cast<uint8_t *>(destination), &count, zipped, compressedSize) == Z_OK;

    // Stream through an original row at a time to keep partial reads bounded.
    auto *row = static_cast<uint8_t *>(std::malloc(static_cast<size_t>(original->width) * 4));
    if (!row) return 0;
    z_stream stream{};
    stream.next_in = zipped;
    stream.avail_in = compressedSize;
    bool ok = inflateInit(&stream) == Z_OK;
    if (ok)
    {
        auto *target = static_cast<uint8_t *>(destination);
        int stride = original->width * 4;
        for (int pos = 0; pos < y + height; ++pos)
        {
            stream.next_out = row;
            stream.avail_out = stride;
            int status = inflate(&stream, Z_NO_FLUSH);
            if ((status != Z_OK && status != Z_STREAM_END) || stream.avail_out != 0)
            {
                ok = false;
                break;
            }
            if (pos >= y)
                std::memcpy(target + static_cast<size_t>(pos - y) * width * 4, row + x * 4, width * 4);
        }
        inflateEnd(&stream);
    }
    std::free(row);
    return ok;
}
