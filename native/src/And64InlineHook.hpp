#pragma once

#include <cstdint>

// Minimal self-contained ARM64 inline hooking helper.
// Overwrites the first 16 bytes of target with an absolute branch (LDR X17, #8; BR X17; .quad addr)
// and returns a trampoline with relocated PC-relative instructions for calling the original function.
bool A64HookFunction(void* symbol, void* replace, void** result);
