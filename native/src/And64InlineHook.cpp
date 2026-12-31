#include "And64InlineHook.hpp"

#include <android/log.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cstdint>
#include <cstring>
#include <mutex>

#define LOG_TAG "MardestrellaHook"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr std::size_t kHookBytes = 16;      // 4 ARM64 instructions
constexpr std::size_t kHookInsns = 4;
constexpr std::size_t kMaxTrampolineInsns = 48; // generous room for relocations + jump back
constexpr std::size_t kTrampolineSlotBytes = kMaxTrampolineInsns * 4;
constexpr std::size_t kPoolSize = 64 * 1024; // ~340 slots

std::mutex g_hook_mutex;
std::mutex g_pool_mutex;
uint8_t* g_pool = nullptr;
std::size_t g_pool_used = 0;

bool IsShortTerminatorInsn(uint32_t insn) {
    // RET / RETAA / RETAB
    if ((insn & 0xFFFFFC1Fu) == 0xD65F0000u || insn == 0xD65F0BFFu || insn == 0xD65F0FFFu) {
        return true;
    }
    // Unconditional B (tail-call thunk)
    if ((insn & 0xFC000000u) == 0x14000000u) {
        return true;
    }
    // Indirect BR / BRAA / BRAB
    if ((insn & 0xFFFFFC1Fu) == 0xD61F0000u || (insn & 0xFEFFF800u) == 0xD61F0800u) {
        return true;
    }
    return false;
}

int64_t SignExtend(uint64_t val, unsigned bits);

bool BranchesIntoHookWindow(uint32_t insn, uint64_t pc, uint64_t start, uint64_t end) {
    uint64_t target = 0;
    bool is_branch = false;
    if ((insn & 0xFC000000u) == 0x14000000u) {
        // B
        const int64_t imm = SignExtend(insn & 0x03FFFFFFu, 26) << 2;
        target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        is_branch = true;
    } else if ((insn & 0xFF000010u) == 0x54000000u) {
        // B.cond
        const int64_t imm = SignExtend((insn >> 5) & 0x7FFFFu, 19) << 2;
        target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        is_branch = true;
    } else if ((insn & 0x7E000000u) == 0x34000000u) {
        // CBZ / CBNZ
        const int64_t imm = SignExtend((insn >> 5) & 0x7FFFFu, 19) << 2;
        target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        is_branch = true;
    } else if ((insn & 0x7E000000u) == 0x36000000u) {
        // TBZ / TBNZ
        const int64_t imm = SignExtend((insn >> 5) & 0x3FFFu, 14) << 2;
        target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        is_branch = true;
    }
    return is_branch && target >= start && target < end;
}

int64_t SignExtend(uint64_t val, unsigned bits) {
    const uint64_t shift = 64u - bits;
    return static_cast<int64_t>(val << shift) >> shift;
}

uint8_t* AllocTrampoline() {
    std::lock_guard<std::mutex> lock(g_pool_mutex);
    if (!g_pool || g_pool_used + kTrampolineSlotBytes > kPoolSize) {
        void* p = mmap(nullptr, kPoolSize, PROT_READ | PROT_WRITE | PROT_EXEC,
                       MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (p == MAP_FAILED) {
            LOGE("mmap trampoline pool failed");
            return nullptr;
        }
        g_pool = static_cast<uint8_t*>(p);
        g_pool_used = 0;
    }
    uint8_t* slot = g_pool + g_pool_used;
    g_pool_used += kTrampolineSlotBytes;
    return slot;
}

bool SetPageProt(void* addr, std::size_t len, int prot) {
    const long page = sysconf(_SC_PAGESIZE);
    const uintptr_t start = reinterpret_cast<uintptr_t>(addr) & ~(static_cast<uintptr_t>(page) - 1);
    const uintptr_t end = (reinterpret_cast<uintptr_t>(addr) + len + page - 1) & ~(static_cast<uintptr_t>(page) - 1);
    return mprotect(reinterpret_cast<void*>(start), end - start, prot) == 0;
}

// Emit: LDR X17, #8; BR X17; .quad target (16 bytes)
inline void EmitAbsJump(uint32_t*& out, uint64_t target) {
    *out++ = 0x58000051u; // LDR X17, [PC, #8]
    *out++ = 0xD61F0220u; // BR X17
    std::memcpy(out, &target, sizeof(target));
    out += 2;
}

// Emit: LDR X16, #8; BLR X16; B #12; .quad target (20 bytes)
inline void EmitAbsCall(uint32_t*& out, uint64_t target) {
    *out++ = 0x58000070u; // LDR X16, [PC, #12]
    *out++ = 0xD63F0200u; // BLR X16
    *out++ = 0x14000003u; // B +12 (skip .quad)
    std::memcpy(out, &target, sizeof(target));
    out += 2;
}

// Emit MOVZ/MOVK sequence loading full 64-bit immediate into rd (max 4 insns, 16 bytes)
inline void EmitMovImm64(uint32_t*& out, uint32_t rd, uint64_t imm) {
    // MOVZ rd, imm[15:0], lsl #0
    *out++ = 0xD2800000u | ((imm & 0xFFFFu) << 5) | (rd & 0x1Fu);
    if ((imm >> 16) & 0xFFFFu) {
        *out++ = 0xF2A00000u | (((imm >> 16) & 0xFFFFu) << 5) | (rd & 0x1Fu);
    }
    if ((imm >> 32) & 0xFFFFu) {
        *out++ = 0xF2C00000u | (((imm >> 32) & 0xFFFFu) << 5) | (rd & 0x1Fu);
    }
    if ((imm >> 48) & 0xFFFFu) {
        *out++ = 0xF2E00000u | (((imm >> 48) & 0xFFFFu) << 5) | (rd & 0x1Fu);
    }
}

bool RelocateInstruction(uint32_t insn, uint64_t pc, uint32_t*& out) {
    // Unconditional branch: B (0x14000000) / BL (0x94000000)
    if ((insn & 0x7C000000u) == 0x14000000u) {
        const bool is_link = (insn & 0x80000000u) != 0;
        const int64_t imm = SignExtend(insn & 0x03FFFFFFu, 26) << 2;
        const uint64_t target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        if (is_link) {
            EmitAbsCall(out, target);
        } else {
            EmitAbsJump(out, target);
        }
        return true;
    }

    // ADR (0x10000000) / ADRP (0x90000000)
    if ((insn & 0x1F000000u) == 0x10000000u) {
        const uint32_t rd = insn & 0x1Fu;
        const bool is_page = (insn & 0x80000000u) != 0;
        const uint64_t immlo = (insn >> 29) & 0x3u;
        const uint64_t immhi = (insn >> 5) & 0x7FFFFu;
        int64_t imm = SignExtend((immhi << 2) | immlo, 21);
        uint64_t target;
        if (is_page) {
            target = (pc & ~0xFFFull) + static_cast<uint64_t>(imm << 12);
        } else {
            target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        }
        EmitMovImm64(out, rd, target);
        return true;
    }

    // B.cond (0x54000000, bit4 == 0)
    if ((insn & 0xFF000010u) == 0x54000000u) {
        const int64_t imm = SignExtend((insn >> 5) & 0x7FFFFu, 19) << 2;
        const uint64_t target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        const uint32_t cond = insn & 0xFu;
        // B.cond +8 (taken -> abs jump); B +20 (not taken -> skip abs jump)
        *out++ = 0x54000040u | cond; // B.cond +8
        *out++ = 0x14000005u;        // B +20 (skip 4 words of EmitAbsJump)
        EmitAbsJump(out, target);
        return true;
    }

    // CBZ / CBNZ (0x34000000 / 0x35000000 / 0xB4000000 / 0xB5000000)
    if ((insn & 0x7E000000u) == 0x34000000u) {
        const int64_t imm = SignExtend((insn >> 5) & 0x7FFFFu, 19) << 2;
        const uint64_t target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        const uint32_t rewritten = (insn & 0xFF00001Fu) | (2u << 5); // offset +8
        *out++ = rewritten;
        *out++ = 0x14000005u; // B +20
        EmitAbsJump(out, target);
        return true;
    }

    // TBZ / TBNZ (0x36000000 / 0x37000000 / 0xB6000000 / 0xB7000000)
    if ((insn & 0x7E000000u) == 0x36000000u) {
        const int64_t imm = SignExtend((insn >> 5) & 0x3FFFu, 14) << 2;
        const uint64_t target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        const uint32_t rewritten = (insn & 0xFFF8001Fu) | (2u << 5); // offset +8
        *out++ = rewritten;
        *out++ = 0x14000005u; // B +20
        EmitAbsJump(out, target);
        return true;
    }

    // LDR (literal) GPR: 32/64/SW (opc 00/01/10, bit29:24 = 011000 -> mask 0x3F000000, value 0x18000000)
    if ((insn & 0x3F000000u) == 0x18000000u) {
        const uint32_t opc = (insn >> 30) & 0x3u;
        if (opc == 3u) return false; // PRFM (not supported)
        const uint32_t rt = insn & 0x1Fu;
        const int64_t imm = SignExtend((insn >> 5) & 0x7FFFFu, 19) << 2;
        const uint64_t target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        // Load address into X17 (Wait: if rt == 17, still safe because we dereference immediately)
        EmitMovImm64(out, 17, target);
        if (opc == 0u) {
            *out++ = 0xB9400220u | rt; // LDR Wt, [X17]
        } else if (opc == 1u) {
            *out++ = 0xF9400220u | rt; // LDR Xt, [X17]
        } else {
            *out++ = 0xB9800220u | rt; // LDRSW Xt, [X17]
        }
        return true;
    }

    // LDR (literal) SIMD/FP: S/D/Q (opc 00/01/10, bit29:24 = 011100 -> mask 0x3F000000, value 0x1C000000)
    if ((insn & 0x3F000000u) == 0x1C000000u) {
        const uint32_t opc = (insn >> 30) & 0x3u;
        const uint32_t rt = insn & 0x1Fu;
        const int64_t imm = SignExtend((insn >> 5) & 0x7FFFFu, 19) << 2;
        const uint64_t target = static_cast<uint64_t>(static_cast<int64_t>(pc) + imm);
        EmitMovImm64(out, 17, target);
        if (opc == 0u) {
            *out++ = 0xBD400220u | rt; // LDR St, [X17]
        } else if (opc == 1u) {
            *out++ = 0xFD400220u | rt; // LDR Dt, [X17]
        } else if (opc == 2u) {
            *out++ = 0x3DC00220u | rt; // LDR Qt, [X17]
        } else {
            return false;
        }
        return true;
    }

    // Normal position-independent instruction
    *out++ = insn;
    return true;
}

} // namespace

bool A64HookFunction(void* symbol, void* replace, void** result) {
    if (!symbol || !replace) {
        return false;
    }
    uintptr_t addr = reinterpret_cast<uintptr_t>(symbol);
    if ((addr & 3u) != 0) {
        LOGE("Unaligned target %p", symbol);
        return false;
    }

    std::lock_guard<std::mutex> hookLock(g_hook_mutex);
    const uint32_t* src = reinterpret_cast<const uint32_t*>(symbol);
    // Avoid overwriting short 4/8/12-byte functions or tail-call thunks into the adjacent function body
    for (std::size_t i = 0; i < 3; ++i) {
        if (IsShortTerminatorInsn(src[i])) {
            LOGE("Target %p is too short/thunk to hook safely (insn 0x%08x at +%zu)", symbol, src[i], i * 4);
            return false;
        }
    }
    // Reject functions with branches inside the first 16 bytes targeting [addr, addr + 16)
    const uint64_t winStart = static_cast<uint64_t>(addr);
    const uint64_t winEnd = static_cast<uint64_t>(addr + kHookBytes);
    for (std::size_t i = 0; i < kHookInsns; ++i) {
        if (BranchesIntoHookWindow(src[i], winStart + i * 4, winStart, winEnd)) {
            LOGE("Target %p has internal branch inside hook window (insn 0x%08x at +%zu)", symbol, src[i], i * 4);
            return false;
        }
    }

    // Check if trampoline is needed
    uint8_t* trampoline = nullptr;
    if (result) {
        trampoline = AllocTrampoline();
        if (!trampoline) return false;
        uint32_t* out = reinterpret_cast<uint32_t*>(trampoline);
        for (std::size_t i = 0; i < kHookInsns; ++i) {
            const uint64_t pc = static_cast<uint64_t>(addr + i * 4);
            if (!RelocateInstruction(src[i], pc, out)) {
                LOGE("Unsupported instruction 0x%08x at %p+%zu", src[i], symbol, i * 4);
                return false;
            }
            if (static_cast<std::size_t>(reinterpret_cast<uint8_t*>(out) - trampoline) + 24 > kTrampolineSlotBytes) {
                LOGE("Trampoline overflow at %p", symbol);
                return false;
            }
        }
        EmitAbsJump(out, static_cast<uint64_t>(addr + kHookBytes));
        __builtin___clear_cache(reinterpret_cast<char*>(trampoline), reinterpret_cast<char*>(out));
        *result = trampoline;
    }

    if (!SetPageProt(symbol, kHookBytes, PROT_READ | PROT_WRITE | PROT_EXEC)) {
        LOGE("mprotect RWX failed for %p", symbol);
        return false;
    }

    uint32_t* target = reinterpret_cast<uint32_t*>(symbol);
    const uint64_t dest = static_cast<uint64_t>(reinterpret_cast<uintptr_t>(replace));
    const uint32_t destLo = static_cast<uint32_t>(dest & 0xFFFFFFFFull);
    const uint32_t destHi = static_cast<uint32_t>(dest >> 32);
    __atomic_store_n(target + 2, destLo, __ATOMIC_RELAXED);
    __atomic_store_n(target + 3, destHi, __ATOMIC_RELAXED);
    __asm__ volatile("dmb ishst" ::: "memory");
    if ((addr & 7u) == 0) {
        const uint64_t stub = (static_cast<uint64_t>(0xD61F0220u) << 32) | 0x58000051u;
        __atomic_store_n(reinterpret_cast<uint64_t*>(target), stub, __ATOMIC_RELEASE);
    } else {
        __atomic_store_n(target + 1, 0xD61F0220u, __ATOMIC_RELEASE);
        __asm__ volatile("dmb ishst" ::: "memory");
        __atomic_store_n(target + 0, 0x58000051u, __ATOMIC_RELEASE);
    }
    __builtin___clear_cache(reinterpret_cast<char*>(symbol), reinterpret_cast<char*>(symbol) + kHookBytes);
    SetPageProt(symbol, kHookBytes, PROT_READ | PROT_EXEC);
    return true;
}
