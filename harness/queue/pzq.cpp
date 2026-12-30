// pzq.cpp - the native side of harness/queue.sh: the commands sessions call all day, and the order of the queue.
//
// The scripts stay the reference: every line printed and every file written here is what order.py, list.py and the functions of queue.sh named in
// native.sh print and write. Whatever is unusual (an unknown option, a wrong argument, a job nobody can find, a damaged record, a character whose
// class is not known here) is declined before anything is written, and the script does it. So an error text or a corner case lives once.
//   pzq <path of queue.sh> <command> [arguments]        from queue.sh; a declined command goes back to the script (PZQ_NATIVE=off)
//   pzq <path of queue.sh> rank --q <dir> --machine <m> for the worker: exit 97 = declined, order.py decides
// native.sh builds it and puts the size and time of the files it depends on into PZQ_DEPS: when one of them changed, it declines everything.
// After a change to a rule in order.py, list.py or queue.sh: the same change here, `tests/native/parity.py queue`, then the new sum below.
// mirrors: 0131fda012049894
#include <arpa/inet.h>
#include <dirent.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <signal.h>
#include <sys/file.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <climits>
#include <clocale>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <functional>
#include <map>
#include <optional>
#include <set>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

#ifndef PZQ_DEPS
#define PZQ_DEPS ""
#endif

using std::string;
using std::string_view;
using std::vector;
using Opt = std::optional<string>;

struct Decline { string why; };
[[noreturn]] static void decline(string why) { throw Decline{std::move(why)}; }

static string out;             // stdout, written once at the end

__attribute__((format(printf, 1, 2))) static string fmt(const char *f, ...) {
    va_list a, b;
    va_start(a, f);
    va_copy(b, a);
    string s(vsnprintf(nullptr, 0, f, a), '\0');
    vsnprintf(s.data(), s.size() + 1, f, b);
    va_end(a);
    va_end(b);
    return s;
}

static const char *env(const char *n) { const char *v = getenv(n); return v ? v : ""; }
static bool starts(string_view s, string_view p) { return s.substr(0, p.size()) == p; }
static bool digits(string_view s) { return !s.empty() && std::all_of(s.begin(), s.end(), [](char c) { return c >= '0' && c <= '9'; }); }

// --- files -------------------------------------------------------------------------------------------------------------------------------------

static bool slurp(int at, const string &path, string &to) {
    to.clear();
    int fd = openat(at, path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    char buf[16384];
    for (;;) {
        ssize_t n = read(fd, buf, sizeof buf);
        if (n < 0 && errno == EINTR) continue;
        if (n < 0) { close(fd); return false; }
        to.append(buf, n);
        if (n < (ssize_t)sizeof buf) break;   // the end of a regular file
    }
    close(fd);
    return true;
}
static Opt raw(int at, const string &path) { string s; return slurp(at, path, s) ? Opt(std::move(s)) : std::nullopt; }
static Opt raw(const string &path) { return raw(AT_FDCWD, path); }

static string subst(string s) {   // what $(cat file) leaves
    s.erase(std::remove(s.begin(), s.end(), '\0'), s.end());
    while (!s.empty() && s.back() == '\n') s.pop_back();
    return s;
}
static Opt cat(const string &path) { auto r = raw(path); return r ? Opt(subst(std::move(*r))) : std::nullopt; }
static bool is_file(const string &p) { struct stat s; return !stat(p.c_str(), &s) && S_ISREG(s.st_mode); }
static bool is_dir(const string &p) { struct stat s; return !stat(p.c_str(), &s) && S_ISDIR(s.st_mode); }
static bool is_exec(const string &p) { return !access(p.c_str(), X_OK); }

static void mkdirs(const string &p) {
    if (!mkdir(p.c_str(), 0777) || errno == EEXIST) return;
    size_t k = p.rfind('/');
    if (errno != ENOENT || k == string::npos || k == 0) decline("mkdir " + p);
    mkdirs(p.substr(0, k));
    if (mkdir(p.c_str(), 0777) && errno != EEXIST) decline("mkdir " + p);
}

static void write_all(int fd, string_view s) {
    while (!s.empty()) {
        ssize_t n = write(fd, s.data(), s.size());
        if (n < 0 && errno == EINTR) continue;
        if (n < 0) return;
        s.remove_prefix(n);
    }
}
static void write_atomic(const string &path, string_view data) {   // a temporary name of our own: two writers never share one
    string tmp = path + ".tmp" + std::to_string(getpid());
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0666);
    if (fd < 0) decline("write " + tmp);
    write_all(fd, data);
    close(fd);
    if (rename(tmp.c_str(), path.c_str())) { unlink(tmp.c_str()); decline("rename " + path); }
}
static void append_line(const string &path, const string &line) {
    int fd = open(path.c_str(), O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0666);
    if (fd < 0) return;
    write_all(fd, line);
    close(fd);
}

static void parallel(size_t n, const std::function<void(size_t)> &f) {   // the records are thousands of small files: the time is in the open calls
    unsigned t = n < 256 ? 1 : std::clamp(std::thread::hardware_concurrency(), 1u, 4u);
    std::atomic<size_t> next{0};
    auto work = [&] { for (size_t i; (i = next.fetch_add(32)) < n;) for (size_t k = i; k < std::min(n, i + 32); k++) f(k); };
    vector<std::thread> ts;
    for (unsigned i = 1; i < t; i++) {
        try { ts.emplace_back(work); } catch (...) { break; }
    }
    work();
    for (auto &x : ts) x.join();
}

// --- text as Python sees it: UTF-8 with replacement characters, universal newlines, lengths in code points -------------------------------------------

static size_t cp_len(unsigned char c) { return c < 0x80 ? 1 : c < 0xE0 ? 2 : c < 0xF0 ? 3 : 4; }   // of valid UTF-8
static uint32_t cp_at(string_view s, size_t i) {
    unsigned char c = s[i];
    size_t n = cp_len(c);
    uint32_t v = n == 1 ? c : c & (0xFF >> (n + 1));
    for (size_t k = 1; k < n; k++) v = v << 6 | (s[i + k] & 0x3F);
    return v;
}

static bool to_utf8(string_view s, string &to) {   // false = something had to be replaced
    bool ok = true;
    for (size_t i = 0; i < s.size();) {
        unsigned char c = s[i];
        size_t need = c < 0x80 ? 0 : c >= 0xC2 && c < 0xE0 ? 1 : c >= 0xE0 && c < 0xF0 ? 2 : c >= 0xF0 && c < 0xF5 ? 3 : 9;
        size_t k = 1;
        if (need != 9)
            for (; k <= need && i + k < s.size(); k++) {
                unsigned char d = s[i + k], lo = 0x80, hi = 0xBF;
                if (k == 1) {
                    if (c == 0xE0) lo = 0xA0; else if (c == 0xED) hi = 0x9F; else if (c == 0xF0) lo = 0x90; else if (c == 0xF4) hi = 0x8F;
                }
                if (d < lo || d > hi) break;
            }
        if (need != 9 && k == need + 1) to.append(s.substr(i, k));
        else { to += "\xEF\xBF\xBD"; ok = false; }
        i += k;
    }
    return ok;
}
static string pytext(string s) {
    bool plain = true;
    for (unsigned char c : s) if (c >= 0x80 || c == '\r') { plain = false; break; }
    if (plain) return s;
    string u, r;
    to_utf8(s, u);
    for (size_t i = 0; i < u.size(); i++) {
        if (u[i] != '\r') r += u[i];
        else { r += '\n'; if (i + 1 < u.size() && u[i + 1] == '\n') i++; }
    }
    return r;
}
static bool space(uint32_t c) {
    return (c >= 9 && c <= 13) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 ||
           c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000;
}
static vector<string_view> words_of(string_view s) {   // str.split()
    vector<string_view> r;
    size_t from = string::npos;
    for (size_t i = 0; i < s.size(); i += cp_len(s[i])) {
        bool sp = space(cp_at(s, i));
        if (sp && from != string::npos) { r.push_back(s.substr(from, i - from)); from = string::npos; }
        else if (!sp && from == string::npos) from = i;
    }
    if (from != string::npos) r.push_back(s.substr(from));
    return r;
}
static string strip(string_view s) {
    size_t a = 0, b = 0;
    bool any = false;
    for (size_t i = 0; i < s.size(); i += cp_len(s[i]))
        if (!space(cp_at(s, i))) { if (!any) a = i; any = true; b = i + cp_len(s[i]); }
    return any ? string(s.substr(a, b - a)) : "";
}
static vector<string_view> lines_of(string_view s) {   // str.splitlines()
    vector<string_view> r;
    size_t from = 0;
    for (size_t i = 0; i < s.size();) {
        uint32_t c = cp_at(s, i);
        size_t n = cp_len(s[i]);
        if ((c >= 10 && c <= 13) || (c >= 0x1C && c <= 0x1E) || c == 0x85 || c == 0x2028 || c == 0x2029) {
            r.push_back(s.substr(from, i - from));
            if (c == 13 && i + 1 < s.size() && s[i + 1] == '\n') n = 2;
            from = i + n;
        }
        i += n;
    }
    if (from < s.size()) r.push_back(s.substr(from));
    return r;
}
static size_t length(string_view s) { size_t n = 0; for (unsigned char c : s) n += (c & 0xC0) != 0x80; return n; }
static string cut(string_view s, size_t n, size_t from = 0) {   // s[from:from + n] in code points
    size_t i = 0;
    for (size_t k = 0; k < from && i < s.size(); k++) i += cp_len(s[i]);
    size_t j = i;
    for (size_t k = 0; k < n && j < s.size(); k++) j += cp_len(s[j]);
    return string(s.substr(i, j - i));
}
static string pad(string s, size_t n) { size_t l = length(s); if (l < n) s.append(n - l, ' '); return s; }

using Kv = vector<std::pair<string, string>>;
static Kv kv_of(const string &text) {   // key=value lines; the first of a key counts
    Kv r;
    for (string_view l : lines_of(text)) {
        size_t e = l.find('=');
        if (e != string::npos) r.emplace_back(l.substr(0, e), l.substr(e + 1));
    }
    return r;
}
static const string *find(const Kv &k, string_view key) { for (auto &p : k) if (p.first == key) return &p.second; return nullptr; }
static string get(const Kv &k, string_view key) { auto *v = find(k, key); return v ? *v : ""; }

static string jget(const string &job, string_view key) {   // queue.sh's jget: sed -n "s/^key=//p" | head -1
    for (size_t i = 0; i < job.size();) {
        size_t e = job.find('\n', i);
        if (e == string::npos) e = job.size();
        string_view l(job.data() + i, e - i);
        if (l.size() > key.size() && starts(l, key) && l[key.size()] == '=') return subst(string(l.substr(key.size() + 1)));
        i = e + 1;
    }
    return "";
}

// --- time ---------------------------------------------------------------------------------------------------------------------------------------

static double now_s() {
    if (const char *t = env("PZQ_NOW"); *t) return strtod(t, nullptr);   // the parity test's fixed clock
    timeval t;
    gettimeofday(&t, nullptr);
    return t.tv_sec + t.tv_usec / 1e6;
}
static string stamp(double at) {
    time_t t = (time_t)at;
    tm x;
    localtime_r(&t, &x);
    char b[32];
    strftime(b, sizeof b, "%Y-%m-%d %H:%M:%S", &x);
    return b;
}
static std::optional<double> epoch(const string &s) {   // datetime.strptime(...).timestamp(), with its choice in the hour that comes twice
    if (s.empty()) return std::nullopt;
    static const char form[] = "dddd-dd-dd dd:dd:dd";
    bool ok = s.size() == sizeof form - 1;
    for (size_t i = 0; ok && i < s.size(); i++) ok = form[i] == 'd' ? isdigit((unsigned char)s[i]) != 0 : s[i] == form[i];
    if (!ok) decline("time '" + s + "'");
    tm x{};
    x.tm_year = atoi(s.c_str()) - 1900, x.tm_mon = atoi(s.c_str() + 5) - 1, x.tm_mday = atoi(s.c_str() + 8);
    x.tm_hour = atoi(s.c_str() + 11), x.tm_min = atoi(s.c_str() + 14), x.tm_sec = atoi(s.c_str() + 17);
    tm y = x;
    long t = timegm(&y);
    if (x.tm_year < -899 || y.tm_mon != x.tm_mon || y.tm_mday != x.tm_mday || y.tm_hour != x.tm_hour || y.tm_min != x.tm_min || y.tm_sec != x.tm_sec) decline("time '" + s + "'");
    auto local = [](long u) { time_t v = u; tm z; localtime_r(&v, &z); return (long)timegm(&z); };
    long a = local(t) - t, u1 = t - a, t1 = local(u1), b;
    if (t1 == t) {
        b = local(u1 - 86400) - (u1 - 86400);
        if (a == b) return u1;
    } else b = t1 - u1;
    long u2 = t - b;
    if (local(u2) == t) return u2;
    if (t1 == t) return u1;
    return std::max(u1, u2);
}

// --- a small regular expression engine: what the patterns of order.py use, with Python's meaning -----------------------------------------------------
// The text is one byte per character: ASCII in lower case, W = a letter or digit outside ASCII, N = anything else outside ASCII.

constexpr unsigned char N = 0x80, W = 0x81;
static int char_class(uint32_t c) {   // -1 = not known here (rare scripts, other digits, letters that are equal to an ASCII one without case)
    auto in = [c](std::initializer_list<std::pair<uint32_t, uint32_t>> r) { for (auto &p : r) if (c >= p.first && c <= p.second) return true; return false; };
    if (c < 0x80) return isalnum(c) || c == '_' ? W : N;
    if (in({{0x130, 0x131}, {0x17F, 0x17F}})) return -1;
    if (in({{0xAA, 0xAA}, {0xB2, 0xB3}, {0xB5, 0xB5}, {0xB9, 0xBA}, {0xBC, 0xBE}, {0xC0, 0xD6}, {0xD8, 0xF6}, {0xF8, 0x24F}, {0x391, 0x3A1}, {0x3A3, 0x3CE}, {0x410, 0x44F}})) return W;
    if (in({{0x80, 0xBF}, {0xD7, 0xD7}, {0xF7, 0xF7}, {0x300, 0x36F}, {0x2010, 0x2027}, {0x202F, 0x205E}, {0x20AC, 0x20AC}, {0x2122, 0x2122}, {0x2190, 0x23FF}, {0x2500, 0x2775}, {0x2794, 0x27BF},
            {0xFE0F, 0xFE0F}, {0xFFFD, 0xFFFD}, {0x1F300, 0x1F64F}, {0x1F680, 0x1F6C5}})) return N;
    return -1;
}
static string folded(string_view s) {
    string r;
    r.reserve(s.size());
    for (size_t i = 0; i < s.size(); i += cp_len(s[i])) {
        uint32_t c = cp_at(s, i);
        if (c < 0x80) { r += (char)tolower(c); continue; }
        int k = char_class(c);
        if (k < 0) decline(fmt("character U+%04X", c));
        r += (char)k;
    }
    return r;
}

class Regex {
    enum Op : uint8_t { CHAR, SET, SPLIT, JMP, SAVE, EDGE, BACK, NOTBEHIND, MATCH };
    struct Ins { Op op; int x = 0, y = 0; string s = {}; };
    vector<Ins> code;
    const char *p, *end;
    int groups = 0;
    mutable string_view t;
    mutable vector<int> cap;

    static bool word(unsigned char c) { return c == W || isalnum(c) || c == '_'; }
    void alt() {   // SPLIT before each branch, JMP behind it
        vector<int> jumps;
        for (;;) {
            size_t at = code.size();
            code.push_back({SPLIT});
            seq();
            if (p < end && *p == '|') {
                p++;
                jumps.push_back(code.size());
                code.push_back({JMP});
                code[at].x = at + 1, code[at].y = code.size();
            } else {
                code[at] = {JMP, (int)at + 1};
                break;
            }
        }
        for (int j : jumps) code[j].x = code.size();
    }
    void seq() {
        while (p < end && *p != '|' && *p != ')') {
            size_t at = code.size();
            atom();
            if (p < end && (*p == '?' || *p == '*')) {
                bool star = *p++ == '*';
                code.insert(code.begin() + at, Ins{SPLIT});
                for (size_t i = at + 1; i < code.size(); i++)
                    if (code[i].op == SPLIT || code[i].op == JMP) code[i].x++, code[i].y++;
                if (star) code.push_back({JMP, (int)at});
                code[at].x = at + 1, code[at].y = code.size();
            }
        }
    }
    void atom() {
        char c = *p++;
        if (c == '(') {
            if (starts({p, size_t(end - p)}, "?<!")) {
                const char *q = strchr(p, ')');
                code.push_back({NOTBEHIND, 0, 0, string(p + 3, q)});
                p = q + 1;
                return;
            }
            int g = groups++;
            code.push_back({SAVE, 2 * g});
            alt();
            p++;
            code.push_back({SAVE, 2 * g + 1});
        } else if (c == '[') {
            string set;
            for (; *p != ']'; p++)
                if (p[1] == '-' && p[2] != ']') { for (int k = p[0]; k <= p[2]; k++) set += (char)k; p += 2; } else set += *p;
            p++;
            code.push_back({SET, 0, 0, set});
        } else if (c == '\\') {
            char e = *p++;
            if (e == 'b') code.push_back({EDGE});
            else if (e == 'd') code.push_back({SET, 0, 0, "0123456789"});
            else if (e == 'w') { string s = "_"; s += (char)W; for (int k = 0; k < 128; k++) if (isalnum(k)) s += (char)k; code.push_back({SET, 0, 0, s}); }
            else if (isdigit(e)) code.push_back({BACK, e - '1'});
            else code.push_back({CHAR, tolower(e)});
        } else code.push_back({CHAR, tolower(c)});
    }
    bool run(int pc, size_t i, size_t &e) const {
        for (;;) {
            const Ins &k = code[pc];
            switch (k.op) {
                case MATCH: e = i; return true;
                case CHAR: if (i >= t.size() || (unsigned char)t[i] != k.x) return false; i++, pc++; break;
                case SET: if (i >= t.size() || k.s.find(t[i]) == string::npos) return false; i++, pc++; break;
                case JMP: pc = k.x; break;
                case SPLIT: if (run(k.x, i, e)) return true; pc = k.y; break;
                case EDGE: if ((i > 0 && word(t[i - 1])) == (i < t.size() && word(t[i]))) return false; pc++; break;
                case NOTBEHIND: if (i >= k.s.size() && t.substr(i - k.s.size(), k.s.size()) == k.s) return false; pc++; break;
                case SAVE: { int old = cap[k.x]; cap[k.x] = i; if (run(pc + 1, i, e)) return true; cap[k.x] = old; return false; }
                case BACK: {
                    int a = cap[2 * k.x], b = cap[2 * k.x + 1];
                    if (a < 0 || b < 0 || t.substr(i, b - a) != t.substr(a, b - a)) return false;
                    i += b - a, pc++;
                }
            }
        }
    }
public:
    explicit Regex(const string &s) : p(s.data()), end(s.data() + s.size()) { alt(); code.push_back({MATCH}); }
    bool search(string_view text, size_t &from, size_t &to) const {   // from: where to start, then where it matched
        t = text;
        for (size_t i = from; i <= text.size(); i++) {
            cap.assign(2 * groups, -1);
            if (run(0, i, to)) { from = i; return true; }
        }
        return false;
    }
    bool in(string_view text) const { size_t a = 0, b; return search(text, a, b); }
};

// --- JSON ---------------------------------------------------------------------------------------------------------------------------------------

struct Json {
    char type = 0;   // o a s n l
    string str;
    double num = 0;
    vector<std::pair<string, Json>> obj;
    vector<Json> arr;
    const Json *get(string_view k) const { const Json *r = nullptr; for (auto &p : obj) if (p.first == k) r = &p.second; return r; }
    const Json &at(string_view k) const { auto *r = get(k); if (!r) decline("no \"" + string(k) + "\" in the JSON"); return *r; }
};
struct JsonReader {
    string_view s;
    size_t i = 0;
    [[noreturn]] void bad() const { decline("JSON"); }
    void ws() { while (i < s.size() && strchr(" \t\r\n", s[i]) && s[i]) i++; }
    char peek() { ws(); if (i >= s.size()) bad(); return s[i]; }
    void need(char c) { if (peek() != c) bad(); i++; }
    unsigned hex() {
        unsigned v = 0;
        for (int k = 0; k < 4; k++, i++) { if (i >= s.size() || !isxdigit((unsigned char)s[i])) bad(); v = v * 16 + (isdigit((unsigned char)s[i]) ? s[i] - '0' : tolower(s[i]) - 'a' + 10); }
        return v;
    }
    string text() {
        need('"');
        string r;
        while (i < s.size() && s[i] != '"') {
            if ((unsigned char)s[i] < 0x20) bad();
            if (s[i] != '\\') { r += s[i++]; continue; }
            if (++i >= s.size()) bad();
            char c = s[i++];
            if (c == 'u') {
                unsigned v = hex();
                if (v >= 0xD800 && v < 0xDC00) {
                    if (s.substr(i, 2) != "\\u") bad();
                    i += 2;
                    unsigned l = hex();
                    if (l < 0xDC00 || l > 0xDFFF) bad();
                    v = 0x10000 + ((v - 0xD800) << 10) + (l - 0xDC00);
                } else if (v >= 0xDC00 && v < 0xE000) bad();
                if (v < 0x80) r += (char)v;
                else if (v < 0x800) r += (char)(0xC0 | v >> 6), r += (char)(0x80 | (v & 63));
                else if (v < 0x10000) r += (char)(0xE0 | v >> 12), r += (char)(0x80 | (v >> 6 & 63)), r += (char)(0x80 | (v & 63));
                else r += (char)(0xF0 | v >> 18), r += (char)(0x80 | (v >> 12 & 63)), r += (char)(0x80 | (v >> 6 & 63)), r += (char)(0x80 | (v & 63));
            } else {
                const char *f = "\"\\/bfnrt", *t = "\"\\/\b\f\n\r\t", *k = strchr(f, c);
                if (!c || !k) bad();
                r += t[k - f];
            }
        }
        need('"');
        return r;
    }
    Json value() {
        Json v;
        char c = peek();
        if (c == '{') {
            v.type = 'o', i++;
            if (peek() == '}') { i++; return v; }
            for (;;) {
                ws();
                string k = text();
                need(':');
                v.obj.emplace_back(std::move(k), value());
                if (peek() == ',') { i++; continue; }
                need('}');
                return v;
            }
        }
        if (c == '[') {
            v.type = 'a', i++;
            if (peek() == ']') { i++; return v; }
            for (;;) {
                v.arr.push_back(value());
                if (peek() == ',') { i++; continue; }
                need(']');
                return v;
            }
        }
        if (c == '"') { v.type = 's', v.str = text(); return v; }
        for (const char *w : {"true", "false", "null"}) if (starts(s.substr(i), w)) { v.type = 'l', v.str = w, i += strlen(w); return v; }
        size_t from = i;
        while (i < s.size() && strchr("+-.eE0123456789", s[i]) && s[i]) i++;
        if (from == i) bad();
        string n(s.substr(from, i - from));
        char *e;
        v.type = 'n', v.num = strtod(n.c_str(), &e);
        if (*e) bad();
        return v;
    }
    static Json parse(string_view s) { JsonReader r{s}; Json v = r.value(); r.ws(); if (r.i != s.size()) r.bad(); return v; }
};
static string json_text(string_view s) {   // json.dumps of a string
    string r = "\"";
    for (size_t i = 0; i < s.size(); i += cp_len(s[i])) {
        uint32_t c = cp_at(s, i);
        const char *f = "\"\\\b\f\n\r\t", *t = "\"\\bfnrt", *k = c && c < 0x80 ? strchr(f, (int)c) : nullptr;
        if (k) r += '\\', r += t[k - f];
        else if (c >= 0x20 && c < 0x7F) r += (char)c;
        else if (c == 0x7F) r += (char)c;
        else if (c < 0x10000) r += fmt("\\u%04x", c);
        else r += fmt("\\u%04x\\u%04x", 0xD800 + ((c - 0x10000) >> 10), 0xDC00 + ((c - 0x10000) & 0x3FF));
    }
    return r + '"';
}

// --- md5 (the signature of a job) ----------------------------------------------------------------------------------------------------------------

static string md5(string m) {
    static const int sh[] = {7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21};
    uint32_t h[4] = {0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476}, k[64];
    for (int i = 0; i < 64; i++) k[i] = (uint32_t)floor(fabs(sin(i + 1.0)) * 4294967296.0);
    uint64_t bits = m.size() * 8;
    m += (char)0x80;
    while (m.size() % 64 != 56) m += '\0';
    for (int i = 0; i < 8; i++) m += (char)(bits >> (8 * i));
    for (size_t o = 0; o < m.size(); o += 64) {
        uint32_t w[16], a = h[0], b = h[1], c = h[2], d = h[3];
        memcpy(w, m.data() + o, 64);   // little-endian machines only: native.sh builds on x86-64 and arm64
        for (int i = 0; i < 64; i++) {
            uint32_t f;
            int g;
            if (i < 16) f = (b & c) | (~b & d), g = i;
            else if (i < 32) f = (d & b) | (~d & c), g = (5 * i + 1) % 16;
            else if (i < 48) f = b ^ c ^ d, g = (3 * i + 5) % 16;
            else f = c ^ (b | ~d), g = (7 * i) % 16;
            uint32_t x = a + f + k[i] + w[g];
            int r = sh[i / 16 * 4 + i % 4];
            a = d, d = c, c = b, b += x << r | x >> (32 - r);
        }
        h[0] += a, h[1] += b, h[2] += c, h[3] += d;
    }
    string r;
    for (uint32_t v : h) for (int i = 0; i < 4; i++) r += fmt("%02x", v >> (8 * i) & 255);
    return r;
}

// --- the queue folder and the machines ----------------------------------------------------------------------------------------------------------

static string script, repo, Q, conf_path;   // queue.sh as it was called, its checkout, the queue folder as given, machines.conf

static vector<string> list_dir(const string &p, bool hidden) {   // sorted by bytes, as Python sorts UTF-8 names
    vector<string> r;
    DIR *d = opendir(p.c_str());
    if (!d) return r;
    while (dirent *e = readdir(d)) {
        string_view n = e->d_name;
        if (n == "." || n == ".." || (!hidden && n[0] == '.')) continue;
        r.emplace_back(n);
    }
    closedir(d);
    std::sort(r.begin(), r.end());
    return r;
}
static int jobs_fd() {
    static int fd = open((Q + "/jobs").c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    return fd;
}

// GNU sort -V on the names (gnulib filevercmp): with_status' order
static int ver_order(string_view s, size_t i) {
    if (i >= s.size()) return -1;
    unsigned char c = s[i];
    return isdigit(c) ? 0 : isalpha(c) ? c : c == '~' ? -2 : c + 256;
}
static int ver_part(string_view a, string_view b) {
    size_t i = 0, j = 0;
    auto dig = [](string_view s, size_t k) { return k < s.size() && isdigit((unsigned char)s[k]); };
    while (i < a.size() || j < b.size()) {
        int first = 0;
        while ((i < a.size() && !dig(a, i)) || (j < b.size() && !dig(b, j))) {
            int x = ver_order(a, i), y = ver_order(b, j);
            if (x != y) return x - y;
            i++, j++;
        }
        while (i < a.size() && a[i] == '0') i++;
        while (j < b.size() && b[j] == '0') j++;
        while (dig(a, i) && dig(b, j)) { if (!first) first = a[i] - b[j]; i++, j++; }
        if (dig(a, i)) return 1;
        if (dig(b, j)) return -1;
        if (first) return first;
    }
    return 0;
}
static size_t ver_prefix(string_view s) {   // without (\.[A-Za-z~][A-Za-z0-9~]*)* at the end
    size_t end = 0;
    for (size_t i = 0; i < s.size();) {
        i++;
        end = i;
        while (i + 1 < s.size() && s[i] == '.' && (isalpha((unsigned char)s[i + 1]) || s[i + 1] == '~'))
            for (i += 2; i < s.size() && (isalnum((unsigned char)s[i]) || s[i] == '~');) i++;
    }
    return end;
}
static bool ver_less(const string &a, const string &b) {
    size_t p = ver_prefix(a), q = ver_prefix(b);
    int r = ver_part(string_view(a).substr(0, p), string_view(b).substr(0, q));
    if (!r && (p != a.size() || q != b.size())) r = ver_part(a, b);
    return r ? r < 0 : a < b;
}

struct Conf {
    vector<string> names;
    vector<std::pair<string, string>> lines;   // section line, line
    void load() {
        string t = raw(conf_path).value_or(""), sec;
        for (size_t i = 0; i < t.size();) {
            size_t e = std::min(t.find('\n', i), t.size());
            string l = t.substr(i, e - i);
            i = e + 1;
            if (!l.empty() && l[0] == '[') {
                sec = l;
                l.erase(std::remove_if(l.begin(), l.end(), [](char c) { return c == '[' || c == ']'; }), l.end());
                names.push_back(l);
            }
            lines.emplace_back(sec, l);
        }
        if (names.empty()) decline("no machines in " + conf_path);
        for (auto &n : names)
            for (unsigned char c : n) if (!isalnum(c) && !strchr("_-", c)) decline("machine name");
    }
    string get(const string &m, const string &key, const string &def = "") const {
        for (auto &[s, l] : lines) if (s == "[" + m + "]" && starts(l, key + "=")) { string v = l.substr(key.size() + 1); return v.empty() ? def : v; }
        return def;
    }
    bool has(const string &m) const { return std::find(names.begin(), names.end(), m) != names.end(); }
    bool local(const string &m) const { return get(m, "local") == "true"; }
} conf;

static string mstate(const string &m) { return cat(Q + "/machines/" + m + "/state").value_or("unknown"); }

static bool alive(const string &pidfile, const string &wants) {   // wants: '.' stands for any character, as in the grep
    auto p = cat(pidfile);
    if (!p || p->empty()) return false;
    if (!digits(*p) || p->size() > 9) decline("pid '" + *p + "'");
    if (kill(atoi(p->c_str()), 0)) return false;
    string c = raw("/proc/" + *p + "/cmdline").value_or("");
    std::replace(c.begin(), c.end(), '\0', ' ');
    for (size_t i = 0; i + wants.size() <= c.size(); i++) {
        size_t k = 0;
        while (k < wants.size() && (wants[k] == '.' ? c[i + k] != '\n' : wants[k] == c[i + k])) k++;
        if (k == wants.size()) return true;
    }
    return false;
}
static bool worker_alive(const string &m) { return alive(Q + "/worker-" + m + ".pid", "queue.sh worker --machine " + m); }
static bool monitor_alive() { return alive(Q + "/monitor.pid", "queue.sh monitor"); }

static string clean(string_view s) {   // tr -c 'A-Za-z0-9._-' '_'
    string r(s);
    for (char &c : r) if (!isalnum((unsigned char)c) && !strchr("._-", c)) c = '_';
    return r;
}
static string session_id() {
    if (*env("PZQ_SESSION")) return clean(env("PZQ_SESSION"));
    if (*env("CLAUDE_CODE_SESSION_ID")) return clean(env("CLAUDE_CODE_SESSION_ID"));
    if (!getenv("USER")) decline("no USER");
    return clean(string(env("USER")) + "-pid" + std::to_string(getppid()));
}
static Opt session_machine(const string &sid) { return cat(Q + "/sessions/" + sid + "/machine"); }
static string session_name(const string &sid) { return cat(Q + "/sessions/" + sid + "/name").value_or(sid.substr(0, 8)); }
static string oneline(string s) {
    for (char &c : s) if (c == '\n' || c == '\r') c = ' ';
    return s;
}
static void session_set(const string &sid, const string &key, const string &value) {
    string s = Q + "/sessions/" + sid;
    mkdirs(s);
    if (!is_file(s + "/first_seen")) write_atomic(s + "/first_seen", stamp(now_s()) + "\n");
    write_atomic(s + "/" + key, value + "\n");
    if (key == "progress") write_atomic(s + "/progress_at", stamp(now_s()) + "\n");
}

static string id_of(const string &name) { return name.substr(0, name.find('-')); }

struct Active { string name, status, job; };
static vector<Active> with_status(std::initializer_list<const char *> want) {   // jobs with one of these states, in the order of sort -V
    vector<string> names = list_dir(Q + "/jobs", true);
    vector<Opt> st(names.size());
    parallel(names.size(), [&](size_t i) {
        string s;
        if (slurp(jobs_fd(), names[i] + "/status", s) && s.size() < 4096) st[i] = std::move(s);
    });
    vector<Active> r;
    for (size_t i = 0; i < names.size(); i++) {
        if (!st[i]) continue;
        bool hit = false;
        for (string_view w : want) hit |= starts(*st[i], w) && (st[i]->size() == w.size() || (*st[i])[w.size()] == '\n');
        if (hit) r.push_back({names[i], subst(*st[i]), raw(jobs_fd(), names[i] + "/job").value_or("")});
    }
    std::sort(r.begin(), r.end(), [](auto &a, auto &b) { return ver_less(a.name, b.name); });
    return r;
}

static bool collate_less(const string &a, const string &b) { int r = strcoll(a.c_str(), b.c_str()); return r ? r < 0 : a < b; }

static string find_job(const string &key) {   // by id or label (newest), as queue.sh's find_job; the folder as `ls` prints it
    string jobs = Q + "/jobs/";
    if (key.find('/') != string::npos) decline("job key");
    if (size_t k = key.find_first_not_of("0123456789"); k && k != string::npos && key[k] == '-' && k + 1 < key.size() && is_dir(jobs + key)) return jobs + key;
    vector<string> hits;
    if (digits(key)) {
        if (key.size() > 9) decline("job key");
        string p = fmt("%04ld-", atol(key.c_str()));
        for (auto &n : list_dir(jobs, false)) if (starts(n, p)) hits.push_back(jobs + n);
        if (hits.size() > 1) setlocale(LC_COLLATE, ""), std::sort(hits.begin(), hits.end(), collate_less);
    } else {
        string e = "-" + key;
        vector<std::pair<timespec, string>> t;
        for (auto &n : list_dir(jobs, false))
            if (n.size() >= e.size() && n.compare(n.size() - e.size(), e.size(), e) == 0) {
                struct stat s;
                if (!fstatat(jobs_fd(), n.c_str(), &s, AT_SYMLINK_NOFOLLOW)) t.push_back({s.st_mtim, jobs + n});
            }
        if (t.size() > 1) setlocale(LC_COLLATE, "");
        std::sort(t.begin(), t.end(), [](auto &a, auto &b) {
            if (a.first.tv_sec != b.first.tv_sec) return a.first.tv_sec > b.first.tv_sec;
            if (a.first.tv_nsec != b.first.tv_nsec) return a.first.tv_nsec > b.first.tv_nsec;
            return collate_less(a.second, b.second);
        });
        for (auto &x : t) hits.push_back(x.second);
    }
    if (hits.empty()) decline("no job " + key);
    return hits[0];
}

// --- order.py: rank -------------------------------------------------------------------------------------------------------------------------------

struct Cand {
    string dir, id, label, kind, session, intent, progress, waited = "None";
    double wait = 0;    // minutes, 0 when unknown
    long est = 0, num = 0;   // est 0 = none
    int pos = 1;
    bool prio = false;
};
struct Rank { int rc = 1; string how, plan; vector<std::pair<const Cand *, double>> order; vector<long> etas; vector<Cand> cands, prio; };

static const char *URGENT =
    "\\brelease (of master|of the|candidate|zip|build|blocker|check)|\\brelease\\.sh|\\bpublish(es|ing)? |\\bhot-?fix|\\bregression (check|test)|"
    "\\bunblocks?\\b|\\bblocks (the|two|three|other|others|all|every)|\\bblocked on this|\\bwaits? (for|on) (this|it|them|that)\\b|"
    "\\b(runs|jobs|sessions)( of others?( sessions)?)? (depend on|need|wait for)\\b|\\b(is|are) waiting for\\b|\\bdepends? on (this|it)\\b|\\bothers? (need|depend|wait)|\\bplayers? (wait|cannot|can't|report)|(?<!not )\\burgent\\b";
static const char *NOT_URGENT = "\\bnot urgent\\b|\\bno hurry\\b|\\bmay go (behind|after|last)\\b|\\bcan go (behind|after|last)\\b";
static const char *LAST_STEP =
    "\\blast (step|check|run)\\b|\\bfinal (verification|check|run|encode)\\b|\\bbefore (the|a|my) (commit|merge|release)\\b|"
    "\\bthen commit\\b|\\bwrap(ping)?[- ]?up\\b|\\b([2-9]|\\d\\d)(/| of )\\6\\b";
static const char *LAYA_RULES =
    "Pick the job the shared machine runs next. A job that waited over 45 minutes goes first. Then urgent work: a release, a build or check others wait for, "
    "a session on its last step. Then a session's first job before another session's second. Else the longer wait and the shorter job. "
    "On a laptop a game run goes before a build that waited under 10 minutes.";
static const char LETTERS[] = "ABCDEFGHIJKLMNOP";

static vector<const Cand *> take_turns(vector<const Cand *> left, const std::function<double(const Cand *)> &value) {   // a session's own jobs stay in the order it submitted them
    vector<const Cand *> order;
    while (!left.empty()) {
        const Cand *best = nullptr;
        double bv = 0;
        for (auto *c : left) {
            if (std::any_of(left.begin(), left.end(), [c](auto *o) { return o->session == c->session && o->pos < c->pos; })) continue;
            double v = value(c);
            if (!best || v > bv || (v == bv && -c->num > -best->num)) best = c, bv = v;
        }
        if (!best) decline("no first job");
        order.push_back(best);
        left.erase(std::find(left.begin(), left.end(), best));
    }
    return order;
}

static vector<const Cand *> rules_rank(const string &machine, const vector<Cand> &cands, string &how) {
    static const Regex urgent(URGENT), not_urgent(NOT_URGENT), last_step(LAST_STEP);
    bool laptop = machine != "desktop", runs = std::any_of(cands.begin(), cands.end(), [](auto &c) { return c.kind == "run"; });
    std::map<string, std::pair<double, string>> rated;
    for (auto &c : cands) {
        string text = folded(c.intent + " | " + c.progress), why;
        double w = c.wait, s = std::min(w, 45.0) / 45 * 12 - 2 * std::log2(std::max(c.est ? c.est : 60L, 30L) / 60.0);
        auto add = [&why](const char *x) { why += why.empty() ? "" : ", "; why += x; };
        s += w > 45 ? 60 + w / 10 : 0;
        if (w > 45) add("waited long");
        bool u = urgent.in(text) && !not_urgent.in(text);
        if (u) s += 26, add("urgent");
        if (last_step.in(text) || c.kind == "media") s += 14, add("last step");
        s -= c.pos > 1 ? 12 : 0;
        s -= c.kind == "build" && laptop && runs && w < 10 && !u ? 30 : 0;
        rated[c.id] = {s, why};
    }
    vector<const Cand *> left;
    for (auto &c : cands) left.push_back(&c);
    auto order = take_turns(left, [&](const Cand *c) { return rated[c->id].first; });
    string why = rated[order[0]->id].second;
    how = "rules in code; first because: " + (why.empty() ? "long wait, short job" : why);
    return order;
}

static string short_text(const string &s, size_t n) {
    string r;
    for (string_view w : words_of(s)) { if (!r.empty()) r += ' '; r += w; }
    if (length(r) <= n) return r;
    r = cut(r, n);
    size_t k = r.rfind(' ');
    return k == string::npos ? r : r.substr(0, k);
}

static Opt ask_laya(const string &body, string &answer) {   // the error as urllib words it, or nothing
    const char *u = env("PZQ_LAYA_URL");
    string url = *u ? u : "http://127.0.0.1:8767", host, path;
    if (*env("http_proxy") || *env("HTTP_PROXY") || !starts(url, "http://")) decline("the way to Laya");
    host = url.substr(7);
    size_t k = host.find('/');
    if (k != string::npos) path = host.substr(k), host.resize(k);
    k = host.find(':');
    int port = k == string::npos ? 80 : atoi(host.c_str() + k + 1);
    sockaddr_in a{};
    a.sin_family = AF_INET, a.sin_port = htons(port);
    if (inet_pton(AF_INET, host.substr(0, k).c_str(), &a.sin_addr) != 1 || port < 1 || port > 65535) decline("the way to Laya");
    int fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
    timeval t{20, 0};
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &t, sizeof t);
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &t, sizeof t);
    if (connect(fd, (sockaddr *)&a, sizeof a)) {
        int e = errno;
        close(fd);
        return e == EINPROGRESS || e == EAGAIN ? "<urlopen error timed out>" : fmt("<urlopen error [Errno %d] %s>", e, strerror(e));
    }
    string req = "POST " + path + "/order HTTP/1.1\r\nAccept-Encoding: identity\r\nContent-Length: " + std::to_string(body.size()) + "\r\nHost: " + host +
                 "\r\nUser-Agent: pzq\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n" + body, r;
    for (string_view s = req; !s.empty();) {
        ssize_t n = send(fd, s.data(), s.size(), MSG_NOSIGNAL);
        if (n <= 0) { close(fd); decline("sending to Laya"); }
        s.remove_prefix(n);
    }
    char buf[8192];
    ssize_t n;
    while ((n = recv(fd, buf, sizeof buf, 0)) > 0) r.append(buf, n);
    int e = errno;
    close(fd);
    if (n < 0) { if (e == EAGAIN) return "timed out"; decline("reading from Laya"); }
    size_t head = r.find("\r\n\r\n");
    int code = 0;
    if (head == string::npos || sscanf(r.c_str(), "HTTP/%*s %d", &code) != 1) decline("Laya's answer");
    string h = r.substr(0, head);
    if (code >= 400) {
        size_t a1 = h.find(' '), a2 = h.find(' ', a1 + 1), e1 = std::min(h.find('\r'), h.size());
        return fmt("HTTP Error %d: ", code) + (a2 < e1 ? h.substr(a2 + 1, e1 - a2 - 1) : "");
    }
    for (char &c : h) c = tolower(c);
    if (code != 200 || h.find("transfer-encoding") != string::npos) decline("Laya's answer");
    answer = r.substr(head + 4);
    return std::nullopt;
}

static vector<std::pair<const Cand *, double>> laya_rank(const string &machine, const vector<Cand> &cands, bool desktop_busy, bool rules_only, string &how, string &log) {
    auto order = rules_rank(machine, cands, how);
    vector<std::pair<const Cand *, double>> r;
    for (auto *c : order) r.emplace_back(c, 0.0);
    if (rules_only || how.find("long wait, short job") == string::npos) return r;
    if (desktop_busy) { how += " (a desktop job runs, Laya is not asked)"; return r; }
    vector<const Cand *> use(order.begin(), order.begin() + std::min<size_t>(order.size(), 12));
    std::stable_sort(use.begin(), use.end(), [](auto *a, auto *b) { return a->num < b->num; });
    string state = "machine: " + machine + (machine == "desktop" ? " (desktop)\n" : " (laptop)\n"), crit;
    for (size_t i = 0; i < use.size(); i++) {
        auto &c = *use[i];
        string l(1, LETTERS[i]);
        state += (i ? "\n" : "") + l + ": session " + c.session + " | intent: " + short_text(c.intent, 220) + " | progress: " + short_text(c.progress, 110);
        string t = fmt("waited %ld min, ~%ld s, ", (long)std::nearbyint(c.wait), c.est ? c.est : 60L) + c.kind + fmt(", job %d of session ", c.pos) + short_text(c.session, 18) + ": " + short_text(c.intent, 60);
        crit += (i ? ", " : "") + json_text(l) + ": " + json_text(t);
    }
    string body = "{\"state\": " + json_text(state) + ", \"questions\": {\"next\": {\"type\": \"choice\", \"instructions\": " + json_text(LAYA_RULES) + ", \"criteria\": {" + crit + "}}}}";
    string answer;
    if (auto err = ask_laya(body, answer)) {
        log = "order: Laya unavailable, rules alone: " + *err + "\n";
        how += " (Laya unavailable)";
        return r;
    }
    Json a = JsonReader::parse(answer);
    const Json &pr = a.at("probabilities");
    std::map<string, double> p;
    for (size_t i = 0; i < use.size(); i++) {
        const Json &v = pr.at(string(1, LETTERS[i]));
        if (v.type != 'n') decline("Laya's answer");
        p[use[i]->id] = v.num;
    }
    auto first = take_turns(use, [&](const Cand *c) { return p[c->id]; });
    r.clear();
    for (auto *c : first) r.emplace_back(c, p[c->id]);
    for (auto *c : order) if (std::find(use.begin(), use.end(), c) == use.end()) { auto k = p.find(c->id); r.emplace_back(c, k == p.end() ? 0.0 : k->second); }
    how = fmt("Laya, %.0f%% sure; the rules found nothing urgent", r[0].second * 100);
    return r;
}

static string py_path(const string &p) {   // str(Path(p))
    if (p.find_first_of("*?[") != string::npos || starts(p, "//")) decline("queue folder name");
    string r = p[0] == '/' ? "/" : "";
    for (size_t i = 0; i < p.size();) {
        size_t e = std::min(p.find('/', i), p.size());
        string part = p.substr(i, e - i);
        if (!part.empty() && part != ".") { if (!r.empty() && r.back() != '/') r += '/'; r += part; }
        i = e + 1;
    }
    return r.empty() ? "." : r;
}
static long size_of(const Kv &j) {   // int(j.get("size") or 0)
    string s = get(j, "size");
    if (s.empty()) return 0;
    if (!digits(s) || s.size() > 12) decline("size '" + s + "'");
    return atol(s.c_str());
}

static void rank(const string &queue, const string &machine, Rank &r, string &log) {   // everything order.py's rank prints and writes; exits by Decline before it writes
    const string q = py_path(queue), jobs = q + "/jobs/";
    const double now = now_s();
    vector<string> names = list_dir(jobs, false);
    vector<string> st(names.size());
    int jd = open(jobs.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    parallel(names.size(), [&](size_t i) { string s; st[i] = slurp(jd, names[i] + "/status", s) ? strip(pytext(std::move(s))) : "unknown"; });
    struct J { string dir; Kv kv; };
    vector<J> pending, running;
    bool desktop_busy = false;
    for (size_t i = 0; i < names.size(); i++) {
        if (st[i] != "pending" && st[i] != "running") continue;
        Kv kv = kv_of(pytext(raw(jd, names[i] + "/job").value_or("")));
        const string *m = find(kv, "machine");
        if (!m) continue;
        desktop_busy |= st[i] == "running" && *m == "desktop";
        if (*m == machine) (st[i] == "pending" ? pending : running).push_back({jobs + names[i], std::move(kv)});
    }
    auto rd = [](const string &p) { auto t = raw(p); return t ? strip(pytext(std::move(*t))) : ""; };
    auto is_prio = [&](const Kv &j) {
        auto *s = find(j, "session");
        return !access((q + "/sessions/" + (s ? *s : "?") + "/priority").c_str(), F_OK) || starts(get(j, "intent"), "MAINTAINER PRIORITY");
    };
    auto sess_name = [&](const string &sid) { string n = rd(q + "/sessions/" + sid + "/name"); return n.empty() ? cut(sid, 8) : n; };
    const string none = "(not given)";
    std::map<string, int> own;
    vector<Cand> cands;
    for (auto &j : pending) {
        Cand c;
        for (const char *k : {"id", "label", "kind", "session"}) if (!find(j.kv, k)) decline(string("a job without ") + k);
        string sid = get(j.kv, "session");
        c.dir = j.dir, c.id = get(j.kv, "id"), c.label = get(j.kv, "label"), c.kind = get(j.kv, "kind"), c.session = sess_name(sid);
        c.intent = get(j.kv, "intent"), c.progress = get(j.kv, "progress");
        if (c.intent.empty()) c.intent = none;
        if (c.progress.empty()) c.progress = rd(q + "/sessions/" + sid + "/progress");
        if (c.progress.empty()) c.progress = none;
        if (!digits(c.id) || c.id.size() > 9) decline("id '" + c.id + "'");
        c.num = atol(c.id.c_str());
        if (auto sub = epoch(get(j.kv, "submitted"))) c.waited = fmt("%.1f", (now - *sub) / 60), c.wait = strtod(c.waited.c_str(), nullptr);
        c.est = size_of(j.kv), c.pos = ++own[sid], c.prio = is_prio(j.kv);
        cands.push_back(std::move(c));
    }
    if (cands.empty()) { close(jd); r.rc = 1; return; }
    long left = 0;
    string run_line;
    if (!running.empty()) {
        auto &j = running[0];
        if (!find(j.kv, "label")) decline("a running job without a label");
        auto at = epoch(rd(j.dir + "/started"));
        auto *sid = find(j.kv, "session");
        long size = size_of(j.kv);
        left = std::max(0L, size - (at ? (long)(now - *at) : 0));
        run_line = " running: " + get(j.kv, "label") + " (" + sess_name(sid ? *sid : "?") + fmt("), ~%ld s left of ~", left) + (size ? std::to_string(size) : "None") + " s\n";
    }
    for (auto &c : cands) (c.prio ? r.prio : r.cands).push_back(std::move(c));
    std::stable_sort(r.prio.begin(), r.prio.end(), [](auto &a, auto &b) { return a.id < b.id; });
    if (r.cands.size() <= 1) {
        for (auto &c : r.cands) r.order.emplace_back(&c, 1.0);
        r.how = "single candidate";
    } else {
        string o = env("PZQ_ORDER");
        if (o.empty()) o = rd(string(env("HOME")) + "/.config/pzopt/queue-order");
        r.order = laya_rank(machine, r.cands, desktop_busy, o == "rules", r.how, log);
    }
    if (!r.prio.empty()) {
        // whether the job started last here was a priority one: the turns alternate
        vector<Kv> kv(names.size());
        vector<string> at(names.size());
        parallel(names.size(), [&](size_t i) {
            string s;
            if (st[i] == "pending" || !slurp(jd, names[i] + "/job", s)) return;
            kv[i] = kv_of(pytext(std::move(s)));
            if (get(kv[i], "machine") == machine && slurp(jd, names[i] + "/started", s)) at[i] = strip(pytext(std::move(s)));
        });
        double best = -1;
        bool last = false;
        for (size_t i = 0; i < names.size(); i++) {
            if (kv[i].empty() || !find(kv[i], "machine") || get(kv[i], "machine") != machine) continue;
            double t = epoch(at[i]).value_or(0);
            if (t > best) best = t, last = is_prio(kv[i]);
        }
        auto theirs = std::move(r.order);
        r.order.clear();
        size_t a = 0, b = 0;
        for (bool mine = !last; a < r.prio.size() || b < theirs.size(); mine = !mine)
            if ((mine && a < r.prio.size()) || b == theirs.size()) r.order.emplace_back(&r.prio[a++], 1.0);
            else r.order.push_back(theirs[b++]);
        r.how = fmt("%zu maintainer-priority job(s) take turns with the others; ", r.prio.size()) + r.how;
    }
    close(jd);
    r.plan = "plan for " + machine + " at " + stamp(now) + " (" + r.how + ")\n" + run_line;
    int n = 0;
    for (auto &[c, p] : r.order) {
        r.etas.push_back(left);
        r.plan += fmt("%2d. ", ++n) + c->id + " " + pad(cut(c->label, 30), 30) + " " + pad(cut(c->session, 22), 22) + " ~" + (c->est ? std::to_string(c->est) : "?") + " s, waited " + c->waited +
                  fmt(" min, starts in ~%.1f min  p=%.2f  intent: ", left / 60.0, p) + cut(c->intent, 80) + "\n";
        left += c->est ? c->est : 60;
    }
    mkdirs(q + "/machines/" + machine);
    write_atomic(q + "/machines/" + machine + "/plan", r.plan);
    r.rc = 0;
}
static string rank_lines(const Rank &r) {
    string s;
    for (size_t i = 0; i < r.order.size(); i++) s += r.order[i].first->dir + fmt("\t%.3f\t%ld\n", r.order[i].second, r.etas[i]);
    return s;
}

// --- order.py: suggest, resources ------------------------------------------------------------------------------------------------------------------

struct Bench { string name, args, what; vector<string> resources; };
struct Catalog { vector<std::pair<string, string>> resources; vector<Bench> benches; };
static Catalog catalog() {
    string t = raw(repo + "/harness/queue/benches.json").value_or(""), u;
    if (!to_utf8(t, u)) decline("benches.json");
    Json j = JsonReader::parse(u);
    Catalog c;
    for (auto &[k, v] : j.at("resources").obj) c.resources.emplace_back(k, v.str);
    for (auto &b : j.at("benches").arr) {
        Bench x{b.at("name").str, b.at("args").str, b.at("what").str, {}};
        for (auto &r : b.at("resources").arr) x.resources.push_back(r.str);
        c.benches.push_back(std::move(x));
    }
    return c;
}

static const vector<std::pair<const char *, vector<const char *>>> SCENES = {
    {"storm|thunder|rain|puddles?|lightning", {"storm"}}, {"fog|mist", {"fog"}}, {"louisville|horde|zombies?|crowd|population", {"louisville"}},
    {"helicopter|chopper", {"helicopter"}}, {"house alarm|car alarm|world sound|addsound", {"alarm-storm"}}, {"sounds?|audio|fmod", {"sound-storm-horde"}},
    {"zoom(ing|ed)?", {"zoom-cycle"}}, {"torch|night|flashlight", {"night-torch"}}, {"flicker\\w*|blink\\w*", {"flicker"}}, {"screenshot|black tiles?", {"shot"}},
    {"boot|load(ing)?( times?| a save| the save)|start-?up", {"load"}}, {"ragdolls?|shoot\\w*|gunfire|corpses?", {"horde-shoot"}},
    {"reflections?|mirrors?", {"reflections-walk"}}, {"chunk (latency|streaming|arrival)|streaming|dri(ve|ving)|120 km/h", {"drive-120", "drive-120-south"}},
    {"60 km/h", {"drive-60"}}, {"uncapped|headroom", {"spin-uncapped"}}, {"spin(ning)?|cutaways?", {"spin"}}, {"gc|garbage|hot ?saves?", {"walk-hitch"}}, {"church", {"church-square"}}};

static bool tokens_cover(const string &want, const string &given) {
    auto sub = words_of(given), toks = words_of(want);
    std::set<std::pair<string_view, string_view>> pairs;
    for (size_t i = 0; i < sub.size(); i++) pairs.insert({sub[i], i + 1 < sub.size() ? sub[i + 1] : ""});
    for (size_t i = 0; i < toks.size();) {
        if (i + 1 < toks.size() && !starts(toks[i + 1], "--")) {
            if (!pairs.count({toks[i], toks[i + 1]})) return false;
            i += 2;
        } else {
            if (std::find(sub.begin(), sub.end(), toks[i]) == sub.end()) return false;
            i++;
        }
    }
    return true;
}
static void plain_value(const string &v) {   // argparse takes a value that starts with a dash only when it cannot be an option
    string u;
    if (!to_utf8(v, u)) decline("an argument that is not UTF-8");
    if (v.size() < 2 || v[0] != '-') return;
    size_t sp = v.find(' ');
    if (!starts(v, "--") || sp == string::npos || v.find('=') < sp) decline("an argument that looks like an option");
}
struct Suggestion { int rc = 0; string bench, args, matches, alternatives, text; };
static Suggestion suggest(const Catalog &cat, const string &intent, const string &resource, const string &args) {
    plain_value(intent), plain_value(resource), plain_value(args);
    Suggestion r;
    std::set<string> res, bad;
    for (size_t i = 0; i <= resource.size();) {
        size_t e = std::min(resource.find(',', i), resource.size());
        string x = strip(string_view(resource).substr(i, e - i));
        if (!x.empty()) res.insert(x);
        i = e + 1;
    }
    for (auto &x : res) if (std::none_of(cat.resources.begin(), cat.resources.end(), [&](auto &k) { return k.first == x; })) bad.insert(x);
    auto join = [](const auto &v, const char *sep) { string s; for (auto &x : v) s += (s.empty() ? "" : sep) + string(x); return s; };
    if (!bad.empty()) {
        vector<string> all;
        for (auto &k : cat.resources) all.push_back(k.first);
        r.rc = 2, r.text = "error=unknown resource " + join(bad, ", ") + " (one of: " + join(all, ", ") + ")\n";
        return r;
    }
    string text = folded(intent);
    std::map<string, long> words;
    for (auto &b : cat.benches) {
        string rx = "\\b";
        for (char c : b.name) { if (!isalnum((unsigned char)c) && c != '-' && c != '_') decline("bench name"); rx += c; }
        Regex x(rx + "\\b");
        long n = 0;
        for (size_t a = 0, e; x.search(text, a, e); a = e) n++;
        words[b.name] = 3 * n;
    }
    for (auto &[rx, names] : SCENES) {
        Regex x("\\b(" + string(rx) + ")\\b");
        std::set<string> hits;
        for (size_t a = 0, e; x.search(text, a, e); a = e) {
            hits.insert(text.substr(a, e - a));
            if (hits.rbegin()->find((char)W) != string::npos || text.substr(a, e - a).find((char)W) != string::npos) decline("a word with a letter outside ASCII");
        }
        for (auto *n : names) words[n] += hits.size();
    }
    if (words["storm"] && words["fog"]) words["storm-fog"] = words["storm"] + words["fog"] + 1;
    vector<const Bench *> rated;
    for (auto &b : cat.benches) if (words[b.name]) rated.push_back(&b);
    auto common = [&](const Bench *b) { std::set<string> s(b->resources.begin(), b->resources.end()); long n = 0; for (auto &x : res) n += s.count(x); return n; };
    std::stable_sort(rated.begin(), rated.end(), [&](auto *a, auto *b) {
        long x = words[a->name], y = words[b->name];
        if (x != y) return x > y;
        x = common(a), y = common(b);
        return x != y ? x > y : a->resources.size() < b->resources.size();
    });
    if (rated.empty()) {
        vector<string> alt;
        for (auto &b : cat.benches) if (!res.empty() && common(&b) == (long)res.size()) alt.push_back(b.name);
        r.bench = "none", r.alternatives = join(alt, ", ");
        r.text = "bench=none\nalternatives=" + r.alternatives + "\n";
        return r;
    }
    const Bench &b = *rated[0];
    vector<string> alt;
    for (size_t i = 1; i < std::min<size_t>(4, rated.size()); i++) alt.push_back(rated[i]->name);
    r.bench = b.name, r.args = b.args, r.alternatives = join(alt, ", ");
    r.text = "bench=" + b.name + "\nargs=" + b.args + "\ntests=" + join(b.resources, ",") + "\nwhat=" + b.what + "\nalternatives=" + r.alternatives + "\n";
    if (!args.empty()) r.matches = tokens_cover(b.args, args) ? "yes" : "no", r.text += "matches_suggestion=" + r.matches + "\n";
    return r;
}

// --- the commands ------------------------------------------------------------------------------------------------------------------------------------

static void workers_lines() {
    for (auto &m : conf.names) {
        if (!worker_alive(m)) continue;
        out += "worker " + m + ": running (pid " + cat(Q + "/worker-" + m + ".pid").value_or("") + ")";
        if (is_file(Q + "/stop")) out += ", stopping after the current job";
        if (is_file(Q + "/pause-" + m)) out += ", PAUSED: " + cat(Q + "/pause-" + m).value_or("");
        out += "\n";
    }
    out += monitor_alive() ? "monitor: running (pid " + cat(Q + "/monitor.pid").value_or("") + ")\n" : "monitor: not running (harness/queue.sh start)\n";
}

static void list_cmd() {
    vector<string> names = list_dir(Q + "/jobs", true), rows(names.size());
    auto row = [](string id, string st, string m, string kind, string est, string label, string at, const string &note) {
        return pad(id, 5) + " " + pad(st, 9) + " " + pad(m, 8) + " " + pad(kind, 9) + " " + est + " " + pad(label, 30) + " " + pad(at, 12) + " " + note + "\n";
    };
    out += row("id", "status", "machine", "kind", pad("est", 7), "label", "submitted", "note");
    parallel(names.size(), [&](size_t i) {
        string s;
        auto first = [&](const char *f) -> Opt {
            string t;
            if (!slurp(jobs_fd(), names[i] + "/" + f, t)) return std::nullopt;
            t = pytext(std::move(t));
            while (!t.empty() && t.back() == '\n') t.pop_back();
            return t;
        };
        if (!slurp(jobs_fd(), names[i] + "/job", s)) return;
        Kv f = kv_of(pytext(std::move(s)));
        string st = first("status").value_or("unknown"), note;
        Opt blocked = st == "running" || st == "pending" ? first("blocked") : std::nullopt;
        if (st == "running") {
            Opt over = first("overran");
            note = "since " + cut(first("started").value_or(""), 5, 11) + ", pid " + first("pid").value_or("-") + (over ? ", OVERRUN " + *over + " s" : "");
        } else if (st == "pending") {
            string sid = get(f, "session");
            auto n = raw(Q + "/sessions/" + sid + "/name");
            string name = n ? pytext(*n) : cut(sid, 8);
            if (n) while (!name.empty() && name.back() == '\n') name.pop_back();
            note = name + ": " + cut(get(f, "intent"), 60);
        } else if (st == "done" || st == "failed") {
            note = "exit " + first("exit").value_or("?") + ", " + first("took").value_or("?") + " s";
            if (slurp(jobs_fd(), names[i] + "/result.txt", s)) {
                if (s.find('\r') != string::npos) s = pytext(std::move(s));
                for (size_t k = 0; k != string::npos; k = s.find("\nverdict=", k), k += k != string::npos) {
                    if (s.compare(k, 8, "verdict=")) continue;
                    size_t e = k + 8;
                    while (e < s.size() && ((s[e] >= 'a' && s[e] <= 'z') || s[e] == '_')) e++;
                    note += ", " + s.substr(k + 8, e - k - 8);
                    break;
                }
            }
        }
        if (blocked) note = "blocked: " + *blocked;
        string size = get(f, "size"), id = pytext(names[i]);
        rows[i] = row(id_of(id), st, get(f, "machine"), get(f, "kind"), pad("~" + (size.empty() ? "?" : size) + "s", 6), cut(get(f, "label"), 30), cut(get(f, "submitted"), 11, 5), note);
    });
    for (auto &r : rows) out += r;
    workers_lines();
}

static void machines_cmd() {
    auto row = [](const string &m, const string &st, const string &since, const string &depth, const string &run, const string &w, const string &sids) {
        auto p = [](string s, size_t n) { if (s.size() < n) s.append(n - s.size(), ' '); return s; };
        out += p(m, 8) + " " + p(st, 13) + " " + p(since, 12) + " " + p(depth, 6) + " " + p(run, 8) + " " + p(w, 22) + " " + sids + "\n";
    };
    row("machine", "state", "since", "queued", "running", "worker", "sessions");
    auto active = with_status({"pending", "running"});
    setlocale(LC_COLLATE, "");
    vector<std::pair<string, string>> bound;   // session folder, machine
    for (auto &s : list_dir(Q + "/sessions", false)) if (auto m = session_machine(s)) bound.emplace_back(Q + "/sessions/" + s + "/", *m);
    std::sort(bound.begin(), bound.end(), [](auto &a, auto &b) { return collate_less(a.first, b.first); });
    for (auto &m : conf.names) {
        bool local = conf.local(m);
        string since, running = "-", sids;
        if (!local)
            if (auto s = cat(Q + "/machines/" + m + "/since")) { if (s->find('\n') != string::npos) decline("since"); since = s->size() > 5 ? s->substr(5, 11) : ""; }
        int depth = 0;
        for (auto &j : active) {
            if (jget(j.job, "machine") != m) continue;
            if (j.status == "pending") depth++;
            else if (j.status == "running") running = id_of(j.name);
        }
        size_t base = Q.size() + 10;
        for (auto &[s, b] : bound) if (b == m) sids += (sids.empty() ? "" : ",") + s.substr(base, s.size() - 1 - base).substr(0, 8);
        row(m, local ? "local" : mstate(m), since, std::to_string(depth), running, worker_alive(m) ? "running (pid " + cat(Q + "/worker-" + m + ".pid").value_or("") + ")" : "-", sids.empty() ? "-" : sids);
    }
    string sid = session_id();
    out += "this session: " + sid + " -> " + session_machine(sid).value_or("(unbound, default desktop)") + "\n";
}

static void next_cmd(const string &m) {
    if (!conf.has(m)) decline("machine " + m);
    Rank r;
    string log;
    rank(Q, m, r, log);
    append_line(Q + "/order.log", log);
    if (r.rc) out += "nothing pending on " + m + "\n";
    else out += r.plan;
}

static void session_cmd(const vector<string> &a) {
    string sid = session_id();
    for (size_t i = 0; i < a.size(); i += 2) {   // first all of them, so a mistake is told before anything is written
        if (a[i] != "--name" && a[i] != "--intent" && a[i] != "--progress" && a[i] != "--session") decline("session " + a[i]);
        if (i + 1 >= a.size() || a[i + 1].empty()) decline("session " + a[i] + " without a value");
    }
    for (size_t i = 0; i < a.size(); i += 2)
        if (a[i] == "--session") sid = a[i + 1];
        else session_set(sid, a[i].substr(2), oneline(a[i + 1]));
    out += "session " + sid + "\n";
    for (const char *f : {"name", "machine", "intent", "progress", "progress_at", "first_seen"}) out += fmt("  %-12s ", f) + cat(Q + "/sessions/" + sid + "/" + f).value_or("-") + "\n";
    for (auto &j : with_status({"pending", "running"}))
        if (jget(j.job, "session") == sid) out += "  job " + id_of(j.name) + fmt(" %-8s %-8s ", j.status.c_str(), jget(j.job, "machine").c_str()) + jget(j.job, "label") + "\n";
}

static void status_cmd(const string &key) {
    string d = find_job(key), id = id_of(d.substr(d.rfind('/') + 1));
    auto job = raw(d + "/job");
    if (!job) decline("no job file");
    out += "job " + id + ": " + cat(d + "/status").value_or("unknown") + "\n" + *job;
    for (const char *f : {"blocked", "pid", "started", "exit"}) if (is_file(d + "/" + f)) out += string(f) + "=" + cat(d + "/" + f).value_or("") + "\n";
    out += "result=" + d + "/result.txt\n";
}
static void result_cmd(const string &key) {
    string d = find_job(key);
    if (auto r = raw(d + "/result.txt")) out += *r;
    else out += "job " + id_of(d.substr(d.rfind('/') + 1)) + " is " + cat(d + "/status").value_or("unknown") + "; no result yet\n";
}
static void events_cmd(const string &count) {
    if (!count.empty() && (!digits(count) || count.size() > 9)) decline("events " + count);
    string sid = session_id();
    long n = count.empty() ? 20 : atol(count.c_str());
    if (!n) return;   // tail does not open the file then
    auto t = raw(Q + "/sessions/" + sid + "/events");
    if (!t) { out += "no events for session " + sid + " yet\n"; return; }
    size_t i = t->size();
    if (i && t->back() == '\n') i--;
    while (i > 0 && n > 0) if ((*t)[--i] == '\n' && --n == 0) { i++; break; }
    out += t->substr(i);
}

static int suggest_cmd(const vector<string> &a) {
    string intent, resource, rest;
    for (size_t i = 0; i < a.size();) {
        if (a[i] == "--") { for (size_t k = i + 1; k < a.size(); k++) rest += (k > i + 1 ? " " : "") + a[k]; break; }
        if ((a[i] != "--intent" && a[i] != "--resource") || i + 1 >= a.size()) decline("suggest " + a[i]);
        (a[i] == "--intent" ? intent : resource) = a[i + 1];
        i += 2;
    }
    if (intent.empty()) decline("suggest without an intent");
    auto s = suggest(catalog(), intent, resource, rest);
    append_line(Q + "/order.log", "");
    out += s.text;
    return s.rc;
}

// --- submit: a job that queue.sh would take; every mistake, and the kinds build and workshop, are the script's --------------------------------------------------

static string job_sig(const string &kind, const vector<string> &argv) {
    string sig;
    if (kind == "build") decline("the signature of a build");
    if (kind == "run" || kind == "cmd" || kind == "media" || kind == "mp")
        for (size_t i = 0; i < argv.size(); i++) {
            static const std::set<string> skip = {"--label", "--prop", "--option", "--env", "--vmarg", "--out"};
            if (skip.count(argv[i])) i++;
            else sig += argv[i] + " ";
        }
    return md5(kind + "|" + sig).substr(0, 12);
}
static string default_size(const string &kind, const vector<string> &argv) {
    if (kind == "mp") return "240";
    if (kind == "cmd") return "60";
    if (kind == "media") return "120";
    string route, quit, mode, preset, secs;
    for (size_t i = 0; i < argv.size(); i++) {
        string *to = argv[i] == "--route-seconds" ? &route : argv[i] == "--quit-after" ? &quit : argv[i] == "--mode" ? &mode : argv[i] == "--preset" ? &preset : nullptr;
        if (to) *to = i + 1 < argv.size() ? argv[i + 1] : "";
    }
    secs = !route.empty() ? route : !quit.empty() ? quit : !preset.empty() ? "45" : mode == "drive" ? "90" : mode == "bench" ? "100" : "60";
    if (!digits(secs) || secs.size() > 9 || (secs[0] == '0' && secs.size() > 1)) decline("seconds '" + secs + "'");
    return std::to_string(40 + atol(secs.c_str()));
}
static Opt history_size(const string &sig) {   // the median duration of the finished jobs with this signature
    vector<string> names = list_dir(Q + "/jobs", true);
    vector<Opt> took(names.size());
    std::atomic<bool> odd{false};
    const string line = "sig=" + sig;
    parallel(names.size(), [&](size_t i) {
        string j, s;
        if (!slurp(jobs_fd(), names[i] + "/job", j)) return;
        bool same = false, has = false;
        for (size_t k = 0; k != string::npos && k < j.size(); k = j.find("\nsig=", k), k += k != string::npos) {
            if (j.compare(k, 4, "sig=")) continue;
            has = true;
            if (!j.compare(k, line.size(), line) && (k + line.size() == j.size() || j[k + line.size()] == '\n')) same = true;
        }
        if (!has) {   // a record from before the sig field
            if (!slurp(jobs_fd(), names[i] + "/argv", s)) s.clear();
            vector<string> av;
            for (size_t k = 0; k < s.size();) { size_t e = std::min(s.find('\0', k), s.size()); av.push_back(s.substr(k, e - k)); k = e + 1; }
            string kind = jget(j, "kind");
            if (kind == "build") return;   // its signature never equals one of ours: another kind in front
            same = job_sig(kind, av) == sig;
        }
        if (!same || !slurp(jobs_fd(), names[i] + "/status", s) || subst(s) != "done") return;
        if (!slurp(jobs_fd(), names[i] + "/ran", s) && !slurp(jobs_fd(), names[i] + "/took", s)) return;
        s = subst(s);
        if (s.empty()) return;
        if (!digits(s) || s.size() > 9) odd = true; else took[i] = s;
    });
    if (odd) decline("a duration that is not a number");
    vector<long> v;
    for (auto &t : took) if (t) v.push_back(atol(t->c_str()));
    if (v.empty()) return std::nullopt;
    std::sort(v.begin(), v.end());
    size_t n = v.size();
    return std::to_string(n % 2 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2);
}

static string absolute(const string &p) {   // $(cd p && pwd): without . and .., links kept
    if (*env("CDPATH")) decline("CDPATH");
    string s = p;
    if (s[0] != '/') {
        struct stat a, b;
        const char *pwd = env("PWD");
        char buf[PATH_MAX];
        if (*pwd != '/' || stat(pwd, &a) || stat(".", &b) || a.st_ino != b.st_ino || a.st_dev != b.st_dev) pwd = getcwd(buf, sizeof buf);
        if (!pwd) decline("no working folder");
        s = string(pwd) + "/" + s;
    }
    vector<string> parts;
    for (size_t i = 0; i < s.size();) {
        size_t e = std::min(s.find('/', i), s.size());
        string x = s.substr(i, e - i);
        if (x == "..") { if (!parts.empty()) parts.pop_back(); } else if (!x.empty() && x != ".") parts.push_back(x);
        i = e + 1;
    }
    string r;
    for (auto &x : parts) r += "/" + x;
    if (!is_dir(r)) decline("the checkout's path");
    return r;
}

static string next_id() {
    int fd = open((Q + "/id.lock").c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0666);
    if (fd < 0 || flock(fd, LOCK_EX)) decline("id.lock");
    string n = cat(Q + "/next-id").value_or("1");
    if (!digits(n) || n.size() > 9 || n[0] == '0') { close(fd); decline("next-id '" + n + "'"); }
    write_atomic(Q + "/next-id", std::to_string(atol(n.c_str()) + 1) + "\n");
    close(fd);
    return fmt("%04ld", atol(n.c_str()));
}

static vector<string> tail_args;   // the end of a submit that is the script's: start a worker, wait

static bool known_run_args(const string &path, const vector<string> &argv) {   // check_run_args of queue.sh; it words the refusal
    std::map<string, bool> known;   // option -> takes a value
    auto t = raw(path);
    if (!t) return false;
    bool on = false;
    for (size_t i = 0; i < t->size();) {
        size_t e = std::min(t->find('\n', i), t->size());
        const string l = t->substr(i, e - i);
        i = e + 1;
        if (starts(l, "while [[ $# -gt 0")) { on = true; continue; }
        if (!on) continue;
        if (starts(l, "done")) { on = false; continue; }
        size_t b = l.find_first_not_of(' '), c = l.find(')');
        if (!b || b == string::npos || c == string::npos || l.compare(b, 2, "--")) continue;
        const string k = l.substr(b, c - b);
        if (k.size() < 3 || k.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789-") != string::npos ) continue;
        if (l.find("shift 2", c + 1) != string::npos) known[k] = true;
        else if (l.find("shift ;;", c + 1) != string::npos) known[k] = false;
        else return true;   // written over several lines: that script decides
    }
    for (size_t i = 0; i < argv.size(); i++) {
        auto k = known.find(argv[i]);
        if (k == known.end() || (k->second && ++i >= argv.size())) return false;
    }
    return true;
}

static void submit(const vector<string> &a) {
    const string kind = a.empty() ? "" : a[0];
    if (kind != "run" && kind != "mp" && kind != "cmd" && kind != "media") decline("submit " + kind);
    std::map<string, string> o = {{"--install", "keep"}, {"--name", env("PZQ_SESSION_NAME")}};
    static const std::set<string> valued = {"--name", "--intent", "--progress", "--machine", "--install", "--goal", "--parity-against", "--cap", "--size", "--notes", "--label", "--resource", "--bench"};
    vector<string> against, outs, argv;
    bool rebind = false, wait = false, start = true;
    for (size_t i = 1; i < a.size(); i++) {
        const string &k = a[i];
        if (k == "--") { argv.assign(a.begin() + i + 1, a.end()); break; }
        if (k == "--rebind") rebind = true;
        else if (k == "--wait") wait = true;
        else if (k == "--no-start") start = false;
        else if (i + 1 >= a.size()) decline("submit " + k);
        else if (k == "--against") against.push_back(a[++i]);
        else if (k == "--out") outs.push_back(a[++i]);
        else if (valued.count(k)) { o[k] = a[++i]; if (k == "--size" && (!digits(o[k]) || o[k][0] == '0' || o[k].size() > 9)) decline("--size"); }
        else decline("submit " + k);
    }
    const string sid = session_id(), bound = session_machine(sid).value_or("");
    string machine = o["--machine"], install = o["--install"], label = o["--label"], intent = o["--intent"], bench = o["--bench"], resource = o["--resource"];
    if ((o["--name"].empty() && !is_file(Q + "/sessions/" + sid + "/name")) || intent.empty() || o["--progress"].empty()) decline("the session's context");
    bool bind = false;
    if (kind != "run") {
        if (!machine.empty() && machine != "desktop") decline("the machine of " + kind);
        machine = "desktop";
    } else {
        if (machine.empty()) machine = bound.empty() ? "desktop" : bound;
        else if (!bound.empty() && bound != machine && !rebind) decline("the session is bound elsewhere");
        if (!conf.has(machine)) decline("machine " + machine);
        bind = bound != machine;
    }
    auto joined = [](const vector<string> &v) { string s; for (size_t i = 0; i < v.size(); i++) s += (i ? " " : "") + v[i]; return s; };
    std::optional<Suggestion> sugg;
    if (kind == "run") {
        Catalog c = catalog();
        if (resource.empty() || resource.find_first_of("\n\\") != string::npos) decline("resource");
        for (size_t i = 0; i <= resource.size();) {
            size_t e = std::min(resource.find(',', i), resource.size());
            string_view r = string_view(resource).substr(i, e - i);
            while (!r.empty() && strchr(" \t", r.front())) r.remove_prefix(1);
            while (!r.empty() && strchr(" \t", r.back())) r.remove_suffix(1);
            if (!r.empty() && std::none_of(c.resources.begin(), c.resources.end(), [&](auto &k) { return k.first == r; })) decline("an unknown resource");
            i = e + 1;
        }
        if (!bench.empty()) {
            if (bench == "auto") {
                sugg = suggest(c, intent, resource, "");
                if (sugg->rc || sugg->bench == "none") decline("no bench");
                bench = sugg->bench;
                out += "bench " + bench + " for: " + intent + "\n";
            }
            auto b = std::find_if(c.benches.begin(), c.benches.end(), [&](auto &x) { return x.name == bench; });
            if (b == c.benches.end()) decline("bench " + bench);
            vector<string> all;
            for (auto w : words_of(b->args)) all.emplace_back(w);
            all.insert(all.end(), argv.begin(), argv.end());
            argv = std::move(all);
        } else {
            if (argv.empty()) decline("run without arguments");
            sugg = suggest(c, intent, resource, joined(argv));
            if (sugg->rc) sugg.reset();
        }
        for (size_t i = 0; i < argv.size(); i++) if (argv[i] == "--label") label = i + 1 < argv.size() ? argv[i + 1] : "";
        if (label.empty()) decline("run without a label");
        bool has = std::any_of(argv.begin(), argv.end(), [](auto &x) { return ("\n" + x + "\n").find("\n--launcher\n") != string::npos; });
        if (conf.get(machine, "os", "linux") != "mac" && !has) {
            argv.insert(argv.end(), {"--launcher", "direct"});
            out += "no --launcher given: the run goes without Steam (--launcher direct)\n";
        }
        if (!is_exec(repo + "/harness/run.sh")) decline("no run.sh");
        if (!known_run_args(repo + (conf.get(machine, "os", "linux") == "mac" ? "/harness/run-mac.sh" : "/harness/run.sh"), argv)) decline("run arguments");
        if (install == "opt" && !is_file(repo + "/build/classes/pzopt/build-info.properties")) decline("no build");
    } else if (kind == "mp") {
        label = argv.empty() ? "" : argv[0];
        if (label.empty() || !is_exec(repo + "/harness/mp/run.sh")) decline("mp");
    } else {
        if (label.empty() || argv.empty() || (kind == "media" && install != "keep")) decline(kind);
        if (kind == "media" && outs.empty())
            for (auto &x : argv) {
                size_t k = x.rfind('.');
                static const std::set<string> ext = {"mp4", "mkv", "webm", "mov", "gif", "jpg", "jpeg", "png", "svg"};
                if (k != string::npos && ext.count(x.substr(k + 1))) outs.push_back(x);
            }
    }
    if (install != "opt" && install != "stock" && install != "keep" && !is_exec(install + "/scripts/pzopt.sh")) decline("--install");
    bool local = conf.local(machine);
    if (!local && install != "opt" && install != "keep") decline("--install");
    if (bind) out += "session " + sid + " bound to " + machine + "\n";
    label = clean(label);
    const string cwd = absolute(repo), sig = job_sig(kind, argv);
    string size = o["--size"], from = "arg";
    if (size.empty()) {
        auto h = history_size(sig);
        size = h ? *h : default_size(kind, argv), from = h ? "history" : "default";
    }
    if (!*env("PZQ_SESSION") && !getenv("USER")) decline("no USER");
    bool worker = !start || worker_alive(machine), monitor = !start || local || monitor_alive();

    // from here on it is written, nothing declines any more but a full disk
    if (!o["--name"].empty()) session_set(sid, "name", oneline(o["--name"]));
    session_set(sid, "intent", oneline(intent));
    session_set(sid, "progress", oneline(o["--progress"]));
    if (bind) write_atomic(Q + "/sessions/" + sid + "/machine", machine + "\n");
    const string id = next_id(), dir = Q + "/jobs/" + id + "-" + label;
    mkdirs(dir);
    string args;
    for (auto &x : argv) args += x + '\0';
    write_atomic(dir + "/argv", args);
    string job = "id=" + id + "\nkind=" + kind + "\nlabel=" + label + "\nmachine=" + machine + "\nsession=" + sid + "\nsession_name=" + session_name(sid) + "\nintent=" + oneline(intent) +
                 "\nprogress=" + oneline(o["--progress"]) + "\ncwd=" + cwd + "\nsubmitter=" + (*env("PZQ_SESSION") ? string(env("PZQ_SESSION")) : string(env("USER")) + " pid " + std::to_string(getppid())) +
                 "\nsubmitted=" + stamp(now_s()) + "\ninstall=" + install + "\nnotes=" + oneline(o["--notes"]) + "\ngoal=" + oneline(o["--goal"]) + "\nagainst=" + joined(against) +
                 "\nparity_against=" + o["--parity-against"] + "\ncap=" + o["--cap"] + "\nouts=" + joined(outs) + "\nargs=" + oneline(joined(argv)) + "\nresource=" + resource + "\nbench=" + bench + "\n";
    if (sugg) job += "suggested=" + sugg->bench + " matches=" + sugg->matches + "\n";
    write_atomic(dir + "/job", job + "sig=" + sig + "\nsize=" + size + "\nsize_from=" + from + "\n");
    write_atomic(dir + "/status", "pending\n");
    out += "job " + id + " queued on " + machine + ": " + kind + " " + label + " (session " + session_name(sid) + ", ~" + size + " s estimate from " + from + "; --size <secs> corrects it)\n";
    if (kind == "run" && bench.empty() && sugg && sugg->bench != "none" && sugg->matches != "yes")
        out += "  bench:  '" + sugg->bench + "' is the standard bench for this intent; your arguments differ from it (--bench " + sugg->bench +
               "; cancel and resubmit if that is what you meant)\n          " + sugg->bench + " = " + sugg->args + "\n";
    out += "  dir:    " + dir + "\n  status: " + dir + "/status\n  result: " + dir + "/result.txt\n  events: " + Q + "/sessions/" + sid +
           "/events   (harness/queue.sh watch --exit-on any: job ended, overrun, disconnect)\n";
    vector<string> tail = {"submit-tail", dir, machine, start ? "1" : "0", wait ? "1" : "0"};
    try {
        Rank r;
        string log;
        rank(Q, machine, r, log);
        append_line(Q + "/order.log", log);
        if (r.rc) out += "  order:  decided when the worker is free (no plan now: " + Q + "/order.log)\n";
        else {
            string lines = rank_lines(r), want = dir + "\t", pos;
            size_t at = lines.find(want), n = r.order.size();
            long eta = 0;
            if (at != string::npos) {
                size_t k = std::count(lines.begin(), lines.begin() + at, '\n');
                pos = std::to_string(k + 1), eta = r.etas[k];
            }
            out += "  order:  #" + pos + fmt(" of %zu pending on ", n) + machine + fmt(", starts in ~%ld min by the estimates (decided again at every pick; harness/queue.sh next ", (eta + 59) / 60) + machine + ")\n";
        }
    } catch (Decline &) {   // the job is queued; order.py works out its place
        tail_args = tail;
        return;
    }
    if (!local && mstate(machine) == "disconnected") {
        write_all(1, out), out.clear();
        write_all(2, "  note:   " + machine + " is disconnected (since " + cat(Q + "/machines/" + machine + "/since").value_or("") + "); the job waits for it\n");
    }
    if (!worker || !monitor || wait) tail_args = tail, tail_args.push_back("ordered");
}

// ----------------------------------------------------------------------------------------------------------------------------------------------------

static bool current() {   // the files this was built from are the ones on disk ("<size> <seconds>.<nanoseconds>" of each, in this order)
    string seen;
    for (const char *f : {"/harness/queue/pzq.cpp", "/harness/queue/order.py", "/harness/queue/list.py", "/harness/queue.sh", "/harness/queue/native.sh"}) {
        struct stat s;
        if (stat((repo + f).c_str(), &s)) return false;
        seen += fmt("%ld %ld.%09ld;", (long)s.st_size, (long)s.st_mtim.tv_sec, (long)s.st_mtim.tv_nsec);
    }
    return seen == PZQ_DEPS;
}

static int back_to_script(const char *mode, vector<string> args) {   // `bash queue.sh ...` in this process
    setenv("PZQ_NATIVE", mode, 1);
    args.insert(args.begin(), {"bash", script});
    vector<char *> v;
    for (auto &x : args) v.push_back(x.data());
    v.push_back(nullptr);
    execvp("bash", v.data());
    perror("queue: bash");
    return 127;
}

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    script = argv[1];
    const string cmd = argv[2];
    vector<string> a(argv + 3, argv + argc);
    size_t k = script.rfind('/');
    repo = (k == string::npos ? "." : script.substr(0, k)) + "/..";
    const bool only = !strcmp(env("PZQ_NATIVE"), "only");   // the parity test: say so instead of going back
    if (cmd == "chars") {   // the parity test compares these classes with Python's
        for (uint32_t c = 0; c < 0x110000; c++) if (int x = char_class(c); x >= 0 && (c < 0xD800 || c > 0xDFFF)) printf("%x %d\n", c, x == W);
        return 0;
    }
    int rc = 0;
    const char *mode = "off";
    try {
        if (!current()) { mode = "stale"; decline("built from other files"); }
        if (cmd == "current") return 0;
        if (cmd == "rank") {   // the worker's; the queue folder and the machine come as arguments
            string q, m, log;
            for (size_t i = 0; i + 1 < a.size(); i += 2) (a[i] == "--q" ? q : m) = a[i + 1];
            if (q.empty() || m.empty()) decline("rank");
            Rank r;
            rank(q, m, r, log);
            write_all(2, log);
            write_all(1, rank_lines(r));
            return r.rc;
        }
        Q = env("PZQ_DIR");
        if (Q.empty()) { if (!*env("HOME")) decline("no HOME"); Q = string(env("HOME")) + "/.local/state/pzopt-queue"; }
        conf_path = *env("PZQ_MACHINES") ? env("PZQ_MACHINES") : repo + "/harness/queue/machines.conf";
        for (const char *d : {"/jobs", "/machines", "/sessions"}) mkdirs(Q + d);
        conf.load();
        const string arg = a.empty() ? "" : a[0];
        if (cmd == "list" || cmd == "ls") list_cmd();
        else if (cmd == "machines") machines_cmd();
        else if (cmd == "next") next_cmd(arg.empty() ? "desktop" : arg);
        else if (cmd == "session") session_cmd(a);
        else if (cmd == "status" && !arg.empty()) status_cmd(arg);
        else if (cmd == "result" && !arg.empty()) result_cmd(arg);
        else if (cmd == "events") events_cmd(arg);
        else if (cmd == "resources") { for (auto &[n, w] : catalog().resources) out += pad(n, 14) + " " + w + "\n"; append_line(Q + "/order.log", ""); }
        else if (cmd == "suggest") rc = suggest_cmd(a);
        else if (cmd == "submit") submit(a);
        else decline(cmd);
    } catch (Decline &d) {
        if (only) { write_all(2, "pzq: declined: " + d.why + "\n"); return 97; }
        if (cmd == "rank" || cmd == "current") return 97;
        a.insert(a.begin(), cmd);
        return back_to_script(mode, a);
    }
    write_all(1, out);
    if (!tail_args.empty()) return back_to_script("off", tail_args);
    return rc;
}
