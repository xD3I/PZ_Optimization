// Whole-map scans of the game's .lotheader / .lotpack files (B42 format: IsoMetaGrid, IsoLot), one map cell per thread
// at a time, so memory stays at a few cells however large the map is.
//
//   pzmap find MAPDIR TILE...        cells (cx_cy, one a line) on stdin; prints "x y z tile" per matching tile, cells in
//                                    the order given, squares in file order            (harness/props/findtile.py, roofs/area.py)
//   pzmap covered MAPDIR FLAGS       harness/roofs/covered.py's census
//   pzmap census MAPDIR FLAGS        harness/roofs/census.py's census (RoomDefs from the lot header)
//        FLAGS: a file of "bits<TAB>tile name" lines, bit 0 roofish, 1 blocks rain, 2 solid floor; cells on stdin.
//        prints K <count> <kind> | T <count> <kind> <tile> | E <x> <y> <z> <key...>, tab-separated, names in latin-1
#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <map>
#include <stdexcept>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>

using std::string;
using std::vector;

static string slurp(const string &path) {
    FILE *f = fopen(path.c_str(), "rb");
    if (!f) throw std::runtime_error("cannot open " + path);
    string s;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    rewind(f);
    s.resize(n > 0 ? n : 0);
    size_t got = fread(s.data(), 1, s.size(), f);
    fclose(f);
    if (got != s.size()) throw std::runtime_error("short read of " + path);
    return s;
}

struct Reader {
    const string &d;
    size_t pos = 0;
    int32_t i32() {
        if (pos > d.size() || d.size() - pos < 4) throw std::runtime_error("read past the end of the file");
        int32_t v;
        memcpy(&v, d.data() + pos, 4);
        pos += 4;
        return v;
    }
    string line() {  // to '\n', white space stripped as Python's latin-1 str.strip() does
        size_t e = d.find('\n', pos);
        if (e == string::npos) throw std::runtime_error("unterminated string");
        size_t a = pos, b = e;
        auto ws = [](unsigned char c) { return (c >= 9 && c <= 13) || (c >= 28 && c <= 32) || c == 0x85 || c == 0xa0; };
        while (a < b && ws(d[a])) a++;
        while (b > a && ws(d[b - 1])) b--;
        pos = e + 1;
        return d.substr(a, b - a);
    }
};

struct Rect { int x, y, w, h, level; bool empty; };

struct Header {
    vector<string> tiles;
    int lo = 0, hi = 0;
    vector<Rect> rooms;
};

static Header header(const string &path, bool withRooms) {
    string d = slurp(path);
    Reader r{d, d.compare(0, 4, "LOTH") == 0 ? 4u : 0u};
    Header h;
    int ver = r.i32(), n = r.i32();
    for (int i = 0; i < n; i++) h.tiles.push_back(r.line());
    if (ver == 0) r.pos++;
    r.pos += 8;
    if (ver == 0) h.hi = r.i32() - 1;
    else { h.lo = r.i32(); h.hi = r.i32(); }
    if (!withRooms) return h;
    for (int k = r.i32(); k > 0; k--) {
        string name = r.line();
        for (char &c : name) if (c >= 'A' && c <= 'Z') c += 32;
        int level = r.i32();
        for (int q = r.i32(); q > 0; q--) {
            Rect t{};
            t.x = r.i32(); t.y = r.i32(); t.w = r.i32(); t.h = r.i32();
            t.level = level;
            t.empty = name == "emptyoutside";
            h.rooms.push_back(t);
        }
        int objects = r.i32();
        r.pos += 12 * (size_t) objects;
    }
    return h;
}

struct Square { int x, y, z, room; const int32_t *ids; int n; };  // x, y inside the 8 x 8 chunk

struct Pack {
    string d;
    size_t base;
    vector<int32_t> ids;  // one chunk's tile ids
    vector<Square> squares;

    explicit Pack(const string &path) : d(slurp(path)) {
        int32_t ver = 0;
        if (d.compare(0, 4, "LOTP") == 0) { Reader r{d, 4}; ver = r.i32(); }
        base = (ver >= 1 ? 8 : 0) + 4;
    }

    // the non-empty squares of chunk (cx, cy) in file order: level, x, y
    const vector<Square> &chunk(const Header &h, int cx, int cy) {
        ids.clear();
        squares.clear();
        Reader r{d, base + (size_t) (cx * 32 + cy) * 8};
        r.pos = (size_t) (uint32_t) r.i32();
        vector<size_t> at;
        int skip = 0, tiles = (int) h.tiles.size();
        for (int z = std::max(h.lo, -32); z <= std::min(h.hi, 31); z++)
            for (int x = 0; x < 8; x++)
                for (int y = 0; y < 8; y++) {
                    if (skip > 0) { skip--; continue; }
                    int count = r.i32();
                    if (count == -1) {
                        skip = r.i32();
                        if (skip > 0) skip--;
                        continue;
                    }
                    if (count <= 1) continue;
                    int room = r.i32();
                    at.push_back(ids.size());
                    for (int k = 1; k < count; k++) {
                        int id = r.i32();
                        if (id < 0 || id >= tiles) throw std::runtime_error("tile index out of range");
                        ids.push_back(id);
                    }
                    squares.push_back({x, y, z, room, nullptr, count - 1});
                }
        for (size_t i = 0; i < squares.size(); i++) squares[i].ids = ids.data() + at[i];
        return squares;
    }
};

struct Cell { int cx, cy; string name; };

struct Result {
    string text;  // find
    std::map<string, long> kinds, tiles;
    std::map<string, vector<std::array<int, 3>>> examples;
};

static std::unordered_map<string, int> flagsOf;

static vector<int> tileFlags(const Header &h) {
    vector<int> f;
    for (auto &t : h.tiles) { auto it = flagsOf.find(t); f.push_back(it == flagsOf.end() ? 0 : it->second); }
    return f;
}

static bool any(const Square &s, const vector<int> &flags, int bit) {
    for (int i = 0; i < s.n; i++) if (flags[s.ids[i]] & bit) return true;
    return false;
}

static void example(Result &r, const string &key, int x, int y, int z) {
    auto &v = r.examples[key];
    if (v.size() < 3) v.push_back({x, y, z});
}

static void find(const string &map, const Cell &c, const std::unordered_set<string> &want, Result &out) {
    Header h = header(map + "/" + c.name + ".lotheader", false);
    vector<char> hit;
    bool some = false;
    for (auto &t : h.tiles) { hit.push_back(want.count(t) > 0); some |= hit.back() != 0; }
    if (!some) return;
    Pack p(map + "/world_" + c.name + ".lotpack");
    char b[64];
    for (int wx = 0; wx < 32; wx++)
        for (int wy = 0; wy < 32; wy++)
            for (auto &s : p.chunk(h, wx, wy))
                for (int i = 0; i < s.n; i++)
                    if (hit[s.ids[i]]) {
                        snprintf(b, sizeof b, "%d\t%d\t%d\t", c.cx * 256 + wx * 8 + s.x, c.cy * 256 + wy * 8 + s.y, s.z);
                        out.text += b + h.tiles[s.ids[i]] + "\n";
                    }
}

struct Columns {  // the chunk's squares by column, columns in order of first appearance
    const Square *at[8][8][64];
    vector<int> zs[8][8];
    vector<std::pair<int, int>> order;
    explicit Columns(const vector<Square> &sq) {
        memset(at, 0, sizeof at);
        for (auto &s : sq) {
            if (zs[s.x][s.y].empty()) order.push_back({s.x, s.y});
            zs[s.x][s.y].push_back(s.z);  // file order is level order: sorted
            at[s.x][s.y][s.z + 32] = &s;
        }
    }
    const Square *get(int x, int y, int z) const { return z < -32 || z > 31 ? nullptr : at[x][y][z + 32]; }
    bool haveRoof(int x, int y, int z, const vector<int> &fl) const {
        for (int z2 : zs[x][y]) if (z2 > z && z2 >= 1 && any(*get(x, y, z2), fl, 2)) return true;
        return false;
    }
    vector<int> cover(int x, int y, int z, const vector<int> &fl) const {
        vector<int> v;
        for (int z2 = z + 1; z2 <= z + 2; z2++)
            if (const Square *s = get(x, y, z2))
                for (int i = 0; i < s->n; i++) if (fl[s->ids[i]] & 5) v.push_back(s->ids[i]);
        return v;
    }
};

static void covered(const string &map, const Cell &c, Result &out) {
    Header h = header(map + "/" + c.name + ".lotheader", false);
    vector<int> fl = tileFlags(h);
    Pack p(map + "/world_" + c.name + ".lotpack");
    for (int wx = 0; wx < 32; wx++)
        for (int wy = 0; wy < 32; wy++) {
            Columns col(p.chunk(h, wx, wy));
            for (int x = 0; x < 8; x++)
                for (int y = 0; y < 8; y++)
                    for (int z : col.zs[x][y]) {
                        const Square &s = *col.get(x, y, z);
                        if (!any(s, fl, 4)) continue;
                        vector<int> cov = col.cover(x, y, z, fl);
                        if (cov.empty()) continue;
                        if (s.room != -1) { out.kinds["covered-room"]++; continue; }
                        if (col.haveRoof(x, y, z, fl)) { out.kinds["covered-haveRoof"]++; continue; }
                        out.kinds["covered-exterior"]++;
                        vector<string> names;
                        for (int i : cov) names.push_back(h.tiles[i]);
                        std::sort(names.begin(), names.end());
                        names.erase(std::unique(names.begin(), names.end()), names.end());
                        string key;
                        for (auto &n : names) { out.tiles[n]++; key += (key.empty() ? "" : "\t") + n; }
                        example(out, key, c.cx * 256 + wx * 8 + x, c.cy * 256 + wy * 8 + y, z);
                    }
        }
}

struct RoomMap {  // per level a bitmap of the cell with one square of margin
    std::map<int, vector<char>> levels;
    void add(const Rect &r) {
        auto &v = levels[r.level];
        if (v.empty()) v.assign(258 * 258, 0);
        for (int x = std::max(r.x, -1); x < std::min(r.x + r.w, 257); x++)
            for (int y = std::max(r.y, -1); y < std::min(r.y + r.h, 257); y++) v[(x + 1) * 258 + y + 1] = 1;
    }
    const vector<char> *level(int z) const { auto it = levels.find(z); return it == levels.end() ? nullptr : &it->second; }
    static bool in(const vector<char> *v, int x, int y) { return v && (*v)[(x + 1) * 258 + y + 1]; }
};

static void census(const string &map, const Cell &c, Result &out) {
    Header h = header(map + "/" + c.name + ".lotheader", true);
    vector<int> fl = tileFlags(h);
    RoomMap rooms, empty;
    for (auto &r : h.rooms) (r.empty ? empty : rooms).add(r);
    Pack p(map + "/world_" + c.name + ".lotpack");
    for (int wx = 0; wx < 32; wx++)
        for (int wy = 0; wy < 32; wy++) {
            Columns col(p.chunk(h, wx, wy));
            for (auto [x, y] : col.order)
                for (int z : col.zs[x][y]) {
                    if (z < 0 || !any(*col.get(x, y, z), fl, 4)) continue;
                    vector<int> cov = col.cover(x, y, z, fl);
                    if (cov.empty()) continue;
                    int lx = wx * 8 + x, ly = wy * 8 + y;
                    auto *lv = rooms.level(z);
                    if (RoomMap::in(lv, lx, ly) || col.haveRoof(x, y, z, fl)) { out.kinds["not-exterior"]++; continue; }
                    bool near = false;
                    for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) near |= RoomMap::in(lv, lx + a, ly + b);
                    string kind = string(RoomMap::in(empty.level(z), lx, ly) ? "emptyoutside" : "plain") + (near ? "/beside-room" : "/standalone");
                    out.kinds["EXTERIOR " + kind]++;
                    string key = kind + "\t" + h.tiles[cov[0]];
                    out.tiles[key]++;
                    example(out, key, c.cx * 256 + lx, c.cy * 256 + ly, z);
                }
        }
}

int main(int argc, char **argv) {
    string mode = argc > 1 ? argv[1] : "";
    if (argc < 4 || (mode != "find" && mode != "covered" && mode != "census")) {
        fprintf(stderr, "usage: pzmap find MAPDIR TILE... | pzmap covered|census MAPDIR FLAGS   (cells cx_cy on stdin)\n");
        return 2;
    }
    string map = argv[2];
    std::unordered_set<string> want;
    if (mode == "find") {
        for (int i = 3; i < argc; i++) want.insert(argv[i]);
    } else {
        std::ifstream f(argv[3], std::ios::binary);
        if (!f) { fprintf(stderr, "pzmap: cannot open %s\n", argv[3]); return 1; }
        for (string l; std::getline(f, l);) {
            size_t t = l.find('\t');
            if (t != string::npos) flagsOf[l.substr(t + 1)] = atoi(l.c_str());
        }
    }
    vector<Cell> cells;
    for (string l; std::getline(std::cin, l);) {
        Cell c;
        c.name = l;
        if (sscanf(l.c_str(), "%d_%d", &c.cx, &c.cy) == 2) cells.push_back(c);
    }
    vector<Result> results(cells.size());
    std::atomic<size_t> next{0};
    std::atomic<bool> failed{false};
    auto work = [&] {
        for (size_t i; !failed && (i = next++) < cells.size();) {
            try {
                if (mode == "find") find(map, cells[i], want, results[i]);
                else if (mode == "covered") covered(map, cells[i], results[i]);
                else census(map, cells[i], results[i]);
            } catch (const std::exception &e) {
                fprintf(stderr, "pzmap: cell %s: %s\n", cells[i].name.c_str(), e.what());
                failed = true;
            }
        }
    };
    vector<std::thread> threads;
    unsigned cores = std::thread::hardware_concurrency(), n = std::clamp(cores > 2 ? cores - 2 : 1u, 1u, 14u);
    for (unsigned k = 1; k < n; k++) threads.emplace_back(work);
    work();
    for (auto &t : threads) t.join();
    if (failed) return 1;
    std::map<string, long> kinds, tiles;
    for (auto &r : results) {
        fwrite(r.text.data(), 1, r.text.size(), stdout);
        for (auto &[k, v] : r.kinds) kinds[k] += v;
        for (auto &[k, v] : r.tiles) tiles[k] += v;
        for (auto &[k, v] : r.examples)
            for (auto &e : v) printf("E\t%d\t%d\t%d\t%s\n", e[0], e[1], e[2], k.c_str());
    }
    for (auto &[k, v] : kinds) printf("K\t%ld\t%s\n", v, k.c_str());
    for (auto &[k, v] : tiles) printf("T\t%ld\t%s\n", v, k.c_str());
    return fflush(stdout) == 0 ? 0 : 1;
}
