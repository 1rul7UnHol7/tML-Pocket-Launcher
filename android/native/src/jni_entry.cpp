#include "jni_entry.hpp"

#include <array>
#include <atomic>
#include <cstddef>
#include <mutex>
#include <pthread.h>

#include "logger.hpp"

namespace {
// Return values shared with HardwareMouse.Read. A keyboard never supplies mouse buttons.
enum MouseSource { Touch = 0, Absolute = 1, AbsoluteChanged = 2, Relative = 3, Keyboard = 4 };
bool keyboard_active = false;
bool relative_mouse = false;
struct MouseSample {
    float x, y;
    int buttons;
};
std::mutex mouse_mutex;
MouseSample latest_mouse{};
constexpr std::size_t kMouseEdgeCapacity = 64;
std::array<MouseSample, kMouseEdgeCapacity> mouse_edges{};
std::size_t mouse_edge_head = 0;
std::size_t mouse_edge_count = 0;
bool mouse_available = false;
bool mouse_changed = false;
std::atomic<bool> g_hw_input_active{false};

inline void update_hw_input_fast_flag() {
    g_hw_input_active.store(
        keyboard_active || relative_mouse || mouse_available || mouse_edge_count > 0,
        std::memory_order_release);
}
std::atomic<JavaVM*> g_vm{nullptr};
pthread_key_t g_detach_key{};
std::atomic<bool> g_detach_key_ready{false};

void detach_thread_on_exit(void* vm_ptr) {
    auto* vm = static_cast<JavaVM*>(vm_ptr);
    if (vm != nullptr && g_vm.load(std::memory_order_acquire) == vm) {
        vm->DetachCurrentThread();
    }
}
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm.store(vm, std::memory_order_release);
    if (pthread_key_create(&g_detach_key, detach_thread_on_exit) == 0) {
        g_detach_key_ready.store(true, std::memory_order_release);
    }
    mobile_launcher::capture_standard_streams();
    mobile_launcher::log_info("JNI_OnLoad");
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL JNI_OnUnload(JavaVM*, void*) {
    g_vm.store(nullptr, std::memory_order_release);
    if (g_detach_key_ready.exchange(false, std::memory_order_acq_rel)) {
        pthread_key_delete(g_detach_key);
    }
}

JNIEnv* mobile_launcher_get_env() {
    JavaVM* vm = g_vm.load(std::memory_order_acquire);
    if (vm == nullptr) {
        return nullptr;
    }

    JNIEnv* env = nullptr;
    const jint result = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (result == JNI_OK) {
        return env;
    }

    if (result == JNI_EDETACHED && vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
        if (g_detach_key_ready.load(std::memory_order_acquire)) {
            pthread_setspecific(g_detach_key, vm);
        }
        return env;
    }

    return nullptr;
}

void mobile_launcher_detach_current_thread() {
    // Attached native threads detach automatically on thread exit via g_detach_key.
    // Leaving this as a no-op prevents re-entrant callers from detaching an outer
    // frame and avoids per-frame ART attach/detach churn on API 31-32 ADPF fallback.
}

extern "C" void* rs_bridge_get_jni_env() {
    return static_cast<void*>(mobile_launcher_get_env());
}

extern "C" void rs_bridge_detach_current_thread() {
    mobile_launcher_detach_current_thread();
}

extern "C" JNIEXPORT void JNICALL
Java_app_com_tmlpocket_feature_game_GameHostActivity_nativeSetHardwareKeyboard(JNIEnv*, jobject, jboolean active) {
    std::lock_guard lock(mouse_mutex);
    keyboard_active = active == JNI_TRUE;
    update_hw_input_fast_flag();
}

extern "C" JNIEXPORT void JNICALL
Java_app_com_tmlpocket_feature_game_GameHostActivity_nativeSurfaceMouse(JNIEnv*, jobject, jfloat x, jfloat y, jint buttons) {
    std::lock_guard lock(mouse_mutex);
    relative_mouse = buttons == -1;
    if (buttons < 0) {
        mouse_available = mouse_changed = false;
        mouse_edge_head = 0;
        mouse_edge_count = 0;
        update_hw_input_fast_flag();
        return;
    }
    const int previous = mouse_available ? latest_mouse.buttons : 0;
    latest_mouse = {x, y, buttons};
    mouse_available = mouse_changed = true;
    if (previous != buttons) {
        // Only button transitions need replay. Bound the backlog across long game stalls.
        if (mouse_edge_count >= kMouseEdgeCapacity) {
            mouse_edge_head = 0;
            mouse_edge_count = 0;
        }
        mouse_edges[(mouse_edge_head + mouse_edge_count) % kMouseEdgeCapacity] = latest_mouse;
        ++mouse_edge_count;
    }
    update_hw_input_fast_flag();
}

extern "C" JNIEXPORT int tml_pocket_read_surface_mouse(float* x, float* y, int* buttons) {
    if (!g_hw_input_active.load(std::memory_order_acquire)) return Touch;
    std::lock_guard lock(mouse_mutex);
    if (relative_mouse) return Relative;
    if (!mouse_available) return keyboard_active ? Keyboard : Touch;
    const bool edge = mouse_edge_count > 0;
    MouseSample sample = latest_mouse;
    if (edge) {
        sample = mouse_edges[mouse_edge_head];
        mouse_edge_head = (mouse_edge_head + 1) % kMouseEdgeCapacity;
        --mouse_edge_count;
    }
    *x = sample.x;
    *y = sample.y;
    *buttons = sample.buttons;
    const bool changed = edge || mouse_changed;
    if (!edge) mouse_changed = false;
    return changed ? AbsoluteChanged : Absolute;
}
