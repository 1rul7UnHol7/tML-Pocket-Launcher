#pragma once

#include <array>
#include <cstdint>
#include <limits>

namespace sdl_touch {
enum Phase : int { Cancel, Down, Move, Up };

// SDL device/finger ids are 64-bit. A new press gets a fresh logical id,
// including when Android reuses an id before the next game update.
struct Sample {
    int id;
    Phase phase;
    float x, y;
};
static_assert(sizeof(Sample) == 16);

class Contacts {
    struct Finger {
        static constexpr std::uint8_t kEdgeCapacity = 16;
        std::uint64_t device{}, finger{};
        Sample latest{};
        std::array<Sample, kEdgeCapacity> edges{};
        std::uint8_t edge_head{}, edge_count{};
        bool held{};

        bool edges_empty() const { return edge_count == 0; }
        void edges_clear() { edge_head = 0; edge_count = 0; }
        void edges_push(const Sample& s) {
            if (edge_count >= kEdgeCapacity) edges_clear();
            edges[(edge_head + edge_count) % kEdgeCapacity] = s;
            ++edge_count;
        }
        Sample edges_pop() {
            const Sample s = edges[edge_head];
            edge_head = static_cast<std::uint8_t>((edge_head + 1) % kEdgeCapacity);
            --edge_count;
            return s;
        }
    };
    std::array<Finger, 32> fingers{};
    int sequence{};

public:
    void record(std::uint64_t device, std::uint64_t finger, Phase phase, float x, float y) {
        Finger* slot = nullptr;
        Finger* free = nullptr;
        for (auto& current : fingers) {
            if (current.device == device && current.finger == finger) { slot = &current; break; }
            if (!free && !current.held && current.edges_empty()) free = &current;
        }
        if (phase == Down) {
            if (!slot) slot = free;
            if (!slot) return;
            if (slot->held || slot->edge_count >= Finger::kEdgeCapacity) slot->edges_clear();
            slot->device = device;
            slot->finger = finger;
            slot->held = true;
            sequence = sequence == std::numeric_limits<int>::max() ? 1 : sequence + 1;
            slot->latest = {sequence, Down, x, y};
            slot->edges_push(slot->latest);
        } else if (slot && slot->held) {
            slot->latest = {slot->latest.id, phase, x, y};
            if (phase != Move) {
                slot->held = false;
                if (phase == Cancel) slot->edges_clear();
                slot->edges_push(slot->latest);
            }
        }
    }

    // Deliver at most one edge per finger per update. Never drop a fast tap
    // between polls. Held contacts continue to advance long-press timers.
    int sample(Sample* output, int capacity) {
        int count = 0;
        for (auto& f : fingers) {
            if (count >= capacity) break;
            if (!f.edges_empty()) {
                output[count++] = f.edges_pop();
            } else if (f.held) {
                output[count++] = {f.latest.id, Move, f.latest.x, f.latest.y};
            }
        }
        return count;
    }

    bool motion(int id, float* x, float* y) const {
        for (const auto& f : fingers) {
            if (f.held && f.latest.id == id) {
                *x = f.latest.x;
                *y = f.latest.y;
                return true;
            }
        }
        return false;
    }

    void clear() {
        for (auto& f : fingers) {
            f.held = false;
            f.edges_clear();
        }
    }
};
} // namespace sdl_touch
