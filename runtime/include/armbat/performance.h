#pragma once
#include <atomic>
#include <cstdint>

namespace armbat::performance {
// Separate sources: a framework draw is an estimate, not a successful EGL swap.
inline std::atomic<bool> enabled{false};
inline std::atomic<std::uint64_t> swaps{0}, draws{0};
inline void RecordSwap(bool success) {
    if (success && enabled.load(std::memory_order_relaxed))
        swaps.fetch_add(1, std::memory_order_relaxed);
}
inline void RecordDraw() {
    if (enabled.load(std::memory_order_relaxed))
        draws.fetch_add(1, std::memory_order_relaxed);
}
}  // namespace armbat::performance
