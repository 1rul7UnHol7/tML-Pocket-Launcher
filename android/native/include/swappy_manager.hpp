#pragma once

#include <cstddef>
#include <cstdint>

namespace mobile_launcher {

constexpr std::int32_t kSwappyDefaultTargetFps = 60;
constexpr std::int32_t kSwappyMinTargetFps = 30;
constexpr std::int32_t kSwappyMaxTargetFps = 240;
constexpr std::uint64_t kSwappyMinValidRefreshNs = 2'000'000ULL;    // 500 Hz
constexpr std::uint64_t kSwappyMaxValidRefreshNs = 100'000'000ULL;  // 10 Hz
constexpr std::uint64_t kSwappyMaxAutoSwapIntervalNs = 33'333'333ULL;

inline constexpr std::int32_t swappy_clamp_target_fps(std::int32_t fps) {
    if (fps <= 0) {
        return kSwappyDefaultTargetFps;
    }
    if (fps < kSwappyMinTargetFps) {
        return kSwappyMinTargetFps;
    }
    if (fps > kSwappyMaxTargetFps) {
        return kSwappyMaxTargetFps;
    }
    return fps;
}

inline constexpr bool swappy_is_valid_refresh_period_ns(std::uint64_t period_ns) {
    return period_ns >= kSwappyMinValidRefreshNs && period_ns <= kSwappyMaxValidRefreshNs;
}

inline constexpr bool swappy_is_disabled_env_value(const char* value) {
    if (value == nullptr || value[0] == '\0') {
        return false;
    }
    if (value[0] == '0' && value[1] == '\0') {
        return true;
    }
    auto eq_ignore_case = [](const char* a, const char* b) constexpr -> bool {
        while (*a != '\0' && *b != '\0') {
            char ca = (*a >= 'A' && *a <= 'Z') ? static_cast<char>(*a - 'A' + 'a') : *a;
            char cb = (*b >= 'A' && *b <= 'Z') ? static_cast<char>(*b - 'A' + 'a') : *b;
            if (ca != cb) {
                return false;
            }
            ++a;
            ++b;
        }
        return *a == '\0' && *b == '\0';
    };
    return eq_ignore_case(value, "false") || eq_ignore_case(value, "off");
}

// Snap a requested FPS onto a clean integer display interval (e.g. 120/90/60/45/40/30 Hz)
// given the active refresh period and optional device-supported refresh periods.
inline std::uint64_t swappy_compute_clean_swap_interval_ns(
    std::int32_t target_fps,
    std::uint64_t active_refresh_ns,
    const std::uint64_t* supported_refresh_ns,
    std::size_t supported_count) {
    const std::int32_t clamped_fps = swappy_clamp_target_fps(target_fps);
    const std::uint64_t desired_ns =
        (1'000'000'000ULL + static_cast<std::uint64_t>(clamped_fps) / 2ULL) /
        static_cast<std::uint64_t>(clamped_fps);

    std::uint64_t min_period_ns = 0;
    std::uint64_t best_candidate_ns = 0;
    std::uint64_t best_diff_ns = UINT64_MAX;
    std::uint64_t best_multiplier = UINT64_MAX;

    auto consider_period = [&](std::uint64_t period_ns) {
        if (!swappy_is_valid_refresh_period_ns(period_ns)) {
            return;
        }
        if (min_period_ns == 0 || period_ns < min_period_ns) {
            min_period_ns = period_ns;
        }
        std::uint64_t multiplier = (desired_ns + period_ns / 2ULL) / period_ns;
        if (multiplier < 1ULL) {
            multiplier = 1ULL;
        }
        const std::uint64_t candidate_ns = multiplier * period_ns;
        const std::uint64_t diff_ns =
            candidate_ns >= desired_ns ? (candidate_ns - desired_ns) : (desired_ns - candidate_ns);
        if (diff_ns < best_diff_ns || (diff_ns == best_diff_ns && multiplier < best_multiplier)) {
            best_diff_ns = diff_ns;
            best_candidate_ns = candidate_ns;
            best_multiplier = multiplier;
        }
    };

    if (supported_refresh_ns != nullptr) {
        for (std::size_t i = 0; i < supported_count; ++i) {
            consider_period(supported_refresh_ns[i]);
        }
    }
    consider_period(active_refresh_ns);

    if (min_period_ns == 0) {
        return desired_ns;
    }
    if (desired_ns < min_period_ns) {
        return min_period_ns;
    }
    // Accept exact/near-integer display multiples within 5% tolerance (handles 59.94/119.88 Hz).
    if (best_candidate_ns > 0 && best_diff_ns * 20ULL <= desired_ns) {
        return best_candidate_ns;
    }
    return desired_ns;
}

}  // namespace mobile_launcher

extern "C" {

void rs_perf_swappy_set_target_fps(std::int32_t fps);
bool rs_perf_swappy_is_active();
void rs_perf_swappy_set_paused(bool paused);
void rs_perf_swappy_request_reset();
void rs_perf_swappy_reset_for_activity();
void rs_perf_swappy_shutdown();

// Dynamic entry points resolved via dlsym from libSDL3.so (avoids circular DT_NEEDED).
int tml_swappy_is_enabled_config();
void tml_swappy_vk_determine_device_extensions(
    void* physical_device,
    std::uint32_t available_extension_count,
    void* available_extensions,
    std::uint32_t* required_extension_count,
    char** required_extensions);
void tml_swappy_vk_set_queue_family_index(
    void* device,
    void* queue,
    std::uint32_t queue_family_index);
int tml_swappy_vk_init_swapchain(
    void* physical_device,
    void* device,
    std::uint64_t swapchain,
    void* native_window);
int tml_swappy_vk_queue_present(void* queue, const void* present_info);
void tml_swappy_vk_destroy_swapchain(void* device, std::uint64_t swapchain);
void tml_swappy_vk_destroy_device(void* device);

int tml_swappy_gl_init(void* native_window);
int tml_swappy_gl_swap(void* egl_display, void* egl_surface, void* native_window);
void tml_swappy_gl_set_bypassed(int bypassed);
void tml_swappy_gl_destroy();

}

namespace mobile_launcher {

inline void swappy_set_target_fps(std::int32_t fps) {
    rs_perf_swappy_set_target_fps(fps);
}
inline bool swappy_is_active() {
    return rs_perf_swappy_is_active();
}
inline void swappy_set_paused(bool paused) {
    rs_perf_swappy_set_paused(paused);
}
inline void swappy_request_reset() {
    rs_perf_swappy_request_reset();
}
inline void swappy_reset_for_activity() {
    rs_perf_swappy_reset_for_activity();
}
inline void swappy_shutdown() {
    rs_perf_swappy_shutdown();
}

}  // namespace mobile_launcher
