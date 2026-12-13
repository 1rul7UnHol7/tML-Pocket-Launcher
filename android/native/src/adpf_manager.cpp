#include "adpf_manager.hpp"

#include <atomic>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <mutex>

#include <android/api-level.h>
#include <dlfcn.h>
#include <sched.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#include "logger.hpp"

namespace mobile_launcher {

namespace {

struct APerformanceHintManager;
struct APerformanceHintSession;
struct AWorkDuration;

using GetManagerFn = APerformanceHintManager* (*)();
using CreateSessionFn = APerformanceHintSession* (*)(
    APerformanceHintManager*,
    const std::int32_t*,
    std::size_t,
    std::int64_t);
using UpdateTargetFn = int (*)(APerformanceHintSession*, std::int64_t);
using ReportActualFn = int (*)(APerformanceHintSession*, std::int64_t);
using ReportActual2Fn = int (*)(APerformanceHintSession*, AWorkDuration*);
using WorkDurationCreateFn = AWorkDuration* (*)();
using WorkDurationReleaseFn = void (*)(AWorkDuration*);
using WorkDurationSetNsFn = void (*)(AWorkDuration*, std::int64_t);
using CloseSessionFn = void (*)(APerformanceHintSession*);
using SetThreadsFn = int (*)(APerformanceHintSession*, const pid_t*, std::size_t);
using GetPreferredRateFn = std::int64_t (*)(APerformanceHintManager*);

enum class AdpfBackend : std::int32_t {
    Uninitialized = 0,
    Unavailable = 1,
    Ndk = 2,
    JavaFallback = 3,
};

struct AdpfState {
    std::mutex mutex;
    AdpfBackend backend = AdpfBackend::Uninitialized;
    void* android_lib = nullptr;
    GetManagerFn get_manager = nullptr;
    CreateSessionFn create_session = nullptr;
    UpdateTargetFn update_target = nullptr;
    ReportActualFn report_actual = nullptr;
    ReportActual2Fn report_actual2 = nullptr;
    WorkDurationCreateFn wd_create = nullptr;
    WorkDurationReleaseFn wd_release = nullptr;
    WorkDurationSetNsFn wd_set_start = nullptr;
    WorkDurationSetNsFn wd_set_total = nullptr;
    WorkDurationSetNsFn wd_set_cpu = nullptr;
    WorkDurationSetNsFn wd_set_gpu = nullptr;
    CloseSessionFn close_session = nullptr;
    SetThreadsFn set_threads = nullptr;
    GetPreferredRateFn get_preferred_rate = nullptr;

    APerformanceHintManager* manager = nullptr;
    APerformanceHintSession* session = nullptr;
    AWorkDuration* work_duration = nullptr;
    std::int64_t preferred_rate_nanos = 0;
    std::int32_t session_tid = 0;
    std::int64_t target_nanos = 0;
    std::int64_t failed_target_nanos = 0;
    std::int32_t target_scale_pct = 100;
    bool logged_report_error = false;
};

std::int32_t read_profile_target_scale_pct() {
    const char* profile = std::getenv("TML_PERFORMANCE_PROFILE");
    if (profile == nullptr || profile[0] == '\0') {
        return 100;
    }
    if (std::strcmp(profile, "power-saving") == 0) return 115;
    if (std::strcmp(profile, "high") == 0) return 92;
    if (std::strcmp(profile, "max") == 0) return 85;
    return 100;
}

AdpfState g_state;
std::atomic<bool> g_paused{false};
std::atomic<bool> g_unavailable{false};
std::atomic<std::int32_t> g_thermal_pressure{kThermalPressureNormal};
std::atomic<float> g_thermal_headroom{std::numeric_limits<float>::quiet_NaN()};

// Lock-free fast-path mirror for steady-state per-frame NDK reporting & throttled Java fallback.
std::atomic<std::int32_t> g_fast_backend{static_cast<std::int32_t>(AdpfBackend::Uninitialized)};
std::atomic<std::int32_t> g_fast_scale_pct{100};
std::atomic<std::int32_t> g_fast_tid{0};
std::atomic<std::int64_t> g_fast_target_nanos{0};
std::atomic<APerformanceHintSession*> g_fast_session{nullptr};
std::atomic<ReportActualFn> g_fast_report_actual{nullptr};
std::atomic<ReportActual2Fn> g_fast_report_actual2{nullptr};
std::atomic<AWorkDuration*> g_fast_work_duration{nullptr};
std::atomic<WorkDurationSetNsFn> g_fast_wd_set_start{nullptr};
std::atomic<WorkDurationSetNsFn> g_fast_wd_set_total{nullptr};
std::atomic<WorkDurationSetNsFn> g_fast_wd_set_cpu{nullptr};
std::atomic<WorkDurationSetNsFn> g_fast_wd_set_gpu{nullptr};
std::atomic<std::int64_t> g_fast_preferred_rate_nanos{0};
std::atomic<std::int32_t> g_ndk_in_flight{0};

constexpr std::int32_t kJavaFallbackReportStride = 4;
constexpr std::int64_t kMaxPreferredRateNanos = 100'000'000LL;

std::int64_t monotonic_now_nanos() {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return static_cast<std::int64_t>(ts.tv_sec) * 1'000'000'000LL + static_cast<std::int64_t>(ts.tv_nsec);
}

int report_ndk_duration(
    APerformanceHintSession* session,
    std::int64_t actual_nanos,
    std::int64_t now_nanos,
    ReportActualFn report_v1,
    ReportActual2Fn report_v2,
    AWorkDuration* wd,
    WorkDurationSetNsFn set_start,
    WorkDurationSetNsFn set_total,
    WorkDurationSetNsFn set_cpu,
    WorkDurationSetNsFn set_gpu) {
    if (report_v2 != nullptr && wd != nullptr && set_start != nullptr &&
        set_total != nullptr && set_cpu != nullptr && set_gpu != nullptr) {
        const std::int64_t start_ns = (now_nanos > actual_nanos) ? (now_nanos - actual_nanos) : 1LL;
        set_start(wd, start_ns);
        set_total(wd, actual_nanos);
        set_cpu(wd, actual_nanos);
        set_gpu(wd, 0);
        const int rc2 = report_v2(session, wd);
        if (rc2 == 0) {
            return 0;
        }
        // If HAL rejects v2 reporting, fall back cleanly to v1 for this and subsequent frames.
        g_fast_report_actual2.store(nullptr, std::memory_order_release);
    }
    return report_v1 != nullptr ? report_v1(session, actual_nanos) : -1;
}

bool is_disabled_by_env() {
    const char* value = std::getenv("TML_PERF_ADPF");
    if (value == nullptr || value[0] == '\0') {
        return false;
    }
    return std::strcmp(value, "0") == 0 ||
        std::strcmp(value, "false") == 0 ||
        std::strcmp(value, "FALSE") == 0;
}

void log_info_fmt(const char* fmt, ...) {
    char buffer[256];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(buffer, sizeof(buffer), fmt, args);
    va_end(args);
    log_info(buffer);
}

void log_warn_fmt(const char* fmt, ...) {
    char buffer[256];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(buffer, sizeof(buffer), fmt, args);
    va_end(args);
    log_warn(buffer);
}

void close_ndk_session_locked() {
    g_fast_session.store(nullptr, std::memory_order_release);
    g_fast_tid.store(0, std::memory_order_release);
    g_fast_target_nanos.store(0, std::memory_order_release);
    while (g_ndk_in_flight.load(std::memory_order_acquire) > 0) {
        sched_yield();
    }
    if (g_state.session != nullptr && g_state.close_session != nullptr) {
        g_state.close_session(g_state.session);
    }
    g_state.session = nullptr;
    g_state.session_tid = 0;
    g_state.target_nanos = 0;
    g_state.logged_report_error = false;
}

void publish_fast_ndk_state_locked() {
    g_fast_report_actual.store(g_state.report_actual, std::memory_order_relaxed);
    g_fast_wd_set_start.store(g_state.wd_set_start, std::memory_order_relaxed);
    g_fast_wd_set_total.store(g_state.wd_set_total, std::memory_order_relaxed);
    g_fast_wd_set_cpu.store(g_state.wd_set_cpu, std::memory_order_relaxed);
    g_fast_wd_set_gpu.store(g_state.wd_set_gpu, std::memory_order_relaxed);
    g_fast_work_duration.store(g_state.work_duration, std::memory_order_relaxed);
    g_fast_report_actual2.store(
        g_state.work_duration != nullptr ? g_state.report_actual2 : nullptr,
        std::memory_order_relaxed);
    g_fast_preferred_rate_nanos.store(g_state.preferred_rate_nanos, std::memory_order_relaxed);
    g_fast_tid.store(g_state.session_tid, std::memory_order_relaxed);
    g_fast_target_nanos.store(g_state.target_nanos, std::memory_order_relaxed);
    g_fast_session.store(g_state.session, std::memory_order_release);
}

void ensure_initialized_locked() {
    if (g_state.backend != AdpfBackend::Uninitialized) {
        return;
    }

    g_state.target_scale_pct = read_profile_target_scale_pct();
    g_fast_scale_pct.store(g_state.target_scale_pct, std::memory_order_release);

    if (is_disabled_by_env()) {
        g_state.backend = AdpfBackend::Unavailable;
        g_fast_backend.store(static_cast<std::int32_t>(AdpfBackend::Unavailable), std::memory_order_release);
        g_unavailable.store(true, std::memory_order_release);
        log_info("ADPF: disabled via TML_PERF_ADPF=0");
        return;
    }

    const int api_level = android_get_device_api_level();
    if (api_level < 31) {
        g_state.backend = AdpfBackend::Unavailable;
        g_fast_backend.store(static_cast<std::int32_t>(AdpfBackend::Unavailable), std::memory_order_release);
        g_unavailable.store(true, std::memory_order_release);
        log_info_fmt("ADPF: unavailable on API %d (< 31); using clean no-op", api_level);
        return;
    }

    if (api_level >= 33) {
        if (g_state.android_lib == nullptr) {
            g_state.android_lib = dlopen("libandroid.so", RTLD_NOW | RTLD_NOLOAD);
            if (g_state.android_lib == nullptr) {
                g_state.android_lib = dlopen("libandroid.so", RTLD_NOW);
            }
        }
        if (g_state.android_lib != nullptr) {
            g_state.get_manager = reinterpret_cast<GetManagerFn>(
                dlsym(g_state.android_lib, "APerformanceHint_getManager"));
            g_state.create_session = reinterpret_cast<CreateSessionFn>(
                dlsym(g_state.android_lib, "APerformanceHint_createSession"));
            g_state.update_target = reinterpret_cast<UpdateTargetFn>(
                dlsym(g_state.android_lib, "APerformanceHint_updateTargetWorkDuration"));
            g_state.report_actual = reinterpret_cast<ReportActualFn>(
                dlsym(g_state.android_lib, "APerformanceHint_reportActualWorkDuration"));
            g_state.close_session = reinterpret_cast<CloseSessionFn>(
                dlsym(g_state.android_lib, "APerformanceHint_closeSession"));
            g_state.set_threads = reinterpret_cast<SetThreadsFn>(
                dlsym(g_state.android_lib, "APerformanceHint_setThreads"));
            g_state.get_preferred_rate = reinterpret_cast<GetPreferredRateFn>(
                dlsym(g_state.android_lib, "APerformanceHint_getPreferredUpdateRateNanos"));
            if (api_level >= 35) {
                g_state.report_actual2 = reinterpret_cast<ReportActual2Fn>(
                    dlsym(g_state.android_lib, "APerformanceHint_reportActualWorkDuration2"));
                g_state.wd_create = reinterpret_cast<WorkDurationCreateFn>(
                    dlsym(g_state.android_lib, "AWorkDuration_create"));
                g_state.wd_release = reinterpret_cast<WorkDurationReleaseFn>(
                    dlsym(g_state.android_lib, "AWorkDuration_release"));
                g_state.wd_set_start = reinterpret_cast<WorkDurationSetNsFn>(
                    dlsym(g_state.android_lib, "AWorkDuration_setWorkPeriodStartTimestampNanos"));
                g_state.wd_set_total = reinterpret_cast<WorkDurationSetNsFn>(
                    dlsym(g_state.android_lib, "AWorkDuration_setActualTotalDurationNanos"));
                g_state.wd_set_cpu = reinterpret_cast<WorkDurationSetNsFn>(
                    dlsym(g_state.android_lib, "AWorkDuration_setActualCpuDurationNanos"));
                g_state.wd_set_gpu = reinterpret_cast<WorkDurationSetNsFn>(
                    dlsym(g_state.android_lib, "AWorkDuration_setActualGpuDurationNanos"));
            }

            if (g_state.get_manager != nullptr &&
                g_state.create_session != nullptr &&
                g_state.update_target != nullptr &&
                g_state.report_actual != nullptr &&
                g_state.close_session != nullptr) {
                g_state.manager = g_state.get_manager();
                if (g_state.manager != nullptr) {
                    const std::int64_t preferred_rate = g_state.get_preferred_rate != nullptr
                        ? g_state.get_preferred_rate(g_state.manager)
                        : -1;
                    g_state.preferred_rate_nanos = (preferred_rate > 0)
                        ? (preferred_rate > kMaxPreferredRateNanos ? kMaxPreferredRateNanos : preferred_rate)
                        : 0;
                    if (g_state.report_actual2 != nullptr &&
                        g_state.wd_create != nullptr &&
                        g_state.wd_release != nullptr &&
                        g_state.wd_set_start != nullptr &&
                        g_state.wd_set_total != nullptr &&
                        g_state.wd_set_cpu != nullptr &&
                        g_state.wd_set_gpu != nullptr) {
                        g_state.work_duration = g_state.wd_create();
                    }
                    g_state.backend = AdpfBackend::Ndk;
                    g_fast_backend.store(static_cast<std::int32_t>(AdpfBackend::Ndk), std::memory_order_release);
                    log_info_fmt(
                        "ADPF: NDK APerformanceHint initialized (api=%d, preferredUpdateRateNs=%lld, setThreads=%d, workDurationV2=%d)",
                        api_level,
                        static_cast<long long>(preferred_rate),
                        g_state.set_threads != nullptr ? 1 : 0,
                        g_state.work_duration != nullptr ? 1 : 0);
                    return;
                }
            }
        }
    }

    // API 31-32 (or API 33+ without NDK manager): fall back to Java PerformanceHintManager.
    g_state.backend = AdpfBackend::JavaFallback;
    g_fast_backend.store(static_cast<std::int32_t>(AdpfBackend::JavaFallback), std::memory_order_release);
    log_info_fmt("ADPF: using Java PerformanceHintManager fallback (api=%d)", api_level);
}

}  // namespace

void adpf_set_paused(bool paused) {
    g_paused.store(paused, std::memory_order_relaxed);
}

void adpf_report_frame_work(std::int64_t target_duration_nanos, std::int64_t actual_duration_nanos) {
    if (g_paused.load(std::memory_order_relaxed) ||
        g_unavailable.load(std::memory_order_acquire)) {
        return;
    }
    if (!adpf_is_valid_actual_duration_nanos(actual_duration_nanos)) {
        return;
    }

    std::int64_t clamped_target = adpf_clamp_target_duration_nanos(target_duration_nanos);
    thread_local const std::int32_t tid = static_cast<std::int32_t>(gettid());

    const auto fast_backend = static_cast<AdpfBackend>(g_fast_backend.load(std::memory_order_acquire));
    if (fast_backend == AdpfBackend::Ndk) {
        const std::int32_t scale_pct = g_fast_scale_pct.load(std::memory_order_relaxed);
        const std::int64_t scaled_target = (scale_pct != 100)
            ? adpf_clamp_target_duration_nanos((clamped_target * static_cast<std::int64_t>(scale_pct)) / 100LL)
            : clamped_target;
        if (g_fast_tid.load(std::memory_order_relaxed) == tid &&
            g_fast_target_nanos.load(std::memory_order_relaxed) == scaled_target) {
            thread_local std::int64_t ndk_last_report_ns = 0;
            thread_local std::int64_t ndk_peak_actual_ns = 0;
            if (actual_duration_nanos > ndk_peak_actual_ns) {
                ndk_peak_actual_ns = actual_duration_nanos;
            }
            const std::int64_t min_interval_ns = g_fast_preferred_rate_nanos.load(std::memory_order_relaxed);
            const std::int64_t now_ns = monotonic_now_nanos();
            if (min_interval_ns > 0 &&
                ndk_last_report_ns > 0 &&
                now_ns > ndk_last_report_ns &&
                (now_ns - ndk_last_report_ns) < min_interval_ns &&
                actual_duration_nanos < scaled_target) {
                return;
            }
            const std::int64_t report_ns = ndk_peak_actual_ns;
            ndk_peak_actual_ns = 0;
            if (now_ns > 0) {
                ndk_last_report_ns = now_ns;
            }
            g_ndk_in_flight.fetch_add(1, std::memory_order_acq_rel);
            APerformanceHintSession* session = g_fast_session.load(std::memory_order_acquire);
            ReportActualFn report = g_fast_report_actual.load(std::memory_order_relaxed);
            if (session != nullptr && report != nullptr) {
                (void)report_ndk_duration(
                    session,
                    report_ns,
                    now_ns,
                    report,
                    g_fast_report_actual2.load(std::memory_order_acquire),
                    g_fast_work_duration.load(std::memory_order_relaxed),
                    g_fast_wd_set_start.load(std::memory_order_relaxed),
                    g_fast_wd_set_total.load(std::memory_order_relaxed),
                    g_fast_wd_set_cpu.load(std::memory_order_relaxed),
                    g_fast_wd_set_gpu.load(std::memory_order_relaxed));
                g_ndk_in_flight.fetch_sub(1, std::memory_order_release);
                return;
            }
            g_ndk_in_flight.fetch_sub(1, std::memory_order_release);
        }
    } else if (fast_backend == AdpfBackend::JavaFallback) {
        const std::int32_t scale_pct = g_fast_scale_pct.load(std::memory_order_relaxed);
        if (scale_pct != 100) {
            clamped_target = adpf_clamp_target_duration_nanos(
                (clamped_target * static_cast<std::int64_t>(scale_pct)) / 100LL);
        }
        thread_local std::int32_t java_stride_counter = 0;
        thread_local std::int64_t java_peak_actual = 0;
        thread_local std::int64_t java_last_target = 0;
        if (actual_duration_nanos > java_peak_actual) {
            java_peak_actual = actual_duration_nanos;
        }
        ++java_stride_counter;
        if (java_last_target == clamped_target && java_stride_counter < kJavaFallbackReportStride) {
            return;
        }
        const std::int64_t report_actual_ns = java_peak_actual;
        java_stride_counter = 0;
        java_peak_actual = 0;
        java_last_target = clamped_target;

        const int rc = adpf_java_report_frame_work(tid, clamped_target, report_actual_ns);
        if (rc < 0) {
            std::lock_guard lock(g_state.mutex);
            if (g_state.backend == AdpfBackend::JavaFallback) {
                g_state.backend = AdpfBackend::Unavailable;
                g_fast_backend.store(static_cast<std::int32_t>(AdpfBackend::Unavailable), std::memory_order_release);
                g_unavailable.store(true, std::memory_order_release);
                log_info("ADPF: Java PerformanceHintManager unsupported on this device; disabling");
            }
        }
        return;
    }

    bool use_java_fallback = false;
    {
        std::lock_guard lock(g_state.mutex);
        ensure_initialized_locked();

        if (g_state.backend == AdpfBackend::Unavailable) {
            return;
        }

        if (g_state.target_scale_pct != 100) {
            clamped_target = adpf_clamp_target_duration_nanos(
                (clamped_target * static_cast<std::int64_t>(g_state.target_scale_pct)) / 100LL);
        }

        if (g_state.backend == AdpfBackend::JavaFallback) {
            use_java_fallback = true;
        } else if (g_state.backend == AdpfBackend::Ndk) {
            if (g_state.session == nullptr) {
                g_state.session = g_state.create_session(g_state.manager, &tid, 1, clamped_target);
                if (g_state.session == nullptr) {
                    log_warn_fmt(
                        "ADPF: APerformanceHint_createSession returned null (tid=%d, targetNs=%lld); disabling",
                        tid,
                        static_cast<long long>(clamped_target));
                    g_state.backend = AdpfBackend::Unavailable;
                    g_unavailable.store(true, std::memory_order_release);
                    return;
                }
                g_state.session_tid = tid;
                g_state.target_nanos = clamped_target;
                log_info_fmt(
                    "ADPF: NDK hint session created (tid=%d, targetNs=%lld)",
                    tid,
                    static_cast<long long>(clamped_target));
            } else if (g_state.session_tid != tid) {
                bool updated = false;
                if (g_state.set_threads != nullptr) {
                    const pid_t new_tid = static_cast<pid_t>(tid);
                    if (g_state.set_threads(g_state.session, &new_tid, 1) == 0) {
                        g_state.session_tid = tid;
                        updated = true;
                        log_info_fmt("ADPF: updated NDK hint session thread (tid=%d)", tid);
                    }
                }
                if (!updated) {
                    close_ndk_session_locked();
                    g_state.session = g_state.create_session(g_state.manager, &tid, 1, clamped_target);
                    if (g_state.session == nullptr) {
                        log_warn_fmt("ADPF: failed to recreate session for tid=%d; disabling", tid);
                        g_state.backend = AdpfBackend::Unavailable;
                        g_unavailable.store(true, std::memory_order_release);
                        return;
                    }
                    g_state.session_tid = tid;
                    g_state.target_nanos = clamped_target;
                    log_info_fmt(
                        "ADPF: recreated NDK hint session (tid=%d, targetNs=%lld)",
                        tid,
                        static_cast<long long>(clamped_target));
                }
            }

            if (g_state.target_nanos != clamped_target && g_state.failed_target_nanos != clamped_target) {
                const int rc = g_state.update_target(g_state.session, clamped_target);
                if (rc == 0) {
                    log_info_fmt(
                        "ADPF: target duration updated (%lld -> %lld ns)",
                        static_cast<long long>(g_state.target_nanos),
                        static_cast<long long>(clamped_target));
                    g_state.target_nanos = clamped_target;
                    g_state.failed_target_nanos = 0;
                } else {
                    g_state.failed_target_nanos = clamped_target;
                }
            }

            const int rc = report_ndk_duration(
                g_state.session,
                actual_duration_nanos,
                monotonic_now_nanos(),
                g_state.report_actual,
                g_state.report_actual2,
                g_state.work_duration,
                g_state.wd_set_start,
                g_state.wd_set_total,
                g_state.wd_set_cpu,
                g_state.wd_set_gpu);
            if (rc != 0 && !g_state.logged_report_error) {
                g_state.logged_report_error = true;
                log_warn_fmt("ADPF: reportActualWorkDuration failed (rc=%d)", rc);
            }
            publish_fast_ndk_state_locked();
            return;
        }
    }

    if (use_java_fallback) {
        const int rc = adpf_java_report_frame_work(tid, clamped_target, actual_duration_nanos);
        if (rc < 0) {
            std::lock_guard lock(g_state.mutex);
            if (g_state.backend == AdpfBackend::JavaFallback) {
                g_state.backend = AdpfBackend::Unavailable;
                g_unavailable.store(true, std::memory_order_release);
                log_info("ADPF: Java PerformanceHintManager unsupported on this device; disabling");
            }
        }
    }
}

void adpf_update_thermal_state(std::int32_t pressure_level, float headroom) {
    g_thermal_pressure.store(
        adpf_clamp_thermal_pressure(pressure_level),
        std::memory_order_relaxed);
    const float sanitized = (std::isfinite(headroom) && headroom >= 0.0f)
        ? headroom
        : std::numeric_limits<float>::quiet_NaN();
    g_thermal_headroom.store(sanitized, std::memory_order_relaxed);
}

std::int32_t adpf_get_thermal_pressure() {
    return g_thermal_pressure.load(std::memory_order_relaxed);
}

float adpf_get_thermal_headroom() {
    return g_thermal_headroom.load(std::memory_order_relaxed);
}

void adpf_shutdown() {
    g_paused.store(false, std::memory_order_relaxed);
    g_thermal_pressure.store(kThermalPressureNormal, std::memory_order_relaxed);
    g_thermal_headroom.store(
        std::numeric_limits<float>::quiet_NaN(),
        std::memory_order_relaxed);

    std::lock_guard lock(g_state.mutex);
    g_fast_backend.store(static_cast<std::int32_t>(AdpfBackend::Uninitialized), std::memory_order_release);
    close_ndk_session_locked();
    g_unavailable.store(false, std::memory_order_release);
    if (g_state.backend != AdpfBackend::Uninitialized) {
        g_state.backend = AdpfBackend::Uninitialized;
    }
}

}  // namespace mobile_launcher
