#include <cerrno>
#include <cstdint>

// MonoMod.Core's Core60Runtime.NativeJitHookConfig ABI (also used by .NET 10).
// Keep the JIT call on the native stack so CoreCLR can unwind through it.
namespace {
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
    if (result == 0 && !call.parent)
        result = config.notify(jit, info, method, flags, entry, size, result, &call.allocation);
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
    if (result == 0 && !call.parent)
        result = config11.notify(jit, info, method, flags, entry, size, result, call.writable);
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

#if defined(__aarch64__)
extern "C" __attribute__((visibility("default"))) int tml_monomod_flush_cache(char* start, char* end, int) {
    __builtin___clear_cache(start, end);
    return 0;
}
#endif
