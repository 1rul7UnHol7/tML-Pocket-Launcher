#pragma once

#include <cstdint>

namespace mobile_launcher {

constexpr std::int32_t kThermalPressureNormal = 0;
constexpr std::int32_t kThermalPressureWarm = 1;
constexpr std::int32_t kThermalPressureThrottling = 2;

constexpr std::int64_t kDefaultTargetWorkDurationNanos = 16'666'667LL;
constexpr std::int64_t kMinTargetWorkDurationNanos = 4'000'000LL;
constexpr std::int64_t kMaxTargetWorkDurationNanos = 100'000'000LL;
constexpr std::int64_t kMaxValidActualWorkDurationNanos = 2'000'000'000LL;

inline constexpr std::int64_t adpf_clamp_target_duration_nanos(std::int64_t target_nanos) {
    if (target_nanos <= 0) {
        return kDefaultTargetWorkDurationNanos;
    }
    if (target_nanos < kMinTargetWorkDurationNanos) {
        return kMinTargetWorkDurationNanos;
    }
    if (target_nanos > kMaxTargetWorkDurationNanos) {
        return kMaxTargetWorkDurationNanos;
    }
    return target_nanos;
}

inline constexpr bool adpf_is_valid_actual_duration_nanos(std::int64_t actual_nanos) {
    return actual_nanos > 0 && actual_nanos <= kMaxValidActualWorkDurationNanos;
}

inline constexpr std::int32_t adpf_clamp_thermal_pressure(std::int32_t pressure_level) {
    if (pressure_level <= kThermalPressureNormal) {
        return kThermalPressureNormal;
    }
    if (pressure_level >= kThermalPressureThrottling) {
        return kThermalPressureThrottling;
    }
    return pressure_level;
}

}  // namespace mobile_launcher

extern "C" {
void rs_perf_adpf_set_paused(bool paused);
void rs_perf_adpf_report_frame_work(std::int64_t target_duration_nanos, std::int64_t actual_duration_nanos);
void rs_perf_adpf_update_thermal_state(std::int32_t pressure_level, float headroom);
std::int32_t rs_perf_adpf_get_thermal_pressure();
float rs_perf_adpf_get_thermal_headroom();
void rs_perf_adpf_shutdown();
}

namespace mobile_launcher {

inline void adpf_set_paused(bool paused) {
    rs_perf_adpf_set_paused(paused);
}
inline void adpf_report_frame_work(std::int64_t target_duration_nanos, std::int64_t actual_duration_nanos) {
    rs_perf_adpf_report_frame_work(target_duration_nanos, actual_duration_nanos);
}
inline void adpf_update_thermal_state(std::int32_t pressure_level, float headroom) {
    rs_perf_adpf_update_thermal_state(pressure_level, headroom);
}
inline std::int32_t adpf_get_thermal_pressure() {
    return rs_perf_adpf_get_thermal_pressure();
}
inline float adpf_get_thermal_headroom() {
    return rs_perf_adpf_get_thermal_headroom();
}
inline void adpf_shutdown() {
    rs_perf_adpf_shutdown();
}

// Internal API 31-32 Java PerformanceHintManager fallback implemented in android_bridge.cpp.
int adpf_java_report_frame_work(
    std::int32_t tid,
    std::int64_t target_duration_nanos,
    std::int64_t actual_duration_nanos);

}  // namespace mobile_launcher
