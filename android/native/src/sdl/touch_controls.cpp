#include "touch_controls.hpp"
#include <SDL3/SDL.h>
#include <jni.h>
#include <mutex>

namespace {
std::mutex gate;
sdl_touch::Contacts contacts;
std::uint32_t generation{};
bool watching = false; // Only accessed by the game thread.

bool SDLCALL watch_touch(void*, SDL_Event* event) {
    using namespace sdl_touch;
    Phase phase;
    switch (event->type) {
        case SDL_EVENT_FINGER_DOWN: phase = Down; break;
        case SDL_EVENT_FINGER_MOTION: phase = Move; break;
        case SDL_EVENT_FINGER_UP: phase = Up; break;
        case SDL_EVENT_FINGER_CANCELED: phase = Cancel; break;
        default: return true;
    }
    const auto& t = event->tfinger;
    if (t.touchID != SDL_MOUSE_TOUCHID && t.touchID != SDL_PEN_TOUCHID) {
        std::lock_guard lock(gate);
        contacts.record(t.touchID, t.fingerID, phase, t.x, t.y);
    }
    return true;
}
}

extern "C" JNIEXPORT int tml_pocket_sdl_contacts(sdl_touch::Sample* output, int capacity, std::uint32_t* epoch) {
    if (!watching) {
        if (!SDL_WasInit(SDL_INIT_EVENTS)) {
            *epoch = 0;
            return 0;
        }
        watching = SDL_AddEventWatch(watch_touch, nullptr);
        if (!watching) return -1;
    }
    std::lock_guard lock(gate);
    *epoch = generation;
    return contacts.sample(output, capacity);
}

extern "C" JNIEXPORT int tml_pocket_sdl_motion(int id, float* x, float* y) {
    std::lock_guard lock(gate);
    return contacts.motion(id, x, y);
}

extern "C" JNIEXPORT void tml_pocket_clear_sdl_contacts() {
    std::lock_guard lock(gate);
    contacts.clear();
    ++generation;
}

extern "C" JNIEXPORT void tml_pocket_stop_sdl_contacts() {
    if (watching) SDL_RemoveEventWatch(watch_touch, nullptr);
    watching = false;
    tml_pocket_clear_sdl_contacts();
}

// sdl2-compat filters SDL_EVENT_FINGER_CANCELED before SDL3 event watches.
// Android ACTION_CANCEL cancels the entire gesture, including queued edges.
extern "C" JNIEXPORT void JNICALL
Java_org_libsdl_app_SDLSurface_nativeCancelTouches(JNIEnv*, jclass) {
    tml_pocket_clear_sdl_contacts();
}
