// GPU sections joined to frames, for harness/frame-causes.py: which sections the slow frames spend more time in.
//
//   pzsections <pzopt-gpusections.out>     frames on stdin, one "acq sc gd" (ns) a line
//
// A section belongs to every frame whose [acq, sc] holds its time stamp. Frames finishing > 4 ms after the swap call (gd - sc)
// are heavy, those between 0 and 2.5 ms light. Prints "frames <heavy> <light>", then per section name (sorted):
// name, mean ms in heavy, mean ms in light, p90 in heavy; %.17g, so the caller formats the exact doubles.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <string>
#include <string_view>
#include <vector>

struct Row { long long t; int name; long long ns; };
struct Frame { long long acq, sc, gd; };

// Python's sum() of floats (compensated, 3.12 on)
static double sum(const std::vector<double> &v) {
    double hi = 0, lo = 0;
    for (double x : v) {
        double t = hi + x;
        lo += std::fabs(hi) >= std::fabs(x) ? (hi - t) + x : (x - t) + hi;
        hi = t;
    }
    return lo != 0 && std::isfinite(lo) ? hi + lo : hi;
}

int main(int argc, char **argv) {
    FILE *f = argc == 2 ? fopen(argv[1], "rb") : nullptr;
    if (!f) { fprintf(stderr, "usage: pzsections <pzopt-gpusections.out> < frames\n"); return 2; }
    std::string d;
    fseek(f, 0, SEEK_END);
    d.resize(ftell(f));
    rewind(f);
    if (fread(d.data(), 1, d.size(), f) != d.size()) { perror(argv[1]); return 1; }
    fclose(f);

    std::map<std::string_view, int> ids;
    std::vector<Row> rows;
    const char *p = d.c_str(), *end = p + d.size();
    while (p < end) {
        const char *e = (const char *) memchr(p, '\n', end - p);
        if (!e) break;  // a last line without its end: the game was killed while writing it
        if (*p != '#' && e > p) {
            char *q;
            Row r;
            r.t = strtoll(p, &q, 10);
            while (q < e && (*q == ' ' || *q == '\t')) q++;
            const char *a = q;
            while (q < e && *q != ' ' && *q != '\t') q++;
            r.name = ids.emplace(std::string_view(a, q - a), (int) ids.size()).first->second;
            const char *b = q;
            r.ns = strtoll(b, &q, 10);
            if (a == b || q == b || q > e) { fprintf(stderr, "pzsections: bad line: %.*s\n", (int) (e - p), p); return 1; }
            rows.push_back(r);
        }
        p = e + 1;
    }
    std::vector<int> rank(ids.size());  // section names in order
    std::vector<std::string_view> names;
    for (auto &[n, id] : ids) { rank[id] = (int) names.size(); names.push_back(n); }
    for (auto &r : rows) r.name = rank[r.name];
    std::sort(rows.begin(), rows.end(), [](const Row &a, const Row &b) {
        return a.t != b.t ? a.t < b.t : a.name != b.name ? a.name < b.name : a.ns < b.ns;
    });

    std::vector<std::vector<double>> heavy(names.size()), light(names.size());
    std::vector<char> seen(names.size());
    std::vector<double> ms(names.size());
    int nh = 0, nl = 0;
    Frame fr;
    while (scanf("%lld %lld %lld", &fr.acq, &fr.sc, &fr.gd) == 3) {
        std::fill(ms.begin(), ms.end(), 0.0);
        auto lo = std::lower_bound(rows.begin(), rows.end(), fr.acq, [](const Row &r, long long t) { return r.t < t; });
        for (; lo < rows.end() && lo->t <= fr.sc; ++lo) { ms[lo->name] += lo->ns / 1e6; seen[lo->name] = 1; }
        double g = fr.gd ? (fr.gd - fr.sc) / 1e6 : 0.0;
        auto *to = g > 4.0 ? &heavy : g > 0 && g < 2.5 ? &light : nullptr;
        if (!to) continue;
        (g > 4.0 ? nh : nl)++;
        for (size_t i = 0; i < ms.size(); i++) (*to)[i].push_back(ms[i]);
    }
    printf("frames %d %d\n", nh, nl);
    for (size_t i = 0; i < names.size(); i++) {
        if (!seen[i]) continue;
        double mh = sum(heavy[i]) / std::max(1, nh), ml = sum(light[i]) / std::max(1, nl), p90 = 0;
        if (nh) {
            std::sort(heavy[i].begin(), heavy[i].end());
            p90 = heavy[i][std::min<size_t>(nh - 1, (size_t) (90 / 100.0 * nh))];
        }
        printf("%.*s %.17g %.17g %.17g\n", (int) names[i].size(), names[i].data(), mh, ml, p90);
    }
}
