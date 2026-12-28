// The loops of the run-analysis tools (harness/runio.py is the only caller; analyze.py, grafana/ingest.py, liquid-cost.py,
// ppl/capture.py ... go through it). A shared library.
//
// The rule that keeps the results identical to the Python they replace: this file reads only plain input (ASCII, whole
// decimal numbers of at most 18 digits, no blanks inside a number). Anything else (a NUL from a crash, "nan", "1_000", a
// carriage return) makes the function return null, and the caller runs its Python path, which decides what it means.
// Numbers are correctly rounded both ways as in CPython (float(), repr()), sums are exact (math.fsum, statistics.mean).
// Built with -ffp-contract=off: a fused multiply-add on arm64 would change the last digit.
#include <algorithm>
#include <charconv>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace {

struct File {  // the whole file: read, so that a file cut short meanwhile is no SIGBUS; a film (8 GB and more) is mapped
    const char *p = nullptr;
    size_t n = 0;
    bool ok = false, mapped;
    explicit File(const char *path, bool map = false) : mapped(map) {
        int fd = open(path, O_RDONLY);
        if (fd < 0) return;
        struct stat st;
        if (fstat(fd, &st) == 0 && S_ISREG(st.st_mode)) {
            size_t size = static_cast<size_t>(st.st_size);
            if (map) {
                void *m = size ? mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0) : MAP_FAILED;
                if (m != MAP_FAILED) {
                    p = static_cast<const char *>(m);
                    n = size;
                    ok = true;
                    madvise(m, n, MADV_SEQUENTIAL);
                }
            } else if (char *m = static_cast<char *>(malloc(size + 1))) {
                p = m;
                ssize_t r = 1;
                while (n < size && (r = read(fd, m + n, size - n)) > 0) n += static_cast<size_t>(r);
                ok = r >= 0;
            }
        }
        close(fd);
    }
    ~File() { if (mapped) { if (p) munmap(const_cast<char *>(p), n); } else free(const_cast<char *>(p)); }
    File(const File &) = delete;
    File &operator=(const File &) = delete;
};

// ASCII with \n and \t as the only control characters: str.splitlines(), split() and the encoding cannot differ from ours
bool plain(const char *p, size_t n) {
    unsigned bad = 0;
    for (size_t i = 0; i < n; i++) {
        unsigned char c = static_cast<unsigned char>(p[i]);
        bad |= static_cast<unsigned>(c >= 0x7f) | (static_cast<unsigned>(c < 0x20) & static_cast<unsigned>(c != '\n') & static_cast<unsigned>(c != '\t'));
    }
    return !bad;
}

bool digit(char c) { return c >= '0' && c <= '9'; }

enum Kind { BAD = -1, MISSING = 0, INT = 1, REAL = 2 };

const double P10[] = {1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22};

// one cell. INT: -?digits (18 at most), REAL: what else float() takes and is a plain decimal, MISSING: text float() refuses
// for sure (empty, or a first letter that starts no number), BAD: the Python side has to look at it
Kind number(const char *s, const char *e, double &d, int64_t &v) {
    if (s == e) return MISSING;
    const char *b = s;
    bool neg = *s == '-';
    if (neg) s++;
    if (s == e) return MISSING;  // "-"
    if (!digit(*s) && *s != '.') {
        char c = static_cast<char>(*s | 0x20);
        return c >= 'a' && c <= 'z' && c != 'n' && c != 'i' && !neg ? MISSING : BAD;
    }
    uint64_t m = 0;
    int nd = 0, frac = 0;
    const char *q = s;
    for (; q < e && digit(*q); q++, nd++) if (nd < 19) m = m * 10 + static_cast<uint64_t>(*q - '0');
    if (q == e) {
        if (nd > 18) return BAD;
        v = neg ? -static_cast<int64_t>(m) : static_cast<int64_t>(m);
        d = neg ? -static_cast<double>(m) : static_cast<double>(m);  // -0 too
        return INT;
    }
    int whole = nd;
    if (*q == '.') {
        q++;
        for (; q < e && digit(*q); q++, nd++, frac++) if (nd < 19) m = m * 10 + static_cast<uint64_t>(*q - '0');
        if (whole + frac == 0) return BAD;
    }
    if (q == e && nd <= 15 && frac <= 22) {  // both exact in a double: one correctly rounded division
        d = static_cast<double>(m) / P10[frac];
        if (neg) d = -d;
        return REAL;
    }
    if (q < e) {
        if ((*q | 0x20) != 'e') return BAD;
        const char *x = q + 1;
        if (x < e && (*x == '-' || *x == '+')) x++;
        if (x == e) return BAD;
        for (; x < e; x++) if (!digit(*x)) return BAD;
    }
    char buf[64];
    size_t n = static_cast<size_t>(e - b);
    if (n >= sizeof buf) return BAD;
    memcpy(buf, b, n);
    buf[n] = 0;
    char *end;
    d = strtod(buf, &end);  // CPython never calls setlocale(LC_NUMERIC): the "C" locale
    return end == buf + n && std::isfinite(d) ? REAL : BAD;
}

struct Column {
    std::vector<double> d;
    std::vector<int64_t> i;
    int64_t missing = 0, real = 0;
};

struct Table {
    std::vector<Column> col;
    std::vector<std::string> notes;  // "<row> <the # line>"
    std::string text, header;
    int64_t rows = 0, ragged = 0, cut = 0, skipped = 0;
};

// repr(float)
char *repr(char *o, double d) {
    char t[40];
    auto r = std::to_chars(t, t + sizeof t, d, std::chars_format::scientific);
    char *q = t;
    if (*q == '-') *o++ = *q++;
    char dig[24];
    int n = 0;
    for (; q < r.ptr && *q != 'e'; q++) if (*q != '.') dig[n++] = *q;
    int x = atoi(std::string(q + 1, r.ptr).c_str());
    while (n > 1 && dig[n - 1] == '0') n--;
    if (x >= -4 && x < 16) {
        if (x < 0) {
            *o++ = '0';
            *o++ = '.';
            for (int k = -1; k > x; k--) *o++ = '0';
            for (int k = 0; k < n; k++) *o++ = dig[k];
        } else {
            for (int k = 0; k <= x; k++) *o++ = k < n ? dig[k] : '0';
            *o++ = '.';
            if (n > x + 1) for (int k = x + 1; k < n; k++) *o++ = dig[k];
            else *o++ = '0';
        }
        return o;
    }
    *o++ = dig[0];
    if (n > 1) {
        *o++ = '.';
        for (int k = 1; k < n; k++) *o++ = dig[k];
    }
    *o++ = 'e';
    *o++ = x < 0 ? '-' : '+';
    return o + snprintf(o, 8, "%02d", abs(x));
}

char *dec(char *o, int64_t v) { return std::to_chars(o, o + 24, v).ptr; }

// ingest.py's ts(): "%Y-%m-%d %H:%M:%S.uuuuuu+00" of an epoch time; the date part is kept from row to row
struct Stamp {
    int64_t last = INT64_MIN;
    char date[80];
    char *put(char *o, double t) {
        double f = std::floor(t);
        int64_t s = static_cast<int64_t>(f);
        int64_t us = static_cast<int64_t>(std::nearbyint((t - f) * 1e6));
        if (us >= 1000000) { s++; us -= 1000000; }
        if (s != last) {
            time_t tt = static_cast<time_t>(s);
            struct tm g;
            gmtime_r(&tt, &g);
            snprintf(date, sizeof date, "%04d-%02d-%02d %02d:%02d:%02d", (g.tm_year + 1900) % 10000, g.tm_mon + 1, g.tm_mday, g.tm_hour, g.tm_min, g.tm_sec);
            last = s;
        }
        memcpy(o, date, 19);
        o += 19;
        *o++ = '.';
        for (int64_t p = 100000; p; p /= 10) *o++ = static_cast<char>('0' + us / p % 10);
        memcpy(o, "+00", 3);
        return o + 3;
    }
};

char *hand(const std::string &s, int64_t *len) {
    char *r = static_cast<char *>(malloc(s.size() + 1));
    if (!r) return nullptr;
    memcpy(r, s.data(), s.size());
    r[s.size()] = 0;
    *len = static_cast<int64_t>(s.size());
    return r;
}

using u128 = unsigned __int128;
using i128 = __int128;

// d * 2^80 as an integer, or false when it is not one / too large
bool fixed(double d, i128 &out) {
    if (d == 0) { out = 0; return true; }
    if (!std::isfinite(d)) return false;
    int e;
    double m = std::frexp(d, &e);
    int64_t mi = static_cast<int64_t>(std::ldexp(m, 53));
    int sh = e - 53 + 80;
    if (sh < 0) {
        int z = __builtin_ctzll(static_cast<uint64_t>(mi < 0 ? -mi : mi));
        if (-sh > z) return false;
        out = mi >> -sh;  // exact: only zero bits go
        return true;
    }
    if (sh > 46) return false;
    out = static_cast<i128>(mi) * (static_cast<i128>(1) << sh);
    return true;
}

// numpy's float32 pairwise summation (np.add.reduce over a contiguous array), fed with |lum(k + 1) - lum(k)| of an 8-bit
// RGBA film without holding it: the recursion asks for its leaves from left to right
struct Diff {
    const uint8_t *film;
    size_t stride, w, h, x0, y0, cw, ch;
    std::vector<float> prev, cur, d;
    size_t frame = 0, at = 0, len = 0;
    int64_t *jumps;

    // glReadPixels: the bottom row first
    const uint8_t *row(size_t f, size_t y) const { return film + f * stride + (h - 1 - y) * w * 4 + x0 * 4; }
    void lum(size_t f, std::vector<float> &out) const {
        for (size_t y = 0; y < ch; y++) {
            const uint8_t *p = row(f, y0 + y);
            float *o = out.data() + y * cw;
            for (size_t x = 0; x < cw; x++) {
                float r = static_cast<float>(p[x * 4]) * 0.299f, g = static_cast<float>(p[x * 4 + 1]) * 0.587f, b = static_cast<float>(p[x * 4 + 2]) * 0.114f;
                o[x] = (r + g) + b;
            }
        }
    }
    void next() {
        std::swap(prev, cur);
        lum(frame + 1, cur);
        int64_t n = 0;
        for (size_t i = 0; i < len; i++) {
            float v = std::fabs(cur[i] - prev[i]);
            d[i] = v;
            n += v > 24.0f;
        }
        jumps[frame++] = n;
        at = 0;
    }
    const float *take(size_t n, float *tmp) {
        if (at == len) next();
        if (at + n <= len) {
            const float *r = d.data() + at;
            at += n;
            return r;
        }
        for (size_t i = 0; i < n;) {
            if (at == len) next();
            size_t k = std::min(n - i, len - at);
            memcpy(tmp + i, d.data() + at, k * sizeof(float));
            i += k;
            at += k;
        }
        return tmp;
    }
    float sum(size_t n) {
        if (n > 128) {
            size_t a = n / 2;
            a -= a % 8;
            float l = sum(a);
            return l + sum(n - a);
        }
        float tmp[128];
        const float *a = take(n, tmp);
        if (n < 8) {
            float r = 0;
            for (size_t i = 0; i < n; i++) r += a[i];
            return r;
        }
        float r[8];
        for (int k = 0; k < 8; k++) r[k] = a[k];
        size_t i = 8;
        for (; i < n - n % 8; i += 8) for (int k = 0; k < 8; k++) r[k] += a[i + static_cast<size_t>(k)];
        float s = ((r[0] + r[1]) + (r[2] + r[3])) + ((r[4] + r[5]) + (r[6] + r[7]));
        for (; i < n; i++) s += a[i];
        return s;
    }
};

}  // namespace

extern "C" {

void pzr_free(void *p) { free(p); }
void pzr_table_free(Table *t) { delete t; }

// A file of numbers. sep 0 = blanks, as str.split() does. Lines that start with '#' are kept as notes. With a prefix, the
// table starts after the first line that starts with it (its header). A line with fewer than `least` cells is skipped, of
// the others the first `keep` cells are stored (0 = as many as the header, or the first row, has); ragged = rows whose
// number of cells is not the first row's, cut = the last row had no line end, skipped = lines without a row (empty, too short).
Table *pzr_table(const char *path, const char *prefix, char sep, int least, int keep) {
    File f(path);
    if (!f.ok || !plain(f.p, f.n)) return nullptr;
    auto *t = new Table;
    const char *p = f.p, *end = f.p + f.n;
    size_t pl = prefix ? strlen(prefix) : 0;
    size_t cells0 = 0;
    std::vector<std::pair<const char *, const char *>> c;
    auto cut = [&](const char *a, const char *b) {
        c.clear();
        if (sep) {
            for (const char *s = a;; s++) {
                const char *q = static_cast<const char *>(memchr(s, sep, static_cast<size_t>(b - s)));
                c.emplace_back(s, q ? q : b);
                if (!q) return;
                s = q;
            }
        }
        for (const char *s = a; s < b;) {
            while (s < b && (*s == ' ' || *s == '\t')) s++;
            if (s == b) return;
            const char *q = s;
            while (q < b && *q != ' ' && *q != '\t') q++;
            c.emplace_back(s, q);
            s = q;
        }
    };
    bool open = pl == 0;
    while (p < end) {
        const char *nl = static_cast<const char *>(memchr(p, '\n', static_cast<size_t>(end - p)));
        const char *e = nl ? nl : end;
        const char *a = p;
        p = nl ? nl + 1 : end;
        if (!open) {
            if (static_cast<size_t>(e - a) >= pl && memcmp(a, prefix, pl) == 0) {
                open = true;
                t->header.assign(a, e);
                cut(a, e);
                if (!keep) keep = static_cast<int>(c.size());
                if (least < 0) least = static_cast<int>(c.size());
            } else t->notes.push_back("-1 " + std::string(a, e));
            continue;
        }
        if (a < e && *a == '#') {
            t->notes.push_back(std::to_string(t->rows) + " " + std::string(a, e));
            continue;
        }
        cut(a, e);
        if (static_cast<int>(c.size()) < least || c.empty() || a == e) { t->skipped++; continue; }
        if (t->col.empty()) {
            if (!keep) keep = static_cast<int>(c.size());
            t->col.resize(static_cast<size_t>(keep));
            size_t guess = f.n / static_cast<size_t>(e - a + 1) + 16;
            for (auto &x : t->col) { x.d.reserve(guess); }
        }
        if (!cells0) cells0 = c.size();
        t->ragged += c.size() != cells0;
        t->cut = !nl;
        for (size_t k = 0; k < t->col.size(); k++) {
            Column &x = t->col[k];
            double d = NAN;
            int64_t v = 0;
            Kind g = k < c.size() ? number(c[k].first, c[k].second, d, v) : MISSING;
            if (g == BAD) { delete t; return nullptr; }
            if (g == MISSING) { x.missing++; d = NAN; }
            if (g == REAL) x.real++;
            x.d.push_back(d);
            // the integers beside the doubles only where a double cannot hold them
            if (g == INT && static_cast<int64_t>(d) != v) {
                if (x.i.empty()) for (size_t r = 0; r + 1 < x.d.size(); r++) x.i.push_back(std::isnan(x.d[r]) ? 0 : static_cast<int64_t>(x.d[r]));
                x.i.push_back(v);
            } else if (!x.i.empty()) x.i.push_back(g == INT ? v : 0);
        }
        t->rows++;
    }
    if (!open) t->rows = -1;
    for (auto &s : t->notes) t->text += s + "\n";
    return t;
}

int64_t pzr_info(const Table *t, int what) {
    switch (what) {
        case 0: return t->rows;
        case 1: return static_cast<int64_t>(t->col.size());
        case 2: return t->ragged;
        case 3: return t->cut;
        case 4: return t->skipped;
        default: return -1;
    }
}
const char *pzr_text(const Table *t, int what) { return what ? t->text.c_str() : t->header.c_str(); }

const double *pzr_col(const Table *t, int c, int64_t *missing, int64_t *real) {
    const Column &x = t->col[static_cast<size_t>(c)];
    *missing = x.missing;
    *real = x.real;
    return x.d.data();
}

int64_t pzr_ints(const Table *t, int c, int64_t *out) {  // 0 = the column is not all whole numbers
    const Column &x = t->col[static_cast<size_t>(c)];
    if (x.missing || x.real) return 0;
    if (!x.i.empty()) memcpy(out, x.i.data(), x.i.size() * 8);
    else for (size_t k = 0; k < x.d.size(); k++) out[k] = static_cast<int64_t>(x.d[k]);
    return 1;
}

// v[lo..hi) without the missing cells, sorted, into out; returns how many
int64_t pzr_sorted(const double *v, int64_t n, double scale, double *out) {
    int64_t k = 0;
    for (int64_t i = 0; i < n; i++) if (!std::isnan(v[i])) out[k++] = v[i] * scale;
    std::sort(out, out + k);
    return k;
}

void pzr_divide(const int64_t *v, int64_t n, double by, double *out) {
    for (int64_t i = 0; i < n; i++) out[i] = static_cast<double>(v[i]) / by;
}

// the exact sum of v * scale (diff: of |next - this|) times 2^80 in sum[2], of the squares times 2^160 in sq[4] (two's
// complement, low limb first); 0 = a value outside the fixed point
int64_t pzr_exact(const double *v, int64_t n, double scale, int diff, uint64_t *sum, uint64_t *sq) {
    if (n > (1 << 24)) return 0;
    i128 s = 0;
    uint64_t q[4] = {0, 0, 0, 0};
    const double limit = std::ldexp(1.0, n > (1 << 17) ? 22 : 29);  // the sum stays under 2^126, that of the squares under 2^235
    for (int64_t i = 0; i < n - (diff ? 1 : 0); i++) {
        double d = v[i] * scale;
        if (diff) d = std::fabs(v[i + 1] * scale - d);
        i128 x;
        if (!(std::fabs(d) < limit) || !fixed(d, x)) return 0;
        s += x;
        if (sq) {
            u128 a = static_cast<u128>(x < 0 ? -x : x);
            uint64_t l = static_cast<uint64_t>(a), h = static_cast<uint64_t>(a >> 64);
            u128 ll = static_cast<u128>(l) * l, lh = static_cast<u128>(l) * h, hh = static_cast<u128>(h) * h;
            uint64_t r[4] = {static_cast<uint64_t>(ll), static_cast<uint64_t>(ll >> 64), static_cast<uint64_t>(hh), static_cast<uint64_t>(hh >> 64)};
            for (int two = 0; two < 2; two++) {
                u128 c = static_cast<u128>(r[1]) + static_cast<uint64_t>(lh);
                r[1] = static_cast<uint64_t>(c);
                c = static_cast<u128>(r[2]) + static_cast<uint64_t>(lh >> 64) + static_cast<uint64_t>(c >> 64);
                r[2] = static_cast<uint64_t>(c);
                r[3] += static_cast<uint64_t>(c >> 64);
            }
            u128 c = 0;
            for (int k = 0; k < 4; k++) {
                c += static_cast<u128>(q[k]) + r[k];
                q[k] = static_cast<uint64_t>(c);
                c >>= 64;
            }
        }
    }
    sum[0] = static_cast<uint64_t>(static_cast<u128>(s));
    sum[1] = static_cast<uint64_t>(static_cast<u128>(s) >> 64);
    if (sq) memcpy(sq, q, sizeof q);
    return 1;
}

// rows of a COPY block: <lead><ts(t)> <t - origin> <ts(route + (t - origin))> then the columns, tab-separated, as ingest.py's
// copy_block writes them. spec, a letter a column: d double (NaN = \N), q int64 (its minimum = \N), b the same as t / f,
// s int32 index into the strings (-1 = \N). t null = no time columns.
char *pzr_copy(const char *lead, const double *t, int64_t n, double origin, double route, const char *spec, const void *const *cols,
               const char *const *strings, int64_t *len) {
    int nc = static_cast<int>(strlen(spec));
    if (!std::isfinite(origin)) return nullptr;
    size_t ll = strlen(lead), widest = 0;
    int ns = 0;
    std::vector<std::vector<std::string_view>> dict(static_cast<size_t>(nc));
    for (int c = 0; c < nc; c++) if (spec[c] == 's') {
        const char *all = strings[ns++];  // entries end with \n (the cells are escaped: no raw \n inside)
        while (*all) {
            const char *e = strchr(all, '\n');
            if (!e) return nullptr;
            dict[static_cast<size_t>(c)].emplace_back(all, static_cast<size_t>(e - all));
            widest = std::max(widest, static_cast<size_t>(e - all));
            all = e + 1;
        }
    }
    size_t row = ll + 96 + static_cast<size_t>(nc) * 32 + static_cast<size_t>(ns) * widest, cap = 1 << 20, at = 0;
    cap = std::max(cap, row * 2);
    char *buf = static_cast<char *>(malloc(cap));
    Stamp a, b;
    for (int64_t i = 0; buf && i < n; i++) {
        if (at + row > cap) {
            cap = cap * 2;
            char *q = static_cast<char *>(realloc(buf, cap));
            if (!q) { free(buf); return nullptr; }
            buf = q;
        }
        char *o = buf + at;
        memcpy(o, lead, ll);
        o += ll;
        if (t) {
            double rel = t[i] - origin, r2 = route + rel;
            // 1970 .. 9999; outside, strftime's own rules
            if (!(t[i] >= 0 && t[i] < 2.5e11 && r2 >= 0 && r2 < 2.5e11)) { free(buf); return nullptr; }
            o = a.put(o, t[i]);
            *o++ = '\t';
            o = repr(o, rel);
            *o++ = '\t';
            o = b.put(o, r2);
        }
        for (int c = 0; c < nc; c++) {
            if (c || t) *o++ = '\t';
            bool null = false;
            switch (spec[c]) {
                case 'd': {
                    double d = static_cast<const double *>(cols[c])[i];
                    if (std::isfinite(d)) o = repr(o, d); else null = true;
                    break;
                }
                case 'q': case 'b': {
                    int64_t v = static_cast<const int64_t *>(cols[c])[i];
                    if (v == INT64_MIN) null = true;
                    else if (spec[c] == 'b') *o++ = v ? 't' : 'f';
                    else o = dec(o, v);
                    break;
                }
                case 's': {
                    int32_t v = static_cast<const int32_t *>(cols[c])[i];
                    if (v < 0) { null = true; break; }
                    std::string_view s = dict[static_cast<size_t>(c)][static_cast<size_t>(v)];
                    memcpy(o, s.data(), s.size());
                    o += s.size();
                    break;
                }
                default: free(buf); return nullptr;
            }
            if (null) { *o++ = '\\'; *o++ = 'N'; }
        }
        *o++ = '\n';
        at = static_cast<size_t>(o - buf);
    }
    *len = static_cast<int64_t>(at);
    return buf;
}

char *pzr_repr(const double *v, int64_t n, int64_t *len) {  // tests: one repr a line
    std::string s;
    char t[64];
    for (int64_t i = 0; i < n; i++) { s.append(t, static_cast<size_t>(repr(t, v[i]) - t)); s += '\n'; }
    return hand(s, len);
}

// pzopt-gpusections.out ("<ns> <section> <gpu ns> <cpu ns>"): the sections whose name starts with `prefix`, in the order they
// first appear, each with its gpu (and cpu) ns in file order. least = the cells a line needs to count (3 or 4).
// The result: "name count\n"... , a NUL, then per section count int64 gpu and, when least is 4, count int64 cpu.
char *pzr_sections(const char *path, const char *prefix, int least, int64_t *len) {
    File f(path, true);  // up to half a GB
    if (!f.ok || !plain(f.p, f.n)) return nullptr;
    struct Section { std::string name; std::vector<int64_t> gpu, cpu; };
    std::vector<Section> all;
    std::unordered_map<std::string_view, size_t> by;
    size_t pl = strlen(prefix), last = 0;
    const char *p = f.p, *end = f.p + f.n;
    auto whole = [](const char *&s, const char *e, int64_t &v) {
        bool neg = s < e && *s == '-';
        if (neg) s++;
        const char *a = s;
        int64_t m = 0;
        for (; s < e && digit(*s); s++) m = m * 10 + (*s - '0');
        v = neg ? -m : m;
        return s > a && s - a <= 18;
    };
    auto blank = [](char c) { return c == ' ' || c == '\t'; };
    while (p < end) {
        const char *nl = static_cast<const char *>(memchr(p, '\n', static_cast<size_t>(end - p)));
        const char *e = nl ? nl : end, *s = p;
        p = nl ? nl + 1 : end;
        if (s < e && *s == '#') continue;
        while (s < e && blank(*s)) s++;
        if (s == e) continue;
        while (s < e && !blank(*s)) s++;  // the time
        while (s < e && blank(*s)) s++;
        const char *a = s;
        while (s < e && !blank(*s)) s++;
        std::string_view name(a, static_cast<size_t>(s - a));
        while (s < e && blank(*s)) s++;
        int64_t g = 0, c = 0;
        const char *gs = s;
        while (s < e && !blank(*s)) s++;
        const char *ge = s;
        while (s < e && blank(*s)) s++;
        const char *cs = s;
        while (s < e && !blank(*s)) s++;
        if (gs == ge || (least >= 4 && cs == s)) continue;  // a line too short to count
        if (name.size() < pl || memcmp(name.data(), prefix, pl) != 0) continue;
        if (!whole(gs, ge, g) || gs != ge) return nullptr;
        if (least >= 4 && (!whole(cs, s, c) || cs != s)) return nullptr;
        if (last >= all.size() || all[last].name != name) {
            auto it = by.find(name);
            if (it == by.end()) {
                last = all.size();
                all.push_back({std::string(name), {}, {}});
                by.emplace(name, last);  // the view points into the mapped file, which outlives the map
            } else last = it->second;
        }
        all[last].gpu.push_back(g);
        if (least >= 4) all[last].cpu.push_back(c);
    }
    std::string o;
    for (auto &x : all) o += x.name + " " + std::to_string(x.gpu.size()) + "\n";
    o += '\0';
    for (auto &x : all) {
        o.append(reinterpret_cast<const char *>(x.gpu.data()), x.gpu.size() * 8);
        o.append(reinterpret_cast<const char *>(x.cpu.data()), x.cpu.size() * 8);
    }
    return hand(o, len);
}

// capture.py: jumps[k] = the pixels of frame k + 1 whose luminance is more than 24 off frame k's; returns the float32 sum
// of all the |changes| (as numpy adds them), or NaN when the film is shorter than the frames say
float pzr_jumps(const char *path, int64_t frames, int64_t w, int64_t h, int64_t x0, int64_t y0, int64_t cw, int64_t ch, int64_t *jumps) {
    File f(path, true);
    if (!f.ok || frames < 2 || cw < 1 || ch < 1 || x0 < 0 || y0 < 0 || x0 + cw > w || y0 + ch > h || f.n < static_cast<size_t>(frames * w * h * 4)) return NAN;
    Diff d;
    d.film = reinterpret_cast<const uint8_t *>(f.p);
    d.stride = static_cast<size_t>(w * h * 4);
    d.w = static_cast<size_t>(w); d.h = static_cast<size_t>(h); d.x0 = static_cast<size_t>(x0); d.y0 = static_cast<size_t>(y0);
    d.cw = static_cast<size_t>(cw); d.ch = static_cast<size_t>(ch);
    d.jumps = jumps;
    d.len = d.cw * d.ch;
    d.prev.resize(d.len); d.cur.resize(d.len); d.d.resize(d.len);
    d.at = d.len;
    d.lum(0, d.cur);
    return d.sum(static_cast<size_t>(frames - 1) * d.len);
}
}
