#pragma once

#include <sys/timerfd.h>
#include <time.h>
#include <unistd.h>

#include <cstdint>
#include <map>
#include <mutex>
#include <vector>

namespace armbat {

// A timer-backed fallback for guest NDK Choreographer. It is deliberately
// independent of SurfaceFlinger: the guest looper owns callback execution.
// Until display-vsync bridging is available, approximate a 60 Hz display.
class FrameCallbacks {
public:
    static constexpr std::uint64_t kPeriodNs = 16666667;
    struct Callback {
        std::uint32_t entry;
        std::uint32_t data;
        bool wide;

        // AAPCS32: legacy long occupies r0, data r1; int64_t occupies
        // r0:r1 (little endian), data r2. Never pass a host pointer.
        std::vector<std::uint32_t> Arguments(std::uint64_t ns) const {
            if (wide) {
                return {static_cast<std::uint32_t>(ns),
                        static_cast<std::uint32_t>(ns >> 32), data};
            }
            return {static_cast<std::uint32_t>(ns), data};
        }
    };

    ~FrameCallbacks() { Stop(); }

    static std::uint64_t Now() {
        timespec ts{};
        ::clock_gettime(CLOCK_MONOTONIC, &ts);
        return static_cast<std::uint64_t>(ts.tv_sec) * 1000000000u +
               static_cast<std::uint64_t>(ts.tv_nsec);
    }

    static std::uint64_t Deadline(std::uint64_t now, std::uint32_t delay_ms) {
        const auto earliest = now + static_cast<std::uint64_t>(delay_ms) * 1000000u;
        return (earliest / kPeriodNs + 1) * kPeriodNs;
    }

    bool Start() {
        const std::lock_guard lock(mutex_);
        if (stopped_) return false;
        if (fd_ < 0) fd_ = ::timerfd_create(CLOCK_MONOTONIC, TFD_NONBLOCK | TFD_CLOEXEC);
        return fd_ >= 0;
    }

    int Fd() {
        const std::lock_guard lock(mutex_);
        return fd_;
    }

    // Posting from a different thread is safe. Rearming the timer wakes the
    // owner's poll even if it was waiting indefinitely on a later callback.
    bool Post(Callback callback, std::uint32_t delay_ms) {
        const std::lock_guard lock(mutex_);
        if (fd_ < 0 || callback.entry == 0) return false;
        const auto it = pending_.emplace(Deadline(Now(), delay_ms), callback);
        if (Arm()) return true;
        pending_.erase(it);
        return false;
    }

    // Only the owner polls this descriptor. Detach the due batch before calling
    // guest code: callbacks may repost themselves or post from another thread.
    std::vector<Callback> TakeDue(std::uint64_t& frame_ns) {
        const std::lock_guard lock(mutex_);
        if (fd_ < 0) return {};
        std::uint64_t expirations = 0;
        if (::read(fd_, &expirations, sizeof(expirations)) != sizeof(expirations)) return {};
        const auto now = Now();
        frame_ns = now / kPeriodNs * kPeriodNs;
        std::vector<Callback> due;
        const auto end = pending_.upper_bound(now);
        for (auto it = pending_.begin(); it != end; ++it) due.push_back(it->second);
        pending_.erase(pending_.begin(), end);
        Arm();
        return due;
    }

    void Stop() {
        const std::lock_guard lock(mutex_);
        stopped_ = true;
        if (fd_ >= 0) ::close(fd_);
        fd_ = -1;
        pending_.clear();
    }

private:
    bool Arm() {
        itimerspec spec{};
        if (!pending_.empty()) {
            const auto ns = pending_.begin()->first;
            spec.it_value.tv_sec = static_cast<time_t>(ns / 1000000000u);
            spec.it_value.tv_nsec = static_cast<long>(ns % 1000000000u);
        }
        return ::timerfd_settime(fd_, TFD_TIMER_ABSTIME, &spec, nullptr) == 0;
    }

    std::mutex mutex_;
    int fd_ = -1;
    bool stopped_ = false;
    std::multimap<std::uint64_t, Callback> pending_;
};

} // namespace armbat
