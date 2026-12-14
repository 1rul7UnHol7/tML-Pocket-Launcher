#include "swappy_manager.hpp"

#include <atomic>
#include <bit>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <vector>

#include <EGL/egl.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <jni.h>
#include <swappy/swappyGL.h>
#include <swappy/swappyGL_extra.h>
#include <swappy/swappyVk.h>

#include "android_bridge.hpp"
#include "jni_entry.hpp"
#include "logger.hpp"

static_assert(sizeof(VkSwapchainKHR) == sizeof(std::uint64_t));

namespace mobile_launcher {

namespace {

std::mutex g_swappy_mutex;
std::atomic<bool> g_any_swappy_active{false};
std::atomic<bool> g_shutting_down{false};
std::atomic<bool> g_paused{false};
std::atomic<std::int32_t> g_target_fps{kSwappyDefaultTargetFps};
std::atomic<bool> g_vk_interval_dirty{false};
std::atomic<bool> g_gl_interval_dirty{false};
std::atomic<bool> g_vk_reset_requested{false};
std::atomic<bool> g_gl_reset_requested{false};

bool g_vk_active = false;
VkDevice g_vk_device = VK_NULL_HANDLE;
VkSwapchainKHR g_vk_swapchain = VK_NULL_HANDLE;
ANativeWindow* g_vk_window = nullptr;
std::uint64_t g_vk_refresh_ns = 0;
std::vector<std::uint64_t> g_vk_supported_refresh_ns;
std::uint64_t g_vk_applied_swap_ns = 0;
std::int32_t g_vk_applied_vrr_fps = 0;

constexpr int kGlMaxConsecutiveFailures = 3;
bool g_gl_active = false;
bool g_gl_swap_failed = false;
std::atomic<int> g_gl_consecutive_failures{0};
std::atomic<bool> g_gl_bypassed{false};
bool g_gl_unavailable = false;
ANativeWindow* g_gl_window = nullptr;
std::atomic<bool> g_gl_ready_fast{false};
std::atomic<ANativeWindow*> g_gl_window_fast{nullptr};
std::uint64_t g_gl_refresh_ns = 0;
std::vector<std::uint64_t> g_gl_supported_refresh_ns;
std::uint64_t g_gl_applied_swap_ns = 0;

void log_info_fmt(const char* fmt, ...) {
    char buffer[256];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(buffer, sizeof(buffer), fmt, args);
    va_end(args);
    log_info(buffer);
}

void log_error_fmt(const char* fmt, ...) {
    char buffer[256];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(buffer, sizeof(buffer), fmt, args);
    va_end(args);
    log_error(buffer);
}

// Wave 9 #20: Seamless Android VRR frame-rate hinting (API 30+ / 31+ FIXED_SOURCE).
// Hints exact target FPS to LTPO / 90 / 120 / 144 Hz panels to eliminate 3:2 judder and
// reduce display controller heat without jarring mode switches.
void apply_vrr_frame_rate_hint(ANativeWindow* window, std::int32_t fps) {
    if (window == nullptr) {
        return;
    }
    static int vrr_enabled = -1;
    if (vrr_enabled < 0) {
        const char* env = std::getenv("TML_VRR_HINT");
        // Opt-in only: forcing FIXED_SOURCE 60Hz on 120Hz LTPO panels halves vsync granularity
        // (16.67ms vs 8.33ms), turning minor 17ms frames into 60->30 FPS half-vsync cliffs.
        vrr_enabled = (env != nullptr && std::strcmp(env, "1") == 0) ? 1 : 0;
    }
    if (!vrr_enabled) {
        return;
    }

    using SetFrameRateWithStrategyFn = int32_t (*)(ANativeWindow*, float, int8_t, int8_t);
    using SetFrameRateFn = int32_t (*)(ANativeWindow*, float, int8_t);
    static SetFrameRateWithStrategyFn pfn_v31 = nullptr;
    static SetFrameRateFn pfn_v30 = nullptr;
    static bool resolved = false;
    if (!resolved) {
        resolved = true;
        pfn_v31 = reinterpret_cast<SetFrameRateWithStrategyFn>(
            dlsym(RTLD_DEFAULT, "ANativeWindow_setFrameRateWithChangeStrategy"));
        pfn_v30 = reinterpret_cast<SetFrameRateFn>(
            dlsym(RTLD_DEFAULT, "ANativeWindow_setFrameRate"));
    }
    if (pfn_v31 == nullptr && pfn_v30 == nullptr) {
        return;
    }

    // 0 = uncapped (let panel choose max native Hz); otherwise hint exact target with FIXED_SOURCE.
    const char* cap_env = std::getenv("TML_GAME_FRAME_RATE_CAP");
    const bool uncapped = (cap_env != nullptr && std::strcmp(cap_env, "0") == 0);
    const float rate = uncapped ? 0.0f : static_cast<float>(swappy_clamp_target_fps(fps));
    constexpr int8_t kCompatDefault = 0;       // ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT
    constexpr int8_t kCompatFixedSource = 1;   // ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
    constexpr int8_t kChangeOnlyIfSeamless = 0; // ANATIVEWINDOW_CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
    const int8_t compat = uncapped ? kCompatDefault : kCompatFixedSource;

    int32_t rc = 0;
    if (pfn_v31 != nullptr) {
        rc = pfn_v31(window, rate, compat, kChangeOnlyIfSeamless);
    } else {
        rc = pfn_v30(window, rate, compat);
    }
    if (rc == 0) {
        log_info_fmt("VRR frame rate hint applied: %.1f Hz (compat=%d, seamless=1)", rate, static_cast<int>(compat));
    }
}

bool is_enabled_by_env() {
    const char* frame_cap = std::getenv("TML_GAME_FRAME_RATE_CAP");
    return (frame_cap == nullptr || std::strcmp(frame_cap, "0") != 0) &&
        !swappy_is_disabled_env_value(std::getenv("TML_PERF_SWAPPY"));
}

bool is_vk_enabled_by_env() {
    return is_enabled_by_env() &&
        !swappy_is_disabled_env_value(std::getenv("TML_PERF_SWAPPY_VK"));
}

void update_any_active_locked() {
    const bool gl_effective = g_gl_active && !g_gl_swap_failed && !g_gl_bypassed.load(std::memory_order_relaxed);
    g_gl_window_fast.store(g_gl_window, std::memory_order_release);
    g_gl_ready_fast.store(g_gl_active && !g_gl_swap_failed, std::memory_order_release);
    g_any_swappy_active.store(
        !g_shutting_down.load(std::memory_order_acquire) && (g_vk_active || gl_effective),
        std::memory_order_release);
}

void apply_vk_swap_interval_locked() {
    if (!g_vk_active || g_vk_device == VK_NULL_HANDLE || g_vk_swapchain == VK_NULL_HANDLE) {
        return;
    }
    const std::int32_t fps = g_target_fps.load(std::memory_order_acquire);
    const std::uint64_t swap_ns = swappy_compute_clean_swap_interval_ns(
        fps,
        g_vk_refresh_ns,
        g_vk_supported_refresh_ns.data(),
        g_vk_supported_refresh_ns.size());
    if (swap_ns != g_vk_applied_swap_ns) {
        SwappyVk_setSwapIntervalNS(g_vk_device, g_vk_swapchain, swap_ns);
        g_vk_applied_swap_ns = swap_ns;
        log_info_fmt(
            "SwappyVk swap interval set: target=%d fps, swap=%llu ns (refresh=%llu ns)",
            static_cast<int>(fps),
            static_cast<unsigned long long>(swap_ns),
            static_cast<unsigned long long>(g_vk_refresh_ns));
    }
    if (fps != g_vk_applied_vrr_fps) {
        g_vk_applied_vrr_fps = fps;
        apply_vrr_frame_rate_hint(g_vk_window, fps);
    }
}

void apply_gl_swap_interval_locked() {
    if (!g_gl_active) {
        return;
    }
    const std::int32_t fps = g_target_fps.load(std::memory_order_acquire);
    const std::uint64_t swap_ns = swappy_compute_clean_swap_interval_ns(
        fps,
        g_gl_refresh_ns,
        g_gl_supported_refresh_ns.data(),
        g_gl_supported_refresh_ns.size());
    if (swap_ns != g_gl_applied_swap_ns) {
        SwappyGL_setSwapIntervalNS(swap_ns);
        g_gl_applied_swap_ns = swap_ns;
        apply_vrr_frame_rate_hint(g_gl_window, fps);
        log_info_fmt(
            "SwappyGL swap interval set: target=%d fps, swap=%llu ns (refresh=%llu ns)",
            static_cast<int>(fps),
            static_cast<unsigned long long>(swap_ns),
            static_cast<unsigned long long>(g_gl_refresh_ns));
    }
}

bool ensure_gl_initialized_locked(ANativeWindow* native_window) {
    if (g_gl_active) {
        if (native_window != nullptr && native_window != g_gl_window) {
            SwappyGL_setWindow(native_window);
            g_gl_window = native_window;
            apply_vrr_frame_rate_hint(native_window, g_target_fps.load(std::memory_order_acquire));
            g_gl_swap_failed = false;
            g_gl_consecutive_failures.store(0, std::memory_order_release);
            update_any_active_locked();
        }
        if (g_gl_swap_failed) {
            return false;
        }
        return true;
    }
    if (g_gl_unavailable || g_shutting_down.load(std::memory_order_acquire) || !is_enabled_by_env()) {
        return false;
    }

    JNIEnv* env = mobile_launcher_get_env();
    if (env == nullptr) {
        return false;
    }
    jobject activity = mobile_launcher_get_activity_local_ref(env);
    if (activity == nullptr) {
        mobile_launcher_detach_current_thread();
        return false;
    }

    const bool ok = SwappyGL_init(env, activity);
    env->DeleteLocalRef(activity);
    mobile_launcher_detach_current_thread();

    if (!ok || !SwappyGL_isEnabled()) {
        g_gl_unavailable = true;
        log_info("SwappyGL unavailable on this device/context; falling back to standard EGL swap");
        return false;
    }

    // Keep hardware VSync/presentation pacing without auto-halving 60 -> 30 FPS on transient spikes,
    // while allowing Swappy auto-pipeline mode to reduce latency when CPU+GPU fit in one frame.
    SwappyGL_setAutoSwapInterval(false);
    SwappyGL_setAutoPipelineMode(true);
    SwappyGL_setMaxAutoSwapIntervalNS(kSwappyMaxAutoSwapIntervalNs);
    if (native_window != nullptr) {
        SwappyGL_setWindow(native_window);
        g_gl_window = native_window;
    }

    g_gl_refresh_ns = SwappyGL_getRefreshPeriodNanos();
    g_gl_supported_refresh_ns.clear();
    const int count = SwappyGL_getSupportedRefreshPeriodsNS(nullptr, 0);
    if (count > 0 && count <= 64) {
        g_gl_supported_refresh_ns.resize(static_cast<std::size_t>(count));
        const int filled = SwappyGL_getSupportedRefreshPeriodsNS(g_gl_supported_refresh_ns.data(), count);
        if (filled >= 0 && filled <= count) {
            g_gl_supported_refresh_ns.resize(static_cast<std::size_t>(filled));
        } else {
            g_gl_supported_refresh_ns.clear();
        }
    }

    g_gl_active = true;
    g_gl_swap_failed = false;
    g_gl_consecutive_failures.store(0, std::memory_order_release);
    g_gl_applied_swap_ns = 0;
    g_gl_interval_dirty.store(false, std::memory_order_release);
    g_gl_reset_requested.store(false, std::memory_order_release);
    apply_gl_swap_interval_locked();
    update_any_active_locked();
    log_info_fmt(
        "SwappyGL initialized (version=%s, refresh=%llu ns, modes=%zu)",
        Swappy_versionString(),
        static_cast<unsigned long long>(g_gl_refresh_ns),
        g_gl_supported_refresh_ns.size());
    return true;
}

}  // namespace

void swappy_set_target_fps(std::int32_t fps) {
    const std::int32_t clamped = swappy_clamp_target_fps(fps);
    const std::int32_t previous = g_target_fps.exchange(clamped, std::memory_order_acq_rel);
    if (previous != clamped) {
        g_vk_interval_dirty.store(true, std::memory_order_release);
        g_gl_interval_dirty.store(true, std::memory_order_release);
    }
}

bool swappy_is_active() {
    return g_any_swappy_active.load(std::memory_order_acquire);
}

void swappy_set_paused(bool paused) {
    g_paused.store(paused, std::memory_order_release);
    if (!paused) {
        {
            std::lock_guard lock(g_swappy_mutex);
            g_gl_swap_failed = false;
            g_gl_consecutive_failures.store(0, std::memory_order_release);
            update_any_active_locked();
        }
        swappy_request_reset();
    }
}

void swappy_request_reset() {
    g_vk_reset_requested.store(true, std::memory_order_release);
    g_gl_reset_requested.store(true, std::memory_order_release);
}

void swappy_reset_for_activity() {
    std::lock_guard lock(g_swappy_mutex);
    g_shutting_down.store(false, std::memory_order_release);
    g_paused.store(false, std::memory_order_release);
    g_gl_unavailable = false;
    g_gl_swap_failed = false;
    g_gl_consecutive_failures.store(0, std::memory_order_release);
    g_gl_bypassed.store(false, std::memory_order_release);
    update_any_active_locked();
}

void swappy_shutdown() {
    std::lock_guard lock(g_swappy_mutex);
    g_shutting_down.store(true, std::memory_order_release);
    g_any_swappy_active.store(false, std::memory_order_release);
}

}  // namespace mobile_launcher

extern "C" int tml_swappy_is_enabled_config() {
    if (mobile_launcher::g_shutting_down.load(std::memory_order_acquire)) {
        return 0;
    }
    return mobile_launcher::is_vk_enabled_by_env() ? 1 : 0;
}

extern "C" void tml_swappy_vk_determine_device_extensions(
    void* physical_device,
    std::uint32_t available_extension_count,
    void* available_extensions,
    std::uint32_t* required_extension_count,
    char** required_extensions) {
    if (required_extension_count == nullptr) {
        return;
    }
    if (!mobile_launcher::is_vk_enabled_by_env() || physical_device == nullptr) {
        *required_extension_count = 0;
        return;
    }
    SwappyVk_determineDeviceExtensions(
        reinterpret_cast<VkPhysicalDevice>(physical_device),
        available_extension_count,
        reinterpret_cast<VkExtensionProperties*>(available_extensions),
        required_extension_count,
        required_extensions);
}

extern "C" void tml_swappy_vk_set_queue_family_index(
    void* device,
    void* queue,
    std::uint32_t queue_family_index) {
    if (!mobile_launcher::is_vk_enabled_by_env() || device == nullptr || queue == nullptr) {
        return;
    }
    SwappyVk_setQueueFamilyIndex(
        reinterpret_cast<VkDevice>(device),
        reinterpret_cast<VkQueue>(queue),
        queue_family_index);
}

extern "C" int tml_swappy_vk_init_swapchain(
    void* physical_device,
    void* device,
    std::uint64_t swapchain_raw,
    void* native_window) {
    if (mobile_launcher::g_shutting_down.load(std::memory_order_acquire) ||
        !mobile_launcher::is_vk_enabled_by_env() ||
        physical_device == nullptr ||
        device == nullptr ||
        swapchain_raw == 0) {
        return 0;
    }

    auto vk_physical_device = reinterpret_cast<VkPhysicalDevice>(physical_device);
    auto vk_device = reinterpret_cast<VkDevice>(device);
    auto vk_swapchain = std::bit_cast<VkSwapchainKHR>(swapchain_raw);

    JNIEnv* env = mobile_launcher_get_env();
    if (env == nullptr) {
        return 0;
    }
    jobject activity = mobile_launcher_get_activity_local_ref(env);
    if (activity == nullptr) {
        mobile_launcher_detach_current_thread();
        return 0;
    }

    std::uint64_t refresh_ns = 0;
    const bool ok = SwappyVk_initAndGetRefreshCycleDuration(
        env,
        activity,
        vk_physical_device,
        vk_device,
        vk_swapchain,
        &refresh_ns);
    env->DeleteLocalRef(activity);
    mobile_launcher_detach_current_thread();

    if (!ok) {
        mobile_launcher::log_info("SwappyVk init failed; falling back to direct vkQueuePresentKHR");
        return 0;
    }

    bool enabled = false;
    if (!SwappyVk_isEnabled(vk_swapchain, &enabled) || !enabled) {
        SwappyVk_destroySwapchain(vk_device, vk_swapchain);
        mobile_launcher::log_info("SwappyVk disabled by runtime/device; falling back to direct vkQueuePresentKHR");
        return 0;
    }

    // Keep hardware VSync/presentation pacing without auto-halving 60 -> 30 FPS on transient spikes,
    // while allowing Swappy auto-pipeline mode to reduce latency when CPU+GPU fit in one frame.
    SwappyVk_setAutoSwapInterval(false);
    SwappyVk_setAutoPipelineMode(true);
    SwappyVk_setMaxAutoSwapIntervalNS(mobile_launcher::kSwappyMaxAutoSwapIntervalNs);
    if (native_window != nullptr) {
        SwappyVk_setWindow(vk_device, vk_swapchain, static_cast<ANativeWindow*>(native_window));
        mobile_launcher::apply_vrr_frame_rate_hint(
            static_cast<ANativeWindow*>(native_window),
            mobile_launcher::g_target_fps.load(std::memory_order_acquire));
    }

    std::vector<std::uint64_t> supported_periods;
    const int count = SwappyVk_getSupportedRefreshPeriodsNS(nullptr, 0, vk_swapchain);
    if (count > 0 && count <= 64) {
        supported_periods.resize(static_cast<std::size_t>(count));
        const int filled = SwappyVk_getSupportedRefreshPeriodsNS(supported_periods.data(), count, vk_swapchain);
        if (filled >= 0 && filled <= count) {
            supported_periods.resize(static_cast<std::size_t>(filled));
        } else {
            supported_periods.clear();
        }
    }

    std::lock_guard lock(mobile_launcher::g_swappy_mutex);
    mobile_launcher::g_vk_device = vk_device;
    mobile_launcher::g_vk_swapchain = vk_swapchain;
    mobile_launcher::g_vk_window = static_cast<ANativeWindow*>(native_window);
    mobile_launcher::g_vk_refresh_ns = refresh_ns;
    mobile_launcher::g_vk_supported_refresh_ns = std::move(supported_periods);
    mobile_launcher::g_vk_active = true;
    mobile_launcher::g_vk_applied_swap_ns = 0;
    mobile_launcher::g_vk_interval_dirty.store(false, std::memory_order_release);
    mobile_launcher::g_vk_reset_requested.store(false, std::memory_order_release);
    mobile_launcher::apply_vk_swap_interval_locked();
    mobile_launcher::update_any_active_locked();
    mobile_launcher::log_info_fmt(
        "SwappyVk initialized (version=%s, refresh=%llu ns, modes=%zu)",
        Swappy_versionString(),
        static_cast<unsigned long long>(refresh_ns),
        mobile_launcher::g_vk_supported_refresh_ns.size());
    return 1;
}

extern "C" int tml_swappy_vk_queue_present(void* queue, const void* present_info) {
    if (queue == nullptr || present_info == nullptr) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    if (mobile_launcher::g_vk_interval_dirty.exchange(false, std::memory_order_acq_rel)) {
        std::lock_guard lock(mobile_launcher::g_swappy_mutex);
        mobile_launcher::apply_vk_swap_interval_locked();
    }

    if (mobile_launcher::g_vk_reset_requested.exchange(false, std::memory_order_acq_rel)) {
        VkSwapchainKHR swapchain = VK_NULL_HANDLE;
        {
            std::lock_guard lock(mobile_launcher::g_swappy_mutex);
            if (mobile_launcher::g_vk_active) {
                swapchain = mobile_launcher::g_vk_swapchain;
            }
        }
        if (swapchain != VK_NULL_HANDLE) {
            SwappyVk_resetFramePacing(swapchain);
        }
    }

    return static_cast<int>(SwappyVk_queuePresent(
        reinterpret_cast<VkQueue>(queue),
        reinterpret_cast<const VkPresentInfoKHR*>(present_info)));
}

extern "C" void tml_swappy_vk_destroy_swapchain(void* device, std::uint64_t swapchain_raw) {
    if (device == nullptr || swapchain_raw == 0) {
        return;
    }
    auto vk_device = reinterpret_cast<VkDevice>(device);
    auto vk_swapchain = std::bit_cast<VkSwapchainKHR>(swapchain_raw);

    std::lock_guard lock(mobile_launcher::g_swappy_mutex);
    if (mobile_launcher::g_vk_swapchain == vk_swapchain) {
        mobile_launcher::g_vk_swapchain = VK_NULL_HANDLE;
        mobile_launcher::g_vk_window = nullptr;
        mobile_launcher::g_vk_active = false;
        mobile_launcher::g_vk_applied_swap_ns = 0;
        mobile_launcher::g_vk_applied_vrr_fps = 0;
        mobile_launcher::update_any_active_locked();
    }
    SwappyVk_destroySwapchain(vk_device, vk_swapchain);
}

extern "C" void tml_swappy_vk_destroy_device(void* device) {
    if (device == nullptr) {
        return;
    }
    auto vk_device = reinterpret_cast<VkDevice>(device);

    std::lock_guard lock(mobile_launcher::g_swappy_mutex);
    if (mobile_launcher::g_vk_device == vk_device) {
        mobile_launcher::g_vk_device = VK_NULL_HANDLE;
        mobile_launcher::g_vk_swapchain = VK_NULL_HANDLE;
        mobile_launcher::g_vk_window = nullptr;
        mobile_launcher::g_vk_active = false;
        mobile_launcher::g_vk_applied_swap_ns = 0;
        mobile_launcher::g_vk_applied_vrr_fps = 0;
        mobile_launcher::update_any_active_locked();
    }
    SwappyVk_destroyDevice(vk_device);
}

extern "C" int tml_swappy_gl_init(void* native_window) {
    std::lock_guard lock(mobile_launcher::g_swappy_mutex);
    mobile_launcher::g_gl_bypassed.store(false, std::memory_order_release);
    mobile_launcher::g_gl_swap_failed = false;
    mobile_launcher::g_gl_consecutive_failures.store(0, std::memory_order_release);
    const bool ok = mobile_launcher::ensure_gl_initialized_locked(static_cast<ANativeWindow*>(native_window));
    mobile_launcher::update_any_active_locked();
    return ok ? 1 : 0;
}

extern "C" void tml_swappy_gl_set_bypassed(int bypassed) {
    const bool want_bypassed = bypassed != 0;
    if (mobile_launcher::g_gl_bypassed.load(std::memory_order_acquire) == want_bypassed) {
        return;
    }
    std::lock_guard lock(mobile_launcher::g_swappy_mutex);
    if (mobile_launcher::g_gl_bypassed.load(std::memory_order_relaxed) == want_bypassed) {
        return;
    }
    mobile_launcher::g_gl_bypassed.store(want_bypassed, std::memory_order_release);
    mobile_launcher::update_any_active_locked();
}

extern "C" int tml_swappy_gl_swap(void* egl_display, void* egl_surface, void* native_window) {
    if (egl_display == nullptr || egl_surface == nullptr) {
        return 0;
    }
    if (mobile_launcher::g_shutting_down.load(std::memory_order_acquire) ||
        mobile_launcher::g_paused.load(std::memory_order_acquire)) {
        return 0;
    }

    const bool fast_ready =
        mobile_launcher::g_gl_ready_fast.load(std::memory_order_acquire) &&
        (native_window == nullptr ||
            native_window == mobile_launcher::g_gl_window_fast.load(std::memory_order_acquire)) &&
        !mobile_launcher::g_gl_interval_dirty.load(std::memory_order_acquire) &&
        !mobile_launcher::g_gl_reset_requested.load(std::memory_order_acquire);
    if (!fast_ready) {
        std::lock_guard lock(mobile_launcher::g_swappy_mutex);
        if (!mobile_launcher::ensure_gl_initialized_locked(static_cast<ANativeWindow*>(native_window))) {
            return 0;
        }
        if (mobile_launcher::g_gl_interval_dirty.exchange(false, std::memory_order_acq_rel)) {
            mobile_launcher::apply_gl_swap_interval_locked();
        }
        if (mobile_launcher::g_gl_reset_requested.exchange(false, std::memory_order_acq_rel)) {
            SwappyGL_resetFramePacing();
        }
    }

    const bool ok = SwappyGL_swap(
        static_cast<EGLDisplay>(egl_display),
        static_cast<EGLSurface>(egl_surface));
    if (!ok) {
        if (mobile_launcher::g_paused.load(std::memory_order_acquire) ||
            mobile_launcher::g_shutting_down.load(std::memory_order_acquire)) {
            return 0;
        }
        const int failures =
            mobile_launcher::g_gl_consecutive_failures.fetch_add(1, std::memory_order_acq_rel) + 1;
        if (failures >= mobile_launcher::kGlMaxConsecutiveFailures) {
            std::lock_guard lock(mobile_launcher::g_swappy_mutex);
            mobile_launcher::g_gl_swap_failed = true;
            mobile_launcher::update_any_active_locked();
            mobile_launcher::log_info(
                "SwappyGL swap failed repeatedly on active surface; using standard EGL until resume");
        }
        return 0;
    }
    if (mobile_launcher::g_gl_consecutive_failures.load(std::memory_order_relaxed) != 0) {
        mobile_launcher::g_gl_consecutive_failures.store(0, std::memory_order_relaxed);
    }
    return 1;
}

extern "C" void tml_swappy_gl_destroy() {
    std::lock_guard lock(mobile_launcher::g_swappy_mutex);
    mobile_launcher::g_gl_bypassed.store(false, std::memory_order_release);
    mobile_launcher::g_gl_consecutive_failures.store(0, std::memory_order_release);
    if (!mobile_launcher::g_gl_active) {
        mobile_launcher::update_any_active_locked();
        return;
    }
    mobile_launcher::g_gl_active = false;
    mobile_launcher::g_gl_swap_failed = false;
    mobile_launcher::g_gl_window = nullptr;
    mobile_launcher::g_gl_applied_swap_ns = 0;
    mobile_launcher::update_any_active_locked();
    SwappyGL_destroy();
}
