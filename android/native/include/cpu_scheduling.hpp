#pragma once

extern "C" {
void rs_perf_cpu_configure_game_thread();
void rs_perf_cpu_sample_frame_rate(int fps);
void rs_perf_cpu_pause_scheduling(bool pause);
}

namespace mobile_launcher {
inline void configure_game_thread_scheduling() {
    rs_perf_cpu_configure_game_thread();
}
inline void sample_game_frame_rate(int fps) {
    rs_perf_cpu_sample_frame_rate(fps);
}
inline void pause_game_scheduling(bool pause) {
    rs_perf_cpu_pause_scheduling(pause);
}
}
