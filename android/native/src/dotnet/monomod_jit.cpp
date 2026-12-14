#include <atomic>
#include <cerrno>
#include <cstdint>
#include <cstring>

// MonoMod.Core's Core60Runtime.NativeJitHookConfig ABI (also used by .NET 10).
// Keep the JIT call on the native stack so CoreCLR can unwind through it.
// Wave 9 #19: Post-load fast path caches known-unhooked CORINFO_METHOD_HANDLEs by epoch so
// Tier-1 PGO re-JITs skip redundant native->managed notify() transitions once mod load settles.
namespace {
constexpr size_t kUnhookedCacheMask = 4095u;
struct UnhookedSlot {
    std::atomic<uintptr_t> method{0};
    std::atomic<uint32_t> epoch{0};
};
UnhookedSlot g_unhooked_cache[kUnhookedCacheMask + 1];
std::atomic<uint32_t> g_detour_epoch{1};
std::atomic<bool> g_fast_path_enabled{false};

inline size_t hash_method_ptr(void* method) {
    uintptr_t v = reinterpret_cast<uintptr_t>(method);
    return static_cast<size_t>(((v >> 4) ^ (v >> 13) ^ (v >> 22)) & kUnhookedCacheMask);
}

inline bool is_cached_unhooked(void* method, uint32_t epoch) {
    if (!g_fast_path_enabled.load(std::memory_order_acquire) || method == nullptr) {
        return false;
    }
    const UnhookedSlot& slot = g_unhooked_cache[hash_method_ptr(method)];
    return slot.epoch.load(std::memory_order_acquire) == epoch &&
           slot.method.load(std::memory_order_relaxed) == reinterpret_cast<uintptr_t>(method);
}

inline void record_unhooked(void* method, uint32_t epoch) {
    if (!g_fast_path_enabled.load(std::memory_order_relaxed) || method == nullptr) {
        return;
    }
    UnhookedSlot& slot = g_unhooked_cache[hash_method_ptr(method)];
    slot.method.store(reinterpret_cast<uintptr_t>(method), std::memory_order_relaxed);
    slot.epoch.store(epoch, std::memory_order_release);
}

struct AllocMemArgs {
    uint32_t hotSize, coldSize, roSize, exceptionCount, flags;
    void *hot, *hotRW, *cold, *coldRW, *ro, *roRW;
};

using Compile = int (*)(void*, void*, void*, unsigned, uint8_t**, uint32_t*);
using AfterCompile = int (*)(void*, void*, void*, unsigned, uint8_t**, uint32_t*, int, AllocMemArgs*);
using Allocate = void (*)(void*, AllocMemArgs*);

struct HookConfig {
    Compile original, hook;
    AfterCompile notify;
    Allocate originalAllocate, allocateHook;
};

struct Compilation;
thread_local Compilation* current = nullptr;

struct Compilation {
    Compilation* parent = current;
    int savedErrno = errno;
    AllocMemArgs allocation{};
    Compilation() { current = this; }
    ~Compilation() { current = parent; errno = savedErrno; }
};

int compile(void*, void*, void*, unsigned, uint8_t**, uint32_t*);
void allocate(void*, AllocMemArgs*);
HookConfig config{nullptr, compile, nullptr, nullptr, allocate};

int compile(void* jit, void* info, void* method, unsigned flags, uint8_t** entry, uint32_t* size) {
    Compilation call;
    int result = config.original(jit, info, method, flags, entry, size);
    if (result == 0 && !call.parent) {
        if (!g_fast_path_enabled.load(std::memory_order_relaxed)) {
            return config.notify(jit, info, method, flags, entry, size, result, &call.allocation);
        }
        const uint32_t epoch = g_detour_epoch.load(std::memory_order_acquire);
        if (is_cached_unhooked(method, epoch)) {
            return result;
        }
        uint8_t* beforeEntry = entry ? *entry : nullptr;
        uint8_t prologueBefore[16]{};
        const size_t probeLen = (call.allocation.hotRW && call.allocation.hotSize > 0)
            ? (call.allocation.hotSize < sizeof(prologueBefore) ? call.allocation.hotSize : sizeof(prologueBefore))
            : 0;
        if (probeLen > 0) {
            std::memcpy(prologueBefore, call.allocation.hotRW, probeLen);
        }
        result = config.notify(jit, info, method, flags, entry, size, result, &call.allocation);
        if (result == 0 &&
            (entry ? *entry : nullptr) == beforeEntry &&
            (probeLen == 0 || std::memcmp(prologueBefore, call.allocation.hotRW, probeLen) == 0) &&
            g_detour_epoch.load(std::memory_order_acquire) == epoch) {
            record_unhooked(method, epoch);
        }
    }
    return result;
}

void allocate(void* info, AllocMemArgs* args) {
    config.originalAllocate(info, args);
    if (current) current->allocation = *args;
}
}

extern "C" __attribute__((visibility("default"))) void* tml_monomod_jit_config(int abi) {
    return abi == 60 ? &config : nullptr;
}

// CoreCLR 11 allocMem returns chunks. MonoMod's corresponding post-compile
// callback takes the writable hot-code address directly.
namespace {
struct CodeChunk {
    uint32_t alignment, size, flags;
    void *address, *writable;
};
struct ChunkList {
    CodeChunk* chunks;
    uint32_t count, exceptionCount;
};
using Notify11 = int (*)(void*, void*, void*, unsigned, uint8_t**, uint32_t*, int, void*);
using Allocate11 = void (*)(void*, ChunkList*);
struct HookConfig11 {
    Compile original, hook;
    Notify11 notify;
    Allocate11 originalAllocate, allocateHook;
};
struct CompileScope11;
thread_local CompileScope11* active11 = nullptr;
struct CompileScope11 {
    CompileScope11* parent = active11;
    int savedErrno = errno;
    void* writable = nullptr;
    CompileScope11() { active11 = this; }
    ~CompileScope11() { active11 = parent; errno = savedErrno; }
};
int compile11(void*, void*, void*, unsigned, uint8_t**, uint32_t*);
void allocate11(void*, ChunkList*);
HookConfig11 config11{nullptr, compile11, nullptr, nullptr, allocate11};
int compile11(void* jit, void* info, void* method, unsigned flags, uint8_t** entry, uint32_t* size) {
    CompileScope11 call;
    int result = config11.original(jit, info, method, flags, entry, size);
    if (result == 0 && !call.parent) {
        if (!g_fast_path_enabled.load(std::memory_order_relaxed)) {
            return config11.notify(jit, info, method, flags, entry, size, result, call.writable);
        }
        const uint32_t epoch = g_detour_epoch.load(std::memory_order_acquire);
        if (is_cached_unhooked(method, epoch)) {
            return result;
        }
        uint8_t* beforeEntry = entry ? *entry : nullptr;
        uint8_t prologueBefore[16]{};
        const size_t probeLen = (call.writable && size && *size > 0)
            ? (*size < sizeof(prologueBefore) ? *size : sizeof(prologueBefore))
            : 0;
        if (probeLen > 0) {
            std::memcpy(prologueBefore, call.writable, probeLen);
        }
        result = config11.notify(jit, info, method, flags, entry, size, result, call.writable);
        if (result == 0 &&
            (entry ? *entry : nullptr) == beforeEntry &&
            (probeLen == 0 || std::memcmp(prologueBefore, call.writable, probeLen) == 0) &&
            g_detour_epoch.load(std::memory_order_acquire) == epoch) {
            record_unhooked(method, epoch);
        }
    }
    return result;
}
void allocate11(void* info, ChunkList* args) {
    config11.originalAllocate(info, args);
    if (!active11 || !args) return;
    for (uint32_t i = 0; i < args->count; ++i) {
        if (args->chunks[i].flags == 1) { // CORJIT_ALLOCMEM_HOT_CODE
            active11->writable = args->chunks[i].writable;
            break;
        }
    }
}
}
extern "C" __attribute__((visibility("default"))) void* tml_monomod_jit_config11(int abi) {
    return abi == 110 ? &config11 : nullptr;
}

extern "C" __attribute__((visibility("default"))) void tml_monomod_jit_set_fast_path(int enabled) {
    g_detour_epoch.fetch_add(1, std::memory_order_acq_rel);
    g_fast_path_enabled.store(enabled != 0, std::memory_order_release);
}

extern "C" __attribute__((visibility("default"))) void tml_monomod_jit_bump_epoch() {
    g_detour_epoch.fetch_add(1, std::memory_order_acq_rel);
}

#if defined(__aarch64__)
extern "C" __attribute__((visibility("default"))) int tml_monomod_flush_cache(char* start, char* end, int) {
    __builtin___clear_cache(start, end);
    return 0;
}
#endif
