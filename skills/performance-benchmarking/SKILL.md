---
name: performance-benchmarking
description: Measure and compare tML Pocket Launcher CPU scheduling, ADPF, thermal policy, GC, frame pacing, memory, and startup performance. Use when a change claims faster launch, higher FPS, lower latency, lower memory, or better thermal behavior.
---

# Performance benchmarking

Use measurements to support performance claims. The existing code-quality skill checks configuration correctness, while this skill checks repeatable evidence.

## Workflow

1. Define the device model, Android version, renderer, game and tModLoader versions, scene, resolution, refresh rate, battery state, ambient conditions, and background load.
2. Record each effective CPU, ADPF, thermal, GC, renderer, and frame-pacing value. Do not treat the profile name as the measured configuration.
3. Warm up before measurement and repeat each scenario enough to expose variance. Keep baseline and changed builds identical except for the intended change.
4. Collect frame-time percentiles, sustained FPS, startup duration, memory, CPU scheduling evidence, temperature, battery impact, and crash or stutter counts.
5. Separate short synthetic tests from sustained gameplay and report thermal throttling or device-specific behavior.
6. Check that measurement code and logs do not change the production timing or expose sensitive data.

## Required checks

Check resolver behavior against the Kotlin fixtures and run the affected Rust package tests before measuring. Use device logs, frame statistics, and reproducible scripts where available. Do not claim a universal improvement from one device or one short run.

## Completion report

Include the test matrix, baseline and changed results, repetitions, variance, thermal state, regressions, raw artifact locations, and the limits of the conclusion.
