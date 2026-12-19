#include "armbat/frame_callbacks.h"

#include <poll.h>
#include <cstdlib>
#include <iostream>
#include <thread>

using armbat::FrameCallbacks;

#define CHECK(expr) do { if (!(expr)) { \
    std::cerr << "FAIL " << __LINE__ << ": " << #expr << '\n'; \
    std::exit(1); } } while (false)

static int Wait(FrameCallbacks& frames, int ms) {
    pollfd fd{frames.Fd(), POLLIN, 0};
    return ::poll(&fd, 1, ms);
}

int main() {
    constexpr std::uint64_t ns = 0x12345678abcdef01ULL;
    const FrameCallbacks::Callback legacy{0x1001, 0xfeed, false};
    const FrameCallbacks::Callback wide{0x2001, 0xbeef, true};
    CHECK((legacy.Arguments(ns) == std::vector<std::uint32_t>{0xabcdef01, 0xfeed}));
    CHECK((wide.Arguments(ns) ==
           std::vector<std::uint32_t>{0xabcdef01, 0x12345678, 0xbeef}));
    CHECK(FrameCallbacks::Deadline(0, 0) == FrameCallbacks::kPeriodNs);
    CHECK(FrameCallbacks::Deadline(1, 25) >= 25000001);

    FrameCallbacks frames;
    FrameCallbacks unrelated;
    CHECK(frames.Fd() == -1);
    CHECK(!frames.Post(legacy, 0));
    CHECK(frames.Start());
    CHECK(unrelated.Start());
    const int fd = frames.Fd();
    CHECK(frames.Start() && frames.Fd() == fd);
    CHECK(Wait(frames, 0) == 0);
    CHECK(!frames.Post({0, 0, false}, 0));

    // Another thread posts an earlier frame while the owner waits on a later
    // frame. Callback data and the Thumb bit must survive the queue.
    CHECK(frames.Post(wide, 2000));
    std::thread poster([&] { CHECK(frames.Post(legacy, 0)); });
    CHECK(Wait(frames, 1000) == 1);
    poster.join();
    std::uint64_t stamp = 0;
    const auto due = frames.TakeDue(stamp);
    CHECK(due.size() == 1 && due[0].entry == legacy.entry && due[0].data == legacy.data);
    CHECK(stamp <= FrameCallbacks::Now());
    CHECK(Wait(unrelated, 0) == 0);
    CHECK(Wait(frames, 0) == 0);
    CHECK(frames.TakeDue(stamp).empty());

    // Repost after dispatch, as Swappy does. Delay is not synchronous and a
    // one-shot callback must not run again without being explicitly posted.
    const auto before = FrameCallbacks::Now();
    CHECK(frames.Post(legacy, 50));
    CHECK(Wait(frames, 0) == 0);
    CHECK(Wait(frames, 1000) == 1);
    const auto again = frames.TakeDue(stamp);
    CHECK(again.size() == 1 && again[0].entry == legacy.entry);
    CHECK(stamp >= before + 50000000);
    CHECK(Wait(frames, 0) == 0);

    // Closing the owner's looper cancels the outstanding delayed callback.
    frames.Stop();
    CHECK(frames.Fd() == -1);
    CHECK(!frames.Start());
    CHECK(!frames.Post(wide, 0));
    CHECK(frames.TakeDue(stamp).empty());
    std::cout << "frame_callbacks_test: PASS\n";
}
