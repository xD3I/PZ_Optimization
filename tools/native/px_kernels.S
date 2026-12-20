# Pixel kernels of the flicker tools (harness/pxkern.py), x86-64 AVX2, System V calling convention, GNU as syntax.
# Only volatile registers are used. px_driver.c checks the CPU, splits the frames over threads and calls these.
        .intel_syntax noprefix
        .section .rodata
        .balign 32
ones:   .fill 32, 1, 1

        .text

# |\a - \b| of unsigned bytes into \d (\x is a scratch register)
        .macro ABSDIFF d, a, b, x
        vpsubusb \d, \a, \b
        vpsubusb \x, \b, \a
        vpor    \d, \d, \x
        .endm

# void pzk_aba(const u8 *base, const u8 *cur, const u8 *const *next, long K, u8 *out, long n, long t)
#   out[i] = 1 when cur differs from base by >= t and one of the next K frames is back within t/2 of base while every
#   frame before it stayed >= t away (a blink: A -> B -> A). n >= 32; the last vector overlaps the one before it.
        .globl  pzk_aba
        .type   pzk_aba, @function
        .balign 32
pzk_aba:
        mov     eax, dword ptr [rsp + 8]
        vmovd   xmm7, eax
        vpbroadcastb ymm7, xmm7                 # t
        shr     eax, 1
        vmovd   xmm6, eax
        vpbroadcastb ymm6, xmm6                 # t / 2
        xor     eax, eax                        # i
.Laba_vec:
        vmovdqu ymm0, [rdi + rax]               # base
        vmovdqu ymm1, [rsi + rax]
        ABSDIFF ymm2, ymm0, ymm1, ymm3
        vpmaxub ymm3, ymm2, ymm7
        vpcmpeqb ymm3, ymm3, ymm2               # away = d >= t
        vpxor   xmm4, xmm4, xmm4                # hit
        xor     r10d, r10d                      # k
        jmp     .Laba_test
        .balign 16
.Laba_next:
        mov     r11, [rdx + r10 * 8]
        vmovdqu ymm1, [r11 + rax]
        ABSDIFF ymm2, ymm0, ymm1, ymm5
        vpmaxub ymm5, ymm2, ymm6
        vpcmpeqb ymm5, ymm5, ymm2               # d >= t / 2: not back
        vpandn  ymm5, ymm5, ymm3                # back & away
        vpor    ymm4, ymm4, ymm5
        vpmaxub ymm5, ymm2, ymm7
        vpcmpeqb ymm5, ymm5, ymm2               # d >= t
        vpand   ymm3, ymm3, ymm5
        inc     r10
.Laba_test:
        cmp     r10, rcx
        jge     .Laba_store
        vptest  ymm3, ymm3                      # nothing in this vector is away any more: done with it
        jnz     .Laba_next
.Laba_store:
        vpand   ymm4, ymm4, [rip + ones]
        vmovdqu [r8 + rax], ymm4
        add     rax, 32
        cmp     rax, r9
        jge     .Laba_done
        lea     r10, [r9 - 32]
        cmp     rax, r10
        cmovg   rax, r10
        jmp     .Laba_vec
.Laba_done:
        vzeroupper
        ret
        .size   pzk_aba, . - pzk_aba

# long pzk_count_ge(const u8 *a, const u8 *b, long n, long t): how many bytes differ by >= t
        .globl  pzk_count_ge
        .type   pzk_count_ge, @function
        .balign 32
pzk_count_ge:
        vmovd   xmm7, ecx
        vpbroadcastb ymm7, xmm7
        vpxor   xmm6, xmm6, xmm6
        vpxor   xmm5, xmm5, xmm5                # four 64-bit sums
        xor     r8d, r8d
        mov     r9, rdx
        and     r9, -32
        jz      .Lcnt_tail
.Lcnt_vec:
        vmovdqu ymm0, [rdi + r8]
        vmovdqu ymm1, [rsi + r8]
        ABSDIFF ymm2, ymm0, ymm1, ymm3
        vpmaxub ymm3, ymm2, ymm7
        vpcmpeqb ymm3, ymm3, ymm2
        vpand   ymm3, ymm3, [rip + ones]
        vpsadbw ymm3, ymm3, ymm6
        vpaddq  ymm5, ymm5, ymm3
        add     r8, 32
        cmp     r8, r9
        jb      .Lcnt_vec
.Lcnt_tail:
        vextracti128 xmm0, ymm5, 1
        vpaddq  xmm0, xmm0, xmm5
        vpsrldq xmm1, xmm0, 8
        vpaddq  xmm0, xmm0, xmm1
        vmovq   rax, xmm0
        vzeroupper
.Lcnt_byte:
        cmp     r8, rdx
        jge     .Lcnt_done
        movzx   r9d, byte ptr [rdi + r8]
        movzx   r10d, byte ptr [rsi + r8]
        sub     r9d, r10d
        mov     r10d, r9d
        neg     r10d
        cmovs   r10d, r9d                       # |a - b|
        xor     r11d, r11d
        cmp     r10d, ecx
        setge   r11b
        add     rax, r11
        inc     r8
        jmp     .Lcnt_byte
.Lcnt_done:
        ret
        .size   pzk_count_ge, . - pzk_count_ge

# long pzk_sum(const u8 *a, long n): sum of the bytes
        .globl  pzk_sum
        .type   pzk_sum, @function
        .balign 32
pzk_sum:
        vpxor   xmm6, xmm6, xmm6
        vpxor   xmm5, xmm5, xmm5
        xor     r8d, r8d
        mov     r9, rsi
        and     r9, -32
        jz      .Lsum_tail
.Lsum_vec:
        vpsadbw ymm0, ymm6, [rdi + r8]
        vpaddq  ymm5, ymm5, ymm0
        add     r8, 32
        cmp     r8, r9
        jb      .Lsum_vec
.Lsum_tail:
        vextracti128 xmm0, ymm5, 1
        vpaddq  xmm0, xmm0, xmm5
        vpsrldq xmm1, xmm0, 8
        vpaddq  xmm0, xmm0, xmm1
        vmovq   rax, xmm0
        vzeroupper
.Lsum_byte:
        cmp     r8, rsi
        jge     .Lsum_done
        movzx   r9d, byte ptr [rdi + r8]
        add     rax, r9
        inc     r8
        jmp     .Lsum_byte
.Lsum_done:
        ret
        .size   pzk_sum, . - pzk_sum

        .section .note.GNU-stack, "", @progbits
