/* The C side of px_kernels.S: CPU check, threads over the frames, frames shorter than a vector. Called by
 * harness/pxkern.py through ctypes. Every array is C-contiguous uint8 unless its type says otherwise. */
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef uint8_t u8;
void pzk_aba(const u8 *base, const u8 *cur, const u8 *const *next, long K, u8 *out, long n, long t);
long pzk_count_ge(const u8 *a, const u8 *b, long n, long t);
long pzk_sum(const u8 *a, long n);

#define MAXK 64
#define MAX_THREADS 4 /* bound by memory bandwidth, not by cores */

int pz_px_ok(void) { return __builtin_cpu_supports("avx2"); }

/* one blink mask: f[0] = base, f[1] = cur, f[2 .. K + 1] = the next frames; t in 1..255 */
int pz_aba(const u8 *const *f, long K, u8 *out, long n, long t) {
    if (K < 0 || K > MAXK || t < 1 || t > 255) return -1;
    if (n >= 32) {
        pzk_aba(f[0], f[1], f + 2, K, out, n, t);
    } else if (n > 0) { /* shorter than a vector: through padded copies */
        u8 pad[MAXK + 2][32], o[32];
        const u8 *p[MAXK + 2];
        memset(pad, 0, sizeof pad);
        for (long k = 0; k < K + 2; k++) { memcpy(pad[k], f[k], n); p[k] = pad[k]; }
        pzk_aba(p[0], p[1], p + 2, K, o, 32, t);
        memcpy(out, o, n);
    }
    return 0;
}

struct job {
    void (*fn)(struct job *, long);
    long from, to, next;
    const u8 *f, *trans;
    u8 *out;
    long n, h, w, K, t, g;
    int64_t *per_frame, *change, *cells;
};

static void *worker(void *p) {
    struct job *j = p;
    long i;
    while ((i = __atomic_fetch_add(&j->next, 1, __ATOMIC_RELAXED)) < j->to) j->fn(j, i);
    return 0;
}

static void run(struct job *j) {
    pthread_t th[MAX_THREADS];
    long cores = sysconf(_SC_NPROCESSORS_ONLN), want = cores < MAX_THREADS ? cores : MAX_THREADS, started = 0;
    j->next = j->from;
    for (long k = 1; k < want && k < j->to - j->from; k++)
        if (pthread_create(&th[started], 0, worker, j) == 0) started++;
    worker(j);
    for (long k = 0; k < started; k++) pthread_join(th[k], 0);
}

static void trans_frame(struct job *j, long i) {
    long px = j->h * j->w;
    const u8 *p[MAXK + 2];
    for (long k = 0; k < j->K + 2; k++) p[k] = j->f + (i - 1 + k) * px;
    pz_aba(p, j->K, j->out + i * px, px, j->t);
}

/* f: n frames of h x w; out the same shape, 1 where frame i blinks (frames 0 and the last K stay 0) */
int pz_transients(const u8 *f, u8 *out, long n, long h, long w, long t, long K) {
    if (K < 0 || K > MAXK || t < 1 || t > 255) return -1;
    long px = h * w, last = n - K; /* frames 1 .. last - 1 have K frames after them */
    if (last < 1) last = 1;
    if (n > 0) memset(out, 0, px);
    for (long i = last; i < n; i++) memset(out + i * px, 0, px);
    struct job j = {.fn = trans_frame, .from = 1, .to = last, .f = f, .out = out, .n = n, .h = h, .w = w, .K = K, .t = t};
    if (n > 1) run(&j);
    return 0;
}

static void stats_frame(struct job *j, long i) {
    long h = j->h, w = j->w, g = j->g, px = h * w, gh = h / g, gw = w / g;
    const u8 *tr = j->trans + i * px;
    int64_t *c = j->cells + i * gh * gw;
    j->per_frame[i] = pzk_sum(tr, px);
    if (i + 1 < j->n) j->change[i] = pzk_count_ge(j->f + i * px, j->f + (i + 1) * px, px, j->t);
    memset(c, 0, sizeof *c * gh * gw);
    if (!j->per_frame[i]) return;
    for (long y = 0; y < gh * g; y++)
        for (long x = 0; x < gw; x++) c[(y / g) * gw + x] += pzk_sum(tr + y * w + x * g, g);
}

/* per_frame[n]: transient pixels; change[n - 1]: pixels that moved by >= t to the next frame;
 * cells[n][h / g][w / g]: transient pixels per g x g cell */
int pz_frame_stats(const u8 *f, const u8 *trans, long n, long h, long w, long g, long t,
                   int64_t *per_frame, int64_t *change, int64_t *cells) {
    if (g < 1 || t < 1 || t > 255) return -1;
    struct job j = {.fn = stats_frame, .from = 0, .to = n, .f = f, .trans = trans, .n = n, .h = h, .w = w, .g = g, .t = t,
                    .per_frame = per_frame, .change = change, .cells = cells};
    run(&j);
    return 0;
}
