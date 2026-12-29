// Process-wide words that hold each Mac package's `std.hot` state handle. Main thread only.
#include <CoreFoundation/CoreFoundation.h>
#include <stdint.h>
static uint64_t cells[16];
uint64_t gl_cell_get(uint32_t i) { return i < 16 ? cells[i] : 0; }
void gl_cell_set(uint32_t i, uint64_t v) { if (i < 16) cells[i] = v; }

// Runs `work` straight from the run loop. A modal dialog opened inside a main queue block would
// stop that queue, and every connection on it, until the dialog closed.
void gl_cell_outside(uint64_t ctx, void (*work)(uint64_t)) {
    CFRunLoopPerformBlock(CFRunLoopGetMain(), kCFRunLoopCommonModes, ^{ work(ctx); });
    CFRunLoopWakeUp(CFRunLoopGetMain());
}

// Blood cannot call a block it is handed.
void gl_cell_block0(void (^block)(void)) { block(); }
