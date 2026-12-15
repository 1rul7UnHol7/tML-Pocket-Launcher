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
#include <cstdint>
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

bool is_performance_profile() {
    const char* profile = std::getenv("TML_PERFORMANCE_PROFILE");
    const char* legacy_mode = std::getenv("TML_CPU_SCHEDULING");
    return (profile && (std::strcmp(profile, "high") == 0 || std::strcmp(profile, "max") == 0)) ||
           (!profile && legacy_mode && std::strcmp(legacy_mode, "performance") == 0);
}

bool parse_core_list(const char* selection, const cpu_set_t& allowed, cpu_set_t& requested) {
    CPU_ZERO(&requested);
    while (*selection) {
        char* end;
        long id = std::strtol(selection, &end, 10);
        if (end == selection || (*end && *end != ',')) return false;
        if (id >= 0 && id < CPU_SETSIZE && CPU_ISSET(id, &allowed)) CPU_SET(id, &requested);
        selection = *end ? end + 1 : end;
    }
    return CPU_COUNT(&requested) > 0;
}

bool compute_performance_cores(const cpu_set_t& allowed, cpu_set_t& performance, bool log_details) {
    std::array<int, CPU_SETSIZE> scores{};
    if (!read_core_scores(allowed, "cpu_capacity", scores) &&
        !read_core_scores(allowed, "cpufreq/cpuinfo_max_freq", scores)) {
        if (log_details) log_info("CPU scheduling: no complete core topology; keeping system scheduling");
        return false;
    }
    int lowest = INT_MAX;
    int highest = 0;
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (!CPU_ISSET(cpu, &allowed)) continue;
        if (scores[cpu] < lowest) lowest = scores[cpu];
        if (scores[cpu] > highest) highest = scores[cpu];
    }
    // All-big SoCs (e.g. Snapdragon 8 Elite, Dimensity 9300/9400) have no slow LITTLE cluster;
    // pinning above lowest would trap the thread on just 1-2 prime cores and worsen heat/throttling.
    if (highest > 0 && static_cast<long long>(lowest) * 100LL >= static_cast<long long>(highest) * 55LL) {
        if (log_details) log_info("CPU scheduling: all-big topology detected; keeping system scheduling");
        return false;
    }
    // Include both big and prime cores on three-cluster devices.
    CPU_ZERO(&performance);
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (CPU_ISSET(cpu, &allowed) && scores[cpu] > lowest) CPU_SET(cpu, &performance);
    }
    if (CPU_COUNT(&performance) == 0) {
        if (log_details) log_info("CPU scheduling: allowed cores have equal capacity; keeping system scheduling");
        return false;
    }
    return true;
}

}

static void apply_profile() {
    if (!is_performance_profile()) return;
    const char* profile = std::getenv("TML_PERFORMANCE_PROFILE");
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

    cpu_set_t performance;
    if (!compute_performance_cores(allowed, performance, true)) return;
    const int count = CPU_COUNT(&performance);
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
std::atomic<pid_t> active_game_tid{0};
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
    active_game_tid.store(game_tid, std::memory_order_release);
    cpu_set_t allowed{};
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) return;
    const char* selection = std::getenv("TML_GAME_CORES");
    if (!selection || std::strcmp(selection, "profile") == 0) {
        apply_profile();
    } else if (std::strcmp(selection, "system") != 0) {
        cpu_set_t requested{};
        if (parse_core_list(selection, allowed, requested) && apply_mask(requested)) {
            log_info("Applied custom game-thread CPU affinity");
        } else log_warn("Selected cores unavailable; using system scheduling");
    }
    const char* steady = std::getenv("TML_STEADY_CORES");
    const char* cap = std::getenv("TML_GAME_FRAME_RATE_CAP");
    if (!steady || std::strcmp(steady, "1") != 0 || !cap) return;
    if (sched_getaffinity(0, sizeof(baseline), &baseline) != 0) return;
    // Derive economical cores from the post-profile baseline mask so high/max never pulls in LITTLE cores.
    std::array<int, CPU_SETSIZE> scores{};
    if (!read_core_scores(baseline, "cpu_capacity", scores) &&
        !read_core_scores(baseline, "cpufreq/cpuinfo_max_freq", scores)) return;
    int fastest = *std::max_element(scores.begin(), scores.end());
    CPU_ZERO(&economical);
    for (int i = 0; i < CPU_SETSIZE; ++i)
        if (CPU_ISSET(i, &baseline) && scores[i] < fastest) CPU_SET(i, &economical);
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

extern "C" int tml_cpu_pin_loader_thread(std::uint64_t* saved_mask_out) {
    if (saved_mask_out) *saved_mask_out = 0;
    const pid_t self_tid = gettid();
    if (self_tid == active_game_tid.load(std::memory_order_acquire)) return 0;

    const char* selection = std::getenv("TML_GAME_CORES");
    if (selection && std::strcmp(selection, "system") == 0) return 0;

    cpu_set_t allowed{};
    CPU_ZERO(&allowed);
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) return 0;

    cpu_set_t target{};
    if (!selection || std::strcmp(selection, "profile") == 0) {
        if (!is_performance_profile()) return 0;
        if (!compute_performance_cores(allowed, target, false)) return 0;
    } else {
        if (!parse_core_list(selection, allowed, target)) return 0;
    }

    std::uint64_t saved = 0;
    for (int cpu = 0; cpu < 64 && cpu < CPU_SETSIZE; ++cpu) {
        if (CPU_ISSET(cpu, &allowed)) saved |= (1ULL << cpu);
    }
    if (saved == 0) return 0;

    if (sched_setaffinity(0, sizeof(target), &target) != 0) {
        __android_log_print(
            ANDROID_LOG_WARN,
            "tMLPocketCoreClr",
            "CPU scheduling: loader thread %d affinity failed: %s",
            self_tid,
            std::strerror(errno));
        return 0;
    }
    if (saved_mask_out) *saved_mask_out = saved;
    __android_log_print(
        ANDROID_LOG_INFO,
        "tMLPocketCoreClr",
        "CPU scheduling: loader thread %d restricted to %d performance cores",
        self_tid,
        CPU_COUNT(&target));
    return 1;
}

extern "C" void tml_cpu_restore_thread_affinity(std::uint64_t saved_mask) {
    if (saved_mask == 0) return;
    if (gettid() == active_game_tid.load(std::memory_order_acquire)) return;
    cpu_set_t mask{};
    CPU_ZERO(&mask);
    for (int cpu = 0; cpu < 64 && cpu < CPU_SETSIZE; ++cpu) {
        if ((saved_mask & (1ULL << cpu)) != 0) CPU_SET(cpu, &mask);
    }
    if (CPU_COUNT(&mask) > 0) {
        sched_setaffinity(0, sizeof(mask), &mask);
    }
}
