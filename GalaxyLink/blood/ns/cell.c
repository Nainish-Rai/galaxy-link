// Process-wide words that hold each Mac package's `std.hot` state handle. Main thread only.
#include <stdint.h>
static uint64_t cells[16];
uint64_t gl_cell_get(uint32_t i) { return i < 16 ? cells[i] : 0; }
void gl_cell_set(uint32_t i, uint64_t v) { if (i < 16) cells[i] = v; }
