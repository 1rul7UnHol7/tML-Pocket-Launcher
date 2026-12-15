#include "jni_entry.hpp"

#include <atomic>
#include <deque>
#include <mutex>
#include <pthread.h>

#include "logger.hpp"

namespace {
std::atomic<bool> g_hardware_input{false};
struct MouseSample {
    float x, y;
    int buttons;
};
std::mutex mouse_mutex;
MouseSample latest_mouse{};
std::deque<MouseSample> mouse_edges;
bool mouse_available = false;
bool mouse_changed = false;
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
Java_app_com_tmlpocket_feature_game_GameHostActivity_nativeSetHardwareInput(JNIEnv*, jobject, jboolean active) {
    std::lock_guard lock(mouse_mutex);
    mouse_available = false;
    mouse_edges.clear();
    g_hardware_input.store(active == JNI_TRUE, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_app_com_tmlpocket_feature_game_GameHostActivity_nativeSurfaceMouse(JNIEnv*, jobject, jfloat x, jfloat y, jint buttons) {
    std::lock_guard lock(mouse_mutex);
    if (buttons < 0) {
        mouse_available = false;
        mouse_edges.clear();
        return;
    }
    const int previous = mouse_available ? latest_mouse.buttons : 0;
    latest_mouse = {x, y, buttons};
    mouse_available = mouse_changed = true;
    if (previous != buttons) {
        // Only button transitions need replay. Bound the backlog across long game stalls.
        if (mouse_edges.size() >= 64) mouse_edges.clear();
        mouse_edges.push_back(latest_mouse);
    }
}

extern "C" JNIEXPORT int tml_pocket_read_surface_mouse(float* x, float* y, int* buttons) {
    if (!g_hardware_input.load(std::memory_order_relaxed)) return 0;
    std::lock_guard lock(mouse_mutex);
    if (!mouse_available) return 0;
    const bool edge = !mouse_edges.empty();
    const auto sample = edge ? mouse_edges.front() : latest_mouse;
    if (edge) mouse_edges.pop_front();
    *x = sample.x;
    *y = sample.y;
    *buttons = sample.buttons;
    const bool changed = edge || mouse_changed;
    if (!edge) mouse_changed = false;
    return changed ? 2 : 1;
}

extern "C" JNIEXPORT int tml_pocket_hardware_input_active() {
    return g_hardware_input.load(std::memory_order_relaxed) ? 1 : 0;
}
