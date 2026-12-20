// scripts/override-methods.py in C++ (read its header for what the output is for): the edited methods of the overridden
// game classes and the boolean pzopt.Config keys each one reads. Same output file, byte for byte; the Python script starts
// this program when it can be built, tests/native/parity.py compares both.
//
//   pzmethods ROOT OUT_DIR MAX_CLASS_KEYS skip-key,... skip-class,... control-word,... [-v]
#include <algorithm>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <map>
#include <set>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace fs = std::filesystem;
using std::string;
using std::vector;
using sv = std::string_view;
using Keys = std::set<string>;
using Fields = std::map<string, string, std::less<>>;
using Via = std::map<string, Keys, std::less<>>;

static string slurp(const fs::path &p) {
    std::ifstream f(p, std::ios::binary);
    if (!f) throw std::runtime_error("cannot read " + p.string());
    string s(std::istreambuf_iterator<char>(f), {});
    string o;  // universal newlines, as read_text()
    o.reserve(s.size());
    for (size_t i = 0; i < s.size(); i++) {
        if (s[i] != '\r') o += s[i];
        else { o += '\n'; if (i + 1 < s.size() && s[i + 1] == '\n') i++; }
    }
    return o;
}

static bool upper(char c) { return c >= 'A' && c <= 'Z'; }
static bool word(char c) { return c == '_' || (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || upper(c) || (unsigned char) c >= 0x80; }
static bool space(char c) { return c == ' ' || (c >= 9 && c <= 13) || (c >= 0x1c && c <= 0x1f); }

static bool constantName(sv w) {  // [A-Z][A-Z0-9_]*
    if (w.empty() || !upper(w[0])) return false;
    return std::all_of(w.begin(), w.end(), [](char c) { return upper(c) || (c >= '0' && c <= '9') || c == '_'; });
}

struct Scan {  // a cursor for hand-written matches
    sv s;
    size_t p = 0;
    bool end() const { return p >= s.size(); }
    size_t spaces() { size_t a = p; while (p < s.size() && space(s[p])) p++; return p - a; }
    sv name() { size_t a = p; while (p < s.size() && word(s[p])) p++; return s.substr(a, p - a); }
    bool lit(sv t) { if (s.substr(p, t.size()) != t) return false; p += t.size(); return true; }
};

// the source with comments, strings and chars blanked: same length, line breaks kept
static string strip(const string &t) {
    string o = t;
    size_t n = t.size(), i = 0;
    auto blank = [&](size_t a, size_t b) { for (; a < b; a++) if (o[a] != '\n') o[a] = ' '; };
    while (i < n) {
        char c = t[i];
        size_t j;
        if (c == '/' && t.compare(i, 2, "//") == 0) {
            j = std::min(n, t.find('\n', i));
            blank(i, j);
        } else if (c == '/' && t.compare(i, 2, "/*") == 0) {
            j = t.find("*/", i + 2);
            j = j == string::npos ? n : j + 2;
            blank(i, j);
        } else if (c == '"' && t.compare(i, 3, "\"\"\"") == 0) {
            j = t.find("\"\"\"", i + 3);
            j = j == string::npos ? n : j + 3;
            blank(i, j);
        } else if (c == '"' || c == '\'') {
            j = i + 1;
            while (j < n && t[j] != c) j += t[j] == '\\' ? 2 : 1;
            j = std::min(n, j + 1);
            for (size_t k = i; k < j; k++) o[k] = ' ';
            if (j - i >= 2) o[i] = o[j - 1] = c;
        } else {
            i++;
            continue;
        }
        i = j;
    }
    return o;
}

// NAME\s*=\s*bool\(\s*"(key)"  from the cursor on
static bool boolCall(Scan c, string &field, string &key) {
    sv f = c.name();
    if (!constantName(f)) return false;
    c.spaces();
    if (!c.lit("=")) return false;
    c.spaces();
    if (!c.lit("bool(")) return false;
    c.spaces();
    if (!c.lit("\"")) return false;
    sv k = c.name();
    if (k.empty() || !c.lit("\"")) return false;
    field = f;
    key = k;
    return true;
}

static Fields configFields(const string &text, const Keys &skip) {
    Fields out;
    string f, k;
    auto take = [&] { if (!skip.count(k) && k.compare(0, 3, "dev") != 0) out[f] = k; };
    for (size_t i = text.find("static"); i != string::npos; i = text.find("static", i + 1)) {  // a declaration
        Scan c{text, i + 6};
        if (!c.spaces()) continue;
        while (true) {
            Scan m = c;
            if (!(m.lit("final") || m.lit("volatile")) || !m.spaces()) break;
            c = m;
        }
        if (c.lit("boolean") && c.spaces() && boolCall(c, f, k)) take();
    }
    for (size_t i = 0; i < text.size();) {  // an assignment at the start of a line (the live keys)
        Scan c{text, i};
        c.spaces();
        if (boolCall(c, f, k)) take();
        i = text.find('\n', i);
        if (i == string::npos) break;
        i++;
    }
    return out;
}

// calls `each(word)` for every identifier in s
template <class F> static void words(sv s, F each) {
    Scan c{s};
    while (!c.end()) { if (word(s[c.p])) each(c.name()); else c.p++; }
}

// Config's own static methods that read one to four keys
static Via configMethods(const string &text, const Fields &ref) {
    string src = strip(text);
    Via via;
    for (size_t i = src.find("static"); i != string::npos; i = src.find("static", i)) {
        Scan c{src, i + 6};
        i++;
        if (!c.spaces()) continue;
        size_t a = c.p;  // the type: [\w<>\[\]]+ between white space
        while (!c.end() && (word(src[c.p]) || strchr("<>[]", src[c.p]))) c.p++;
        if (c.p == a || !c.spaces()) continue;
        sv name = c.name();
        if (name.empty()) continue;
        c.spaces();
        if (!c.lit("(")) continue;
        c.p = std::min(src.size(), src.find(')', c.p));
        if (!c.lit(")")) continue;
        c.spaces();
        if (c.lit("throws")) c.p = std::min(src.size(), src.find('{', c.p));
        if (!c.lit("{")) continue;
        size_t from = c.p, e = from;
        for (int depth = 1; depth && e < src.size(); e++) depth += src[e] == '{' ? 1 : src[e] == '}' ? -1 : 0;
        Keys keys;
        words(sv(src).substr(from, e - from), [&](sv w) { if (constantName(w)) if (auto it = ref.find(w); it != ref.end()) keys.insert(it->second); });
        if (!keys.empty() && keys.size() <= 4) via[string(name)] = keys;
        i = from;
    }
    return via;
}

// calls `each(name, rest)` for every `prefix.name` with a word boundary before it
template <class F> static void dotted(sv code, sv prefix, F each) {
    for (size_t i = code.find(prefix); i != sv::npos; i = code.find(prefix, i + 1)) {
        if (i && word(code[i - 1])) continue;
        Scan c{code, i + prefix.size()};
        if (!c.lit(".")) continue;
        sv n = c.name();
        if (!n.empty()) each(n, c);
    }
}

static void reads(sv code, const Fields &ref, const Via &cfg, Keys &keys) {
    dotted(code, "Config", [&](sv n, Scan c) {
        if (constantName(n)) if (auto it = ref.find(n); it != ref.end()) keys.insert(it->second);
        c.spaces();
        if (c.lit("(")) if (auto it = cfg.find(n); it != cfg.end()) keys.insert(it->second.begin(), it->second.end());
    });
}

struct Body { string cls, name; sv raw; };

// `class X` / interface / enum / record in a header; empty when there is none
static string typeName(sv h) {
    Scan c{h};
    while (!c.end()) {
        if (!word(h[c.p])) { c.p++; continue; }
        sv w = c.name();
        if (w != "class" && w != "interface" && w != "enum" && w != "record") continue;
        Scan m = c;
        if (!m.spaces()) continue;
        sv n = m.name();
        if (!n.empty()) return string(n);
    }
    return "";
}

// the name before the parameter list when the header ends in `name(...) [throws A, B]`
static string methodName(sv h) {
    size_t close = h.rfind(')');
    if (close == sv::npos) return "";
    Scan t{h, close + 1};
    t.spaces();
    if (t.lit("throws")) {
        if (!t.spaces()) return "";
        while (!t.end() && (word(h[t.p]) || space(h[t.p]) || strchr(".,<>", h[t.p]))) t.p++;
    }
    if (!t.end()) return "";
    Scan c{h};
    while (c.p < close) {
        if (!word(h[c.p])) { c.p++; continue; }
        sv n = c.name();
        Scan m = c;
        m.spaces();
        if (m.p < close && h[m.p] == '(') return string(n);
    }
    return "";
}

static bool hasNew(sv h) {
    for (size_t i = h.find("new"); i != sv::npos; i = h.find("new", i + 1))
        if ((!i || !word(h[i - 1])) && i + 3 < h.size() && space(h[i + 3])) return true;
    return false;
}

static vector<Body> methods(const string &raw, const Keys &control) {
    string code = strip(raw), prefix;
    for (size_t i = 0; i < code.size();) {  // ^\s*package\s+([\w.]+)\s*;
        Scan c{code, i};
        c.spaces();
        if (c.lit("package") && c.spaces()) {
            size_t a = c.p;
            while (!c.end() && (word(code[c.p]) || code[c.p] == '.')) c.p++;
            size_t b = c.p;
            c.spaces();
            if (b > a && c.lit(";")) {
                prefix = code.substr(a, b - a) + "/";
                std::replace(prefix.begin(), prefix.end(), '.', '/');
                break;
            }
        }
        i = code.find('\n', i);
        if (i == string::npos) break;
        i++;
    }
    struct Block { char kind; string name; size_t start; };  // c class, m method, o other
    vector<Block> stack;
    vector<Body> out;
    size_t last = 0;
    for (size_t i = 0; i < code.size(); i++) {
        char c = code[i];
        if (c == '{') {
            sv h = sv(code).substr(last, i - last);
            char enclosing = 0;
            for (size_t k = stack.size(); k-- && !enclosing;) if (stack[k].kind != 'o') enclosing = stack[k].kind;
            string cm = typeName(h), mm = methodName(h);
            if (!cm.empty() && (mm.empty() || !enclosing)) stack.push_back({'c', cm, 0});
            else if (!mm.empty() && enclosing == 'c' && !control.count(mm) && !hasNew(h) && h.substr(0, h.find('(')).find('=') == sv::npos)
                stack.push_back({'m', mm, i});
            else stack.push_back({'o', "", 0});
            last = i + 1;
        } else if (c == '}') {
            if (!stack.empty()) {
                Block top = stack.back();
                stack.pop_back();
                if (top.kind == 'm') {
                    string cls;
                    bool nested = false;
                    for (auto &b : stack) {
                        if (b.kind == 'c') cls += (cls.empty() ? "" : "$") + b.name;
                        nested |= b.kind == 'm';
                    }
                    if (!cls.empty() && !nested) out.push_back({prefix + cls, top.name, sv(raw).substr(top.start, i + 1 - top.start)});
                }
            }
            last = i + 1;
        } else if (c == ';') last = i + 1;
    }
    return out;
}

static Keys split(const char *s) {
    Keys k;
    for (const char *e; *s; s = *e ? e + 1 : e) { e = strchr(s, ','); if (!e) e = s + strlen(s); k.insert(string(s, e)); }
    return k;
}

int main(int argc, char **argv) {
    if (argc < 7) { fprintf(stderr, "usage: pzmethods ROOT OUT_DIR MAX_CLASS_KEYS skip-keys skip-classes control-words [-v]\n"); return 2; }
    try {
        fs::path root = argv[1], outDir = argv[2], pzopt = root / "src/pzopt/pzopt";
        size_t maxKeys = atoi(argv[3]);
        Keys skipKeys = split(argv[4]), skipClasses = split(argv[5]), control = split(argv[6]);
        string config = slurp(pzopt / "Config.java");
        Fields fields = configFields(config, skipKeys);
        Via cfg = configMethods(config, fields), via;
        for (auto &e : fs::directory_iterator(pzopt)) {
            string stem = e.path().stem();
            if (e.path().extension() != ".java" || stem == "Config" || skipClasses.count(stem)) continue;
            Keys k;
            reads(strip(slurp(e.path())), fields, cfg, k);
            if (!k.empty() && k.size() <= maxKeys) via[stem] = k;
        }
        std::map<string, Keys> result;
        for (auto &e : fs::recursive_directory_iterator(root / "src/overrides")) {
            if (e.path().extension() != ".java") continue;
            string raw = slurp(e.path());
            for (auto &m : methods(raw, control)) {
                if (m.raw.find("// pzopt") == sv::npos) continue;
                string code = strip(string(m.raw));
                Keys &keys = result[m.cls + "#" + m.name];
                reads(code, fields, cfg, keys);
                dotted(code, "pzopt", [&](sv n, Scan) {
                    if (upper(n[0])) if (auto it = via.find(n); it != via.end()) keys.insert(it->second.begin(), it->second.end());
                });
            }
        }
        auto join = [](const Keys &k, const char *by) { string s; for (auto &x : k) s += (s.empty() ? "" : by) + x; return s; };
        string text = "# generated by scripts/override-methods.py: edited override methods -> the boolean keys they read (pzopt.ModCompat)\n";
        int switched = 0;
        for (auto &[m, k] : result) { text += m + "=" + join(k, ",") + "\n"; switched += !k.empty(); }
        fs::create_directories(outDir);
        fs::path file = outDir / "override-methods.properties";
        std::ofstream f(file, std::ios::binary);
        f << text;
        f.close();
        if (!f) throw std::runtime_error("cannot write " + file.string());
        printf("override-methods: %zu edited methods, %d with switches -> %s\n", result.size(), switched, file.c_str());
        if (argc > 7 && !strcmp(argv[7], "-v"))
            for (auto &[m, k] : result) printf("  %s: %s\n", m.c_str(), join(k, " ").c_str());
        return 0;
    } catch (const std::exception &e) {
        fprintf(stderr, "pzmethods: %s\n", e.what());
        return 3;
    }
}
