#include <link.h>
#include <stdint.h>

struct unwind_lookup {
    uintptr_t pc;
    uintptr_t table;
    int count;
};

static int find_table(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    struct unwind_lookup *lookup = data;
    const ElfW(Phdr) *exidx = NULL;
    int contains_pc = 0;
    for (size_t i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr) *segment = &info->dlpi_phdr[i];
        if (segment->p_type == PT_LOAD) {
            const uintptr_t start = info->dlpi_addr + segment->p_vaddr;
            if (lookup->pc >= start && lookup->pc - start < segment->p_memsz) contains_pc = 1;
        } else if (segment->p_type == PT_ARM_EXIDX) {
            exidx = segment;
        }
    }
    if (!contains_pc) return 0;
    if (exidx != NULL) {
        // Each EHABI index entry consists of two 32-bit words.
        lookup->count = exidx->p_memsz / (2 * sizeof(uint32_t));
        if (lookup->count) lookup->table = info->dlpi_addr + exidx->p_vaddr;
    }
    return 1;
}

uintptr_t dl_unwind_find_exidx(uintptr_t pc, int *count) {
    struct unwind_lookup lookup = {.pc = pc};
    dl_iterate_phdr(find_table, &lookup);
    *count = lookup.count;
    return lookup.table;
}
