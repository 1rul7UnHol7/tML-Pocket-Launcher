#pragma once

#include <cstdint>

namespace mobile_launcher {
void configure_game_thread_scheduling();
void sample_game_frame_rate(int fps);
void pause_game_scheduling(bool pause);
bool pin_current_thread_to_little_cores(const char* label, int nice_value);
bool pin_current_thread_to_performance_cores(const char* label, uint64_t* out_prev_mask);
void restore_current_thread_affinity(uint64_t prev_mask);
}
