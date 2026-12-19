#include "armbat/performance.h"
#include <cassert>
#include <thread>
#include <vector>
int main() {
    using namespace armbat::performance;
    RecordSwap(true); RecordDraw();
    assert(swaps == 0 && draws == 0);
    enabled = true;
    RecordSwap(false);
    assert(swaps == 0);
    std::vector<std::thread> workers;
    for (int i = 0; i < 4; ++i) workers.emplace_back([] {
        for (int j = 0; j < 10000; ++j) { RecordSwap(true); RecordDraw(); }
    });
    for (auto& worker : workers) worker.join();
    assert(swaps == 40000 && draws == 40000);
    enabled = false;
    RecordSwap(true); RecordDraw();
    assert(swaps == 40000 && draws == 40000);
}
