#include "cpu_scheduling.hpp"

#include <sched.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <mutex>
#include <array>
#include <cerrno>
#include <climits>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "logger.hpp"

using namespace mobile_launcher;

namespace {

// Compare a single hardware metric across all cores the calling thread may use.
bool read_core_scores(const cpu_set_t& allowed, const char* attribute, std::array<int, CPU_SETSIZE>& scores) {
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (!CPU_ISSET(cpu, &allowed)) continue;
        char path[128];
        std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/%s", cpu, attribute);
        FILE* file = std::fopen(path, "r");
        if (!file) return false;
        const bool valid = std::fscanf(file, "%d", &scores[cpu]) == 1 && scores[cpu] > 0;
        std::fclose(file);
        if (!valid) return false;
    }
    return true;
}

}

static void apply_profile() {
    const char* profile = std::getenv("TML_PERFORMANCE_PROFILE");
    const char* legacy_mode = std::getenv("TML_CPU_SCHEDULING");
    const bool pin_performance =
        (profile && (std::strcmp(profile, "high") == 0 || std::strcmp(profile, "max") == 0)) ||
        (!profile && legacy_mode && std::strcmp(legacy_mode, "performance") == 0);
    if (!pin_performance) return;
    const bool boost_max = profile && std::strcmp(profile, "max") == 0;
    const int target_nice = boost_max ? -4 : -2;
    if (setpriority(PRIO_PROCESS, 0, target_nice) == 0) {
        __android_log_print(ANDROID_LOG_INFO, "tMLPocketCoreClr", "CPU scheduling: game thread %d priority boosted (nice=%d)", gettid(), target_nice);
    } else if (boost_max) {
        __android_log_print(ANDROID_LOG_INFO, "tMLPocketCoreClr", "CPU scheduling: game thread priority boost unavailable (%s)", std::strerror(errno));
    }

    cpu_set_t allowed;
    CPU_ZERO(&allowed);
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) {
        log_warn("CPU scheduling: cannot read game thread affinity; keeping system scheduling");
        return;
    }

    std::array<int, CPU_SETSIZE> scores{};
    if (!read_core_scores(allowed, "cpu_capacity", scores) &&
        !read_core_scores(allowed, "cpufreq/cpuinfo_max_freq", scores)) {
        log_info("CPU scheduling: no complete core topology; keeping system scheduling");
        return;
    }
    int lowest = INT_MAX;
    int highest = 0;
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (!CPU_ISSET(cpu, &allowed)) continue;
        if (scores[cpu] < lowest) lowest = scores[cpu];
        if (scores[cpu] > highest) highest = scores[cpu];
    }
    // All-big SoCs (e.g. Snapdragon 8 Elite, Dimensity 9300/9400) have no slow LITTLE cluster;
    // pinning above lowest would trap the game thread on just 1-2 prime cores and worsen heat/throttling.
    if (highest > 0 && static_cast<long long>(lowest) * 100LL >= static_cast<long long>(highest) * 55LL) {
        log_info("CPU scheduling: all-big topology detected; keeping system scheduling");
        return;
    }
    // Include both big and prime cores on three-cluster devices.
    cpu_set_t performance;
    CPU_ZERO(&performance);
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (CPU_ISSET(cpu, &allowed) && scores[cpu] > lowest) CPU_SET(cpu, &performance);
    }
    const int count = CPU_COUNT(&performance);
    if (count == 0) {
        log_info("CPU scheduling: allowed cores have equal capacity; keeping system scheduling");
        return;
    }
    if (sched_setaffinity(0, sizeof(performance), &performance) != 0) {
        __android_log_print(ANDROID_LOG_WARN, "tMLPocketCoreClr", "CPU scheduling: game thread affinity failed: %s", std::strerror(errno));
        return;
    }
    __android_log_print(ANDROID_LOG_INFO, "tMLPocketCoreClr", "CPU scheduling: game thread %d restricted to %d performance cores", gettid(), count);
}

namespace {
using Clock = std::chrono::steady_clock;
std::mutex scheduling_lock;
pid_t game_tid = 0;
cpu_set_t baseline{}, economical{};
std::atomic<int> target_fps{0};
bool parked = false;
std::atomic<bool> paused{false};
Clock::time_point steady_since{}, last_sample{}, retry_after{};

bool apply_mask(const cpu_set_t& mask) {
    if (sched_setaffinity(game_tid, sizeof(mask), &mask) == 0) return true;
    __android_log_print(ANDROID_LOG_WARN, "tMLPocketCoreClr", "CPU affinity unavailable: %s", strerror(errno));
    return false;
}

void restore_baseline() {
    if (parked && apply_mask(baseline)) {
        parked = false;
        log_info("Steady FPS: restored game cores");
    }
    steady_since = {};
}
}

void mobile_launcher::configure_game_thread_scheduling() {
    std::lock_guard guard(scheduling_lock);
    if (game_tid == gettid()) return;
    game_tid = gettid();
    cpu_set_t allowed{};
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) return;
    cpu_set_t candidates = allowed;
    const char* selection = std::getenv("TML_GAME_CORES");
    if (!selection || std::strcmp(selection, "profile") == 0) {
        apply_profile();
    } else if (std::strcmp(selection, "system") != 0) {
        cpu_set_t requested{};
        while (*selection) {
            char* end;
            long id = std::strtol(selection, &end, 10);
            if (end == selection || (*end && *end != ',')) return;
            if (id >= 0 && id < CPU_SETSIZE && CPU_ISSET(id, &allowed)) CPU_SET(id, &requested);
            selection = *end ? end + 1 : end;
        }
        if (CPU_COUNT(&requested) && apply_mask(requested)) {
            candidates = requested;
            log_info("Applied custom game-thread CPU affinity");
        } else log_warn("Selected cores unavailable; using system scheduling");
    }
    const char* steady = std::getenv("TML_STEADY_CORES");
    const char* cap = std::getenv("TML_GAME_FRAME_RATE_CAP");
    if (!steady || std::strcmp(steady, "1") != 0 || !cap) return;
    if (sched_getaffinity(0, sizeof(baseline), &baseline) != 0) return;
    std::array<int, CPU_SETSIZE> scores{};
    if (!read_core_scores(candidates, "cpu_capacity", scores) &&
        !read_core_scores(candidates, "cpufreq/cpuinfo_max_freq", scores)) return;
    int fastest = *std::max_element(scores.begin(), scores.end());
    CPU_ZERO(&economical);
    for (int i = 0; i < CPU_SETSIZE; ++i)
        if (CPU_ISSET(i, &candidates) && scores[i] < fastest) CPU_SET(i, &economical);
    if (CPU_COUNT(&economical) && !CPU_EQUAL(&baseline, &economical))
        target_fps.store(std::atoi(cap), std::memory_order_release);
}

void mobile_launcher::sample_game_frame_rate(int fps) {
    const int target = target_fps.load(std::memory_order_acquire);
    if (target <= 0 || paused.load(std::memory_order_relaxed)) return;
    thread_local const pid_t tid = gettid();
    std::lock_guard guard(scheduling_lock);
    if (target_fps.load(std::memory_order_relaxed) <= 0 || paused.load(std::memory_order_relaxed) || tid != game_tid) return;
    const auto now = Clock::now();
    if (now - last_sample > std::chrono::seconds(3)) restore_baseline();
    last_sample = now;
    if (fps * 100 < target * 95) {
        restore_baseline();
        retry_after = now + std::chrono::seconds(20);
    } else if (!parked && now >= retry_after && fps * 100 >= target * 98) {
        if (steady_since == Clock::time_point{}) steady_since = now;
        if (now - steady_since >= std::chrono::seconds(8)) {
            parked = apply_mask(economical);
            if (parked) log_info("Steady FPS: using lower-frequency game cores");
            else retry_after = now + std::chrono::seconds(20);
            steady_since = {};
        }
    } else steady_since = {};
}

void mobile_launcher::pause_game_scheduling(bool pause) {
    std::lock_guard guard(scheduling_lock);
    paused.store(pause, std::memory_order_release);
    if (pause) restore_baseline();
}

namespace {
std::once_flag g_cluster_masks_once;
cpu_set_t g_little_mask{};
cpu_set_t g_perf_mask{};
bool g_has_little_mask = false;
bool g_has_perf_mask = false;

void init_cluster_masks() {
    CPU_ZERO(&g_little_mask);
    CPU_ZERO(&g_perf_mask);

    // Probe all online CPUs (not just the calling thread's possibly already-restricted affinity).
    const long online = sysconf(_SC_NPROCESSORS_CONF);
    const int limit = online > 0 ? static_cast<int>(std::min<long>(online, CPU_SETSIZE)) : 16;

    std::array<int, CPU_SETSIZE> scores{};
    // Try sysfs capacity / max_freq for online CPUs.
    auto try_attr = [&](const char* attr) {
        int found = 0;
        scores.fill(0);
        for (int cpu = 0; cpu < limit; ++cpu) {
            char path[128];
            std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/%s", cpu, attr);
            FILE* file = std::fopen(path, "r");
            if (!file) continue;
            int val = 0;
            if (std::fscanf(file, "%d", &val) == 1 && val > 0) {
                scores[cpu] = val;
                ++found;
            }
            std::fclose(file);
        }
        return found >= 2;
    };

    if (!try_attr("cpu_capacity") && !try_attr("cpufreq/cpuinfo_max_freq")) {
        return;
    }

    int lowest = INT_MAX;
    int highest = 0;
    for (int cpu = 0; cpu < limit; ++cpu) {
        if (scores[cpu] <= 0) continue;
        if (scores[cpu] < lowest) lowest = scores[cpu];
        if (scores[cpu] > highest) highest = scores[cpu];
    }
    if (highest <= 0 || lowest == INT_MAX || lowest == highest) {
        return;
    }

    const char* disable_iso = std::getenv("TML_CPU_ISOLATION");
    const bool iso_allowed = !(disable_iso && (std::strcmp(disable_iso, "0") == 0 || std::strcmp(disable_iso, "false") == 0));
    if (iso_allowed && static_cast<long long>(lowest) * 100LL < static_cast<long long>(highest) * 65LL) {
        for (int cpu = 0; cpu < limit; ++cpu) {
            if (scores[cpu] > 0 && scores[cpu] == lowest) {
                CPU_SET(cpu, &g_little_mask);
            }
        }
        g_has_little_mask = CPU_COUNT(&g_little_mask) > 0;
        if (g_has_little_mask) {
            __android_log_print(
                ANDROID_LOG_INFO,
                "tMLPocketCoreClr",
                "CPU scheduling: isolated LITTLE cluster detected (%d cores, score=%d vs max=%d)",
                CPU_COUNT(&g_little_mask),
                lowest,
                highest);
        }
    }

    // Match apply_profile() all-big guard so all-big SoCs stay unrestricted while big.LITTLE
    // chips keep heavy burst tasks (e.g. ModLoader.Load) off LITTLE cores.
    if (static_cast<long long>(lowest) * 100LL < static_cast<long long>(highest) * 55LL) {
        for (int cpu = 0; cpu < limit; ++cpu) {
            if (scores[cpu] > lowest) {
                CPU_SET(cpu, &g_perf_mask);
            }
        }
        g_has_perf_mask = CPU_COUNT(&g_perf_mask) > 0;
    }
}
}  // namespace

bool mobile_launcher::pin_current_thread_to_little_cores(const char* label, int nice_value) {
    if (nice_value > 0) {
        (void)setpriority(PRIO_PROCESS, 0, nice_value);
    }
    std::call_once(g_cluster_masks_once, init_cluster_masks);
    if (!g_has_little_mask) {
        return false;
    }
    if (sched_setaffinity(0, sizeof(g_little_mask), &g_little_mask) != 0) {
        return false;
    }
    if (label && label[0] != '\0') {
        __android_log_print(
            ANDROID_LOG_INFO,
            "tMLPocketCoreClr",
            "CPU scheduling: pinned background thread '%s' (tid=%d, nice=%d) to %d LITTLE cores",
            label,
            static_cast<int>(gettid()),
            nice_value,
            CPU_COUNT(&g_little_mask));
    }
    return true;
}

bool mobile_launcher::pin_current_thread_to_performance_cores(const char* label, uint64_t* out_prev_mask) {
    if (out_prev_mask != nullptr) {
        *out_prev_mask = 0;
    }
    std::call_once(g_cluster_masks_once, init_cluster_masks);
    if (!g_has_perf_mask) {
        return false;
    }

    cpu_set_t prev{};
    if (sched_getaffinity(0, sizeof(prev), &prev) != 0) {
        return false;
    }

    uint64_t saved = 0;
    const int bit_limit = std::min<int>(CPU_SETSIZE, 64);
    for (int cpu = 64; cpu < CPU_SETSIZE; ++cpu) {
        if (CPU_ISSET(cpu, &prev)) {
            return false;
        }
    }
    for (int cpu = 0; cpu < bit_limit; ++cpu) {
        if (CPU_ISSET(cpu, &prev)) {
            saved |= (1ULL << cpu);
        }
    }
    if (saved == 0) {
        return false;
    }

    cpu_set_t target{};
    CPU_AND(&target, &prev, &g_perf_mask);
    const int count = CPU_COUNT(&target);
    if (count == 0 || CPU_EQUAL(&target, &prev)) {
        return false;
    }
    if (sched_setaffinity(0, sizeof(target), &target) != 0) {
        return false;
    }
    if (out_prev_mask != nullptr) {
        *out_prev_mask = saved;
    }
    if (label && label[0] != '\0') {
        __android_log_print(
            ANDROID_LOG_INFO,
            "tMLPocketCoreClr",
            "CPU scheduling: pinned thread '%s' (tid=%d) to %d performance cores",
            label,
            static_cast<int>(gettid()),
            count);
    }
    return true;
}

void mobile_launcher::restore_current_thread_affinity(uint64_t prev_mask) {
    if (prev_mask == 0) {
        return;
    }
    cpu_set_t mask{};
    CPU_ZERO(&mask);
    const int bit_limit = std::min<int>(CPU_SETSIZE, 64);
    for (int cpu = 0; cpu < bit_limit; ++cpu) {
        if ((prev_mask & (1ULL << cpu)) != 0) {
            CPU_SET(cpu, &mask);
        }
    }
    if (CPU_COUNT(&mask) > 0) {
        (void)sched_setaffinity(0, sizeof(mask), &mask);
    }
}

extern "C" int tml_pin_background_thread_little(const char* label, int nice_value) {
    return mobile_launcher::pin_current_thread_to_little_cores(label, nice_value) ? 1 : 0;
}

extern "C" int tml_pin_current_thread_performance(const char* label, uint64_t* out_prev_mask) {
    return mobile_launcher::pin_current_thread_to_performance_cores(label, out_prev_mask) ? 1 : 0;
}

extern "C" void tml_restore_current_thread_affinity(uint64_t prev_mask) {
    mobile_launcher::restore_current_thread_affinity(prev_mask);
}
