// pzinstall: the file work of `scripts/pzopt.sh reinstall`, only where something changed.
//
//   pzinstall ready <classes> <game dir> <launcher json>   0: the launcher JSON is already in the installed form and the game's
//                                                          revision is the build's; 10: the script's own steps have to run
//   pzinstall sync  <classes> <game dir> [mac]             the game dir gets exactly the files of <classes>; 0 done, 1 refused
//
// <launcher json> `-`: none to look at (the Mac app, where the harness passes the agent). `mac`: only the kinds of file that
// harness/run-mac.sh install copies. The run queue builds this source on the laptops too (harness/queue.sh, remote_wrapper).
//
// The script removed and copied ~2,000-2,900 files one by one with four programs each (21 s before every desktop run). Here
// every built file is read and hashed, compared with the installed one, and written (a temporary file, then a rename) only
// when it differs; files of the old manifest that are not built any more go, with the directories they leave empty. The
// manifest (pzopt-installed.txt, "<file> <sha256>") is the same; while files change, a manifest of old and new files
// together is on disk, so an uninstall after a cut-off sync still finds everything. A file that exists and is not in the
// old manifest is not ours: refused before anything is touched. Build: g++ -O2 -std=c++20 -pthread pzinstall.cpp -lz
#include <zlib.h>
#include <fcntl.h>
#include <signal.h>
#include <sys/stat.h>
#include <unistd.h>
#if defined(__x86_64__)
#include <immintrin.h>
#endif
#include <atomic>
#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <map>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
namespace fs = std::filesystem;
using std::string;

static bool slurp(const string& p, string& out, mode_t* mode = nullptr) {
    int fd = open(p.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    struct stat st;
    if (fstat(fd, &st) || !S_ISREG(st.st_mode)) { close(fd); return false; }
    if (mode) *mode = st.st_mode & 0777;
    out.resize(st.st_size);
    size_t n = 0;
    while (n < out.size()) {
        ssize_t r = read(fd, &out[n], out.size() - n);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) break;
        n += r;
    }
    close(fd);
    return n == out.size();
}

// ---- sha-256 ----
static const uint32_t K[64] = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74,
    0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d,
    0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e,
    0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
    0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2};

static void blocks_plain(uint32_t* h, const uint8_t* p, size_t n) {
    auto R = [](uint32_t x, int k) { return x >> k | x << (32 - k); };
    for (; n; n--, p += 64) {
        uint32_t w[64], v[8];
        for (int i = 0; i < 16; i++) w[i] = uint32_t(p[4 * i]) << 24 | p[4 * i + 1] << 16 | p[4 * i + 2] << 8 | p[4 * i + 3];
        for (int i = 16; i < 64; i++)
            w[i] = w[i - 16] + (R(w[i - 15], 7) ^ R(w[i - 15], 18) ^ w[i - 15] >> 3) + w[i - 7] + (R(w[i - 2], 17) ^ R(w[i - 2], 19) ^ w[i - 2] >> 10);
        memcpy(v, h, 32);
        for (int i = 0; i < 64; i++) {
            uint32_t a = v[7] + (R(v[4], 6) ^ R(v[4], 11) ^ R(v[4], 25)) + ((v[4] & v[5]) ^ (~v[4] & v[6])) + K[i] + w[i];
            uint32_t b = (R(v[0], 2) ^ R(v[0], 13) ^ R(v[0], 22)) + ((v[0] & v[1]) ^ (v[0] & v[2]) ^ (v[1] & v[2]));
            memmove(v + 1, v, 28);
            v[4] += a;
            v[0] = a + b;
        }
        for (int i = 0; i < 8; i++) h[i] += v[i];
    }
}
#if defined(__x86_64__)
__attribute__((target("sha,sse4.1,ssse3"))) static void blocks_ni(uint32_t* h, const uint8_t* p, size_t n) {
    const __m128i flip = _mm_set_epi64x(0x0c0d0e0f08090a0bLL, 0x0405060700010203LL);
    __m128i t = _mm_shuffle_epi32(_mm_loadu_si128((const __m128i*)h), 0xB1), s1 = _mm_shuffle_epi32(_mm_loadu_si128((const __m128i*)(h + 4)), 0x1B);
    __m128i s0 = _mm_alignr_epi8(t, s1, 8);
    s1 = _mm_blend_epi16(s1, t, 0xF0);
    for (; n; n--, p += 64) {
        __m128i a = s0, b = s1, m[4];
        for (int i = 0; i < 4; i++) m[i] = _mm_shuffle_epi8(_mm_loadu_si128((const __m128i*)(p + 16 * i)), flip);
        for (int i = 0; i < 16; i++) {
            if (i >= 4) {   // w[4i..4i+3] from the sixteen before it
                __m128i x = _mm_add_epi32(_mm_sha256msg1_epu32(m[i & 3], m[(i + 1) & 3]), _mm_alignr_epi8(m[(i + 3) & 3], m[(i + 2) & 3], 4));
                m[i & 3] = _mm_sha256msg2_epu32(x, m[(i + 3) & 3]);
            }
            __m128i k = _mm_add_epi32(m[i & 3], _mm_loadu_si128((const __m128i*)(K + 4 * i)));
            s1 = _mm_sha256rnds2_epu32(s1, s0, k);
            s0 = _mm_sha256rnds2_epu32(s0, s1, _mm_shuffle_epi32(k, 0x0E));
        }
        s0 = _mm_add_epi32(s0, a);
        s1 = _mm_add_epi32(s1, b);
    }
    t = _mm_shuffle_epi32(s0, 0x1B);
    s1 = _mm_shuffle_epi32(s1, 0xB1);
    _mm_storeu_si128((__m128i*)h, _mm_blend_epi16(t, s1, 0xF0));
    _mm_storeu_si128((__m128i*)(h + 4), _mm_alignr_epi8(s1, t, 8));
}
#endif
static string sha256(const string& d) {
    uint32_t h[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
    auto run = blocks_plain;
#if defined(__x86_64__)
    static const bool ni = [] { __builtin_cpu_init(); unsigned a = 7, b = 0, c = 0, e; __asm__("cpuid" : "+a"(a), "=b"(b), "+c"(c), "=d"(e)); return (b >> 29 & 1) && __builtin_cpu_supports("sse4.1"); }();
    if (ni && !getenv("PZINSTALL_PLAIN_SHA")) run = blocks_ni;
#endif
    const uint8_t* p = (const uint8_t*)d.data();
    size_t whole = d.size() / 64, rest = d.size() % 64;
    run(h, p, whole);
    uint8_t end[128] = {0};
    memcpy(end, p + whole * 64, rest);
    end[rest] = 0x80;
    size_t n = rest < 56 ? 64 : 128;
    uint64_t bits = uint64_t(d.size()) * 8;
    for (int i = 0; i < 8; i++) end[n - 1 - i] = bits >> (8 * i);
    run(h, end, n / 64);
    char s[65];
    for (int i = 0; i < 8; i++) snprintf(s + 8 * i, 9, "%08x", h[i]);
    return s;
}

// ---- zombie.GitVersion.REVISION out of the game jar, as `javap -constants` prints it ----
static uint32_t le(const uint8_t* p, int n) { uint32_t v = 0; while (n--) v = v << 8 | p[n]; return v; }
static bool pread_all(int fd, void* b, size_t n, off_t at) { for (char* p = (char*)b; n;) { ssize_t r = pread(fd, p, n, at); if (r <= 0) return false; p += r; n -= r; at += r; } return true; }
static string jar_entry(const string& jar, const string& name) {
    int fd = open(jar.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return "";
    string out;
    off_t size = lseek(fd, 0, SEEK_END), tail = std::min<off_t>(size, 65557);
    std::vector<uint8_t> b(tail), dir, z;
    if (pread_all(fd, b.data(), tail, size - tail))
        for (off_t i = tail - 22; i >= 0; i--)
            if (le(&b[i], 4) == 0x06054b50) {
                uint32_t n = le(&b[i + 12], 4), at = le(&b[i + 16], 4);
                if (off_t(at) + n > size) break;
                dir.resize(n);
                if (!pread_all(fd, dir.data(), n, at)) break;
                for (size_t p = 0; p + 46 <= n && le(&dir[p], 4) == 0x02014b50;) {
                    uint32_t nl = le(&dir[p + 28], 2), next = p + 46 + nl + le(&dir[p + 30], 2) + le(&dir[p + 32], 2);
                    if (next > n) break;
                    if (nl == name.size() && !memcmp(&dir[p + 46], name.data(), nl)) {
                        uint32_t method = le(&dir[p + 10], 2), cs = le(&dir[p + 20], 4), us = le(&dir[p + 24], 4), lo = le(&dir[p + 42], 4);
                        uint8_t lh[30];
                        if (us > 1 << 24 || cs > 1 << 24 || !pread_all(fd, lh, 30, lo)) break;
                        z.resize(cs + 1);
                        if (!pread_all(fd, z.data(), cs, off_t(lo) + 30 + le(lh + 26, 2) + le(lh + 28, 2))) break;
                        if (method == 0) { out.assign((char*)z.data(), cs); break; }
                        out.resize(us);
                        z_stream s{};
                        s.next_in = z.data(); s.avail_in = cs; s.next_out = (Bytef*)&out[0]; s.avail_out = us;
                        if (inflateInit2(&s, -15) != Z_OK) { out.clear(); break; }
                        if (inflate(&s, Z_FINISH) != Z_STREAM_END) out.clear();
                        inflateEnd(&s);
                        break;
                    }
                    p = next;
                }
                break;
            }
    close(fd);
    return out;
}
static string constant(const string& c, const string& field) {   // the ConstantValue string of a static final field
    const uint8_t* b = (const uint8_t*)c.data();
    size_t n = c.size(), p = 10;
    auto u2 = [&](size_t i) -> uint32_t { return i + 2 <= n ? b[i] << 8 | b[i + 1] : 0; };
    auto u4 = [&](size_t i) -> uint32_t { return u2(i) << 16 | u2(i + 2); };
    if (n < 10 || u4(0) != 0xCAFEBABE) return "";
    std::map<uint32_t, string> utf; std::map<uint32_t, uint32_t> str;
    uint32_t count = u2(8);
    for (uint32_t i = 1; i < count && p < n; i++) {
        switch (b[p]) {
            case 1: { uint32_t l = u2(p + 1); if (p + 3 + l > n) return ""; utf[i] = c.substr(p + 3, l); p += 3 + l; break; }
            case 5: case 6: p += 9; i++; break;
            case 8: str[i] = u2(p + 1); p += 3; break;
            case 7: case 16: case 19: case 20: p += 3; break;
            case 15: p += 4; break;
            case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18: p += 5; break;
            default: return "";
        }
    }
    p += 6; p += 2 + 2 * u2(p);
    uint32_t fields = u2(p); p += 2;
    for (uint32_t f = 0; f < fields && p < n; f++) {
        bool mine = utf[u2(p + 2)] == field;
        uint32_t attrs = u2(p + 6); p += 8;
        for (uint32_t a = 0; a < attrs && p < n; a++) {
            if (mine && utf[u2(p)] == "ConstantValue") return utf[str[u2(p + 6)]];
            p += 6 + u4(p + 2);
        }
    }
    return "";
}

// ---- ready ----
static int ready(const string& classes, const string& game, const string& json) {
    string j, info;
    if ((json != "-" && !slurp(json, j)) || !slurp(classes + "/pzopt/build-info.properties", info)) return 10;
    string want;
    for (size_t p = 0; p < info.size();) { size_t e = info.find('\n', p); if (e == string::npos) e = info.size(); if (!info.compare(p, 9, "revision=")) want = info.substr(p + 9, e - p - 9); p = e + 1; }
    while (!want.empty() && want.back() == '\r') want.pop_back();
    if (want.empty() || constant(jar_entry(game + "/projectzomboid.jar", "zombie/GitVersion.class"), "REVISION") != want) return 10;   // the script says what is wrong
    if (json == "-") return 0;
    // anything pzopt.GcChoice / AotCache may have written: the script's own code takes it back
    for (const char* m : {"-Dpzopt.gc=", "-Dpzopt.gctune=", "-Dpzopt.jit=", "-Dpzopt.heap=", "pzopt/aot", "AOTCache", "AOTInvokeDynamicLinking", "-Xlog:aot"})
        if (j.find(m) != string::npos) return 10;
    if (fs::exists(fs::symlink_status(game + "/pzopt/aot"))) return 10;
    string flat;
    for (char c : j) if (c != ' ' && c != '\t' && c != '\n' && c != '\r') flat += c;
    const string agent = "\"-javaagent:pzopt/agent/pzopt-agent.jar\"";
    if (flat.find("\"classpath\":[\".\",\"projectzomboid.jar\"") == string::npos) return 10;
    bool has = flat.find(agent) != string::npos, first = flat.find("\"vmArgs\":[" + agent) != string::npos, wants = fs::exists(classes + "/pzopt/agent/pzopt-agent.jar");
    return (wants ? first : !has) ? 0 : 10;
}

// ---- sync ----
struct File { string rel, data, sha; mode_t mode = 0644; bool same = false, ours = false; };
template <class F> static void each(size_t n, F f) {
    std::atomic<size_t> next{0};
    std::vector<std::thread> t;
    auto work = [&] { for (size_t i; (i = next++) < n;) f(i); };
    for (unsigned k = 1; k < std::min(8u, std::max(1u, std::thread::hardware_concurrency())); k++) t.emplace_back(work);
    work();
    for (auto& x : t) x.join();
}
static bool put(const string& path, const string& data, mode_t mode) {
    static std::atomic<unsigned> serial{0};
    string tmp = path.substr(0, path.rfind('/') + 1) + ".pzinstall-" + std::to_string(getpid()) + "-" + std::to_string(serial++);
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, mode);
    if (fd < 0) return false;
    size_t n = 0;
    while (n < data.size()) { ssize_t w = write(fd, data.data() + n, data.size() - n); if (w < 0 && errno == EINTR) continue; if (w <= 0) break; n += w; }
    bool ok = !close(fd) && n == data.size() && !rename(tmp.c_str(), path.c_str());
    if (!ok) { int e = errno; unlink(tmp.c_str()); errno = e; }
    return ok;
}
static bool mac_kind(const string& rel) {
    if (rel.size() >= 15 && !rel.compare(rel.size() - 15, 15, "pzopt-agent.jar")) return true;
    for (const char* e : {".class", ".properties", ".lua", ".txt", ".frag", ".vert", ".glsl", ".h", ".gif", ".png", ".bin", ".patch", ".avif", ".ttf"})
        if (rel.size() > strlen(e) && !rel.compare(rel.size() - strlen(e), string::npos, e)) return true;
    return false;
}
static int sync(const string& classes, const string& game, bool mac) {
    const string manifest = game + "/pzopt-installed.txt";
    std::map<string, string> old;
    string text;
    slurp(manifest, text);
    for (size_t p = 0; p < text.size();) {
        size_t e = text.find('\n', p); if (e == string::npos) e = text.size();
        string l = text.substr(p, e - p); p = e + 1;
        size_t s = l.find(' ');
        if (l.empty() || l[0] == '#' || s == string::npos) continue;
        string rel = l.substr(0, s);
        if (rel[0] == '/' || ("/" + rel + "/").find("/../") != string::npos) { fprintf(stderr, "error: a path outside the game dir in %s: %s\n", manifest.c_str(), rel.c_str()); return 1; }
        old[rel] = l.substr(s + 1);
    }
    std::vector<File> f;
    std::error_code ec;
    for (auto it = fs::recursive_directory_iterator(classes, ec); !ec && it != fs::recursive_directory_iterator(); it.increment(ec))
        if (fs::is_regular_file(it->symlink_status())) { File x; x.rel = it->path().string().substr(classes.size() + 1); if (!mac || mac_kind(x.rel)) f.push_back(std::move(x)); }
    if (ec || f.empty()) { fprintf(stderr, "error: nothing built in %s\n", classes.c_str()); return 1; }
    std::sort(f.begin(), f.end(), [](const File& a, const File& b) { return a.rel < b.rel; });
    for (auto& x : f) {
        x.ours = old.count(x.rel);
        if (x.rel.find_first_of(" \n") != string::npos) { fprintf(stderr, "error: a space in %s\n", x.rel.c_str()); return 1; }
        if (!x.ours && fs::exists(fs::symlink_status(game + "/" + x.rel))) { fprintf(stderr, "error: refusing to overwrite existing file: %s/%s\n", game.c_str(), x.rel.c_str()); return 1; }
    }
    std::atomic<bool> bad{false};
    each(f.size(), [&](size_t i) {
        File& x = f[i];
        if (!slurp(classes + "/" + x.rel, x.data, &x.mode)) { bad = true; return; }
        x.sha = sha256(x.data);
        string have; mode_t m;
        x.same = x.ours && slurp(game + "/" + x.rel, have, &m) && have == x.data;
        if (x.same) string().swap(x.data);
    });
    if (bad) { fprintf(stderr, "error: could not read a file of %s\n", classes.c_str()); return 1; }
    string info, rev;
    slurp(classes + "/pzopt/build-info.properties", info);
    size_t r = info.rfind("revision=", 0) == 0 ? 0 : info.find("\nrevision=");
    if (r != string::npos) { r = info.find('=', r) + 1; rev = info.substr(r, info.find_first_of("\r\n", r) - r); }
    char when[32]; time_t now = time(nullptr); strftime(when, sizeof when, "%Y-%m-%dT%H:%M:%SZ", gmtime(&now));
    string head = "# files written by scripts/pzopt.sh install — do not edit\n# revision=" + rev + " installed=" + when + "\n", body, both;
    std::map<string, bool> built;
    for (auto& x : f) { body += x.rel + " " + x.sha + "\n"; built[x.rel] = true; }
    std::vector<string> gone;
    for (auto& [rel, sha] : old) if (!built.count(rel)) { gone.push_back(rel); both += rel + " " + sha + "\n"; }
    {   // temporary files of an install that was killed
        std::map<string, bool> dirs;
        for (auto& x : f) { size_t k = x.rel.rfind('/'); dirs[k == string::npos ? "" : x.rel.substr(0, k)] = true; }
        for (auto& [d, _] : dirs)
            for (auto it = fs::directory_iterator(game + "/" + d, ec); !ec && it != fs::directory_iterator(); it.increment(ec)) {
                string n = it->path().filename().string();
                int pid = n.rfind(".pzinstall-", 0) == 0 ? atoi(n.c_str() + 11) : 0;
                if (pid > 0 && kill(pid, 0) && errno == ESRCH) unlink(it->path().c_str());
            }
    }
    std::vector<size_t> todo;
    for (size_t i = 0; i < f.size(); i++) if (!f[i].same) todo.push_back(i);
    mode_t um = umask(022); umask(um);
    if ((!todo.empty() || !gone.empty()) && !put(manifest, head + body + both, 0644)) { fprintf(stderr, "error: cannot write %s: %s\n", manifest.c_str(), strerror(errno)); return 1; }
    for (auto& rel : gone) {
        string p = game + "/" + rel;
        if (!unlink(p.c_str())) printf("removed %s\n", rel.c_str());
        for (string d = rel; d.find('/') != string::npos;) { d.resize(d.rfind('/')); if (rmdir((game + "/" + d).c_str())) break; }
    }
    for (size_t i : todo) { size_t s = f[i].rel.rfind('/'); if (s != string::npos) fs::create_directories(game + "/" + f[i].rel.substr(0, s), ec); }
    std::mutex say; string fail;
    each(todo.size(), [&](size_t k) {
        File& x = f[todo[k]];
        bool ok = put(game + "/" + x.rel, x.data, x.mode);
        int e = errno;
        std::lock_guard<std::mutex> g(say);
        if (ok) printf("wrote %s\n", x.rel.c_str()); else fail = x.rel + ": " + strerror(e);
    });
    if (!fail.empty()) { fprintf(stderr, "error: cannot write %s; the install is incomplete, run it again\n", fail.c_str()); return 1; }
    if (!put(manifest, head + body, 0644)) { fprintf(stderr, "error: cannot write %s\n", manifest.c_str()); return 1; }
    printf("installed %zu files: %zu written, %zu removed, %zu unchanged\n", f.size(), todo.size(), gone.size(), f.size() - todo.size());
    return 0;
}

int main(int argc, char** argv) {
    auto dir = [](string s) { while (s.size() > 1 && s.back() == '/') s.pop_back(); return s; };
    string cmd = argc > 1 ? argv[1] : "";
    if (cmd == "ready" && argc == 5) return ready(dir(argv[2]), dir(argv[3]), argv[4]);
    if (cmd == "sync" && (argc == 4 || (argc == 5 && !strcmp(argv[4], "mac")))) return sync(dir(argv[2]), dir(argv[3]), argc == 5);
    if (cmd == "sha" && argc == 3) { string d; if (!slurp(argv[2], d)) return 1; puts(sha256(d).c_str()); return 0; }
    fprintf(stderr, "pzinstall ready <classes> <game dir> <launcher json> | sync <classes> <game dir> [mac]\n");
    return 2;
}
