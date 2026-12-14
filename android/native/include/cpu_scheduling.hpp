#pragma once

namespace mobile_launcher {
void configure_game_thread_scheduling();
void sample_game_frame_rate(int fps);
void pause_game_scheduling(bool pause);
bool pin_current_thread_to_little_cores(const char* label, int nice_value);
}
