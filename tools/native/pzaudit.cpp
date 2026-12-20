// The bytecode-parity audit of scripts/bytecode-audit.py (read its header for what is compared and why), reading the class
// files itself instead of javap's text. The fingerprint, method keys, messages and exit codes are the Python script's, down to
// javap's spelling of constants and signatures: the allow file names methods by those keys. scripts/bytecode-audit.py
// starts this program when it can be built; `PZOPT_NO_NATIVE=1` runs the javap path, tests/native/parity.py compares both.
//
//   pzaudit --classes DIR --stock DIR --src DIR --allow FILE [-v] [class ...]
//   pzaudit --dump DIR [class ...]      every method's fingerprint, for the comparison with the Python parser
#include <algorithm>
#include <atomic>
#include <charconv>
#include <climits>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <map>
#include <optional>
#include <set>
#include <stdexcept>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace fs = std::filesystem;
using std::string;
using std::vector;
using u8 = uint8_t;
using u16 = uint16_t;
using u32 = uint32_t;

using Tokens = std::map<string, int>;

struct Method {
    Tokens tokens;
    std::set<int> lines;
};

struct Methods {  // insertion order kept; a key seen again (a bridge method) replaces the method, not its place
    vector<string> order;
    std::unordered_map<string, Method> by;
    void put(const string &k, Method m) {
        if (!by.count(k)) order.push_back(k);
        by[k] = std::move(m);
    }
    const Method *get(const string &k) const { auto it = by.find(k); return it == by.end() ? nullptr : &it->second; }
};

// ---- text as javap writes it and the script reads it

static void utf8(string &s, u32 c) {
    if (c < 0x80) s += (char) c;
    else if (c < 0x800) { s += (char) (0xc0 | c >> 6); s += (char) (0x80 | (c & 63)); }
    else if (c < 0x10000) { s += (char) (0xe0 | c >> 12); s += (char) (0x80 | (c >> 6 & 63)); s += (char) (0x80 | (c & 63)); }
    else { s += (char) (0xf0 | c >> 18); s += (char) (0x80 | (c >> 12 & 63)); s += (char) (0x80 | (c >> 6 & 63)); s += (char) (0x80 | (c & 63)); }
}

static vector<u32> codepoints(const string &m) {  // from the class file's modified UTF-8
    vector<u32> u;
    for (size_t i = 0; i < m.size();) {
        u8 a = m[i];
        auto at = [&](size_t k) { return k < m.size() ? (u8) m[k] & 63u : 0u; };
        u32 c;
        if (a < 0x80) { c = a; i += 1; }
        else if ((a & 0xe0) == 0xc0) { c = (a & 31u) << 6 | at(i + 1); i += 2; }
        else { c = (a & 15u) << 12 | at(i + 1) << 6 | at(i + 2); i += 3; }
        if (c >= 0xdc00 && c < 0xe000 && !u.empty() && u.back() >= 0xd800 && u.back() < 0xdc00)
            u.back() = 0x10000 + ((u.back() - 0xd800) << 10) + (c - 0xdc00);
        else u.push_back(c);
    }
    return u;
}

static bool pyspace(u32 c) {
    return (c >= 9 && c <= 13) || (c >= 0x1c && c <= 0x20) || c == 0x85 || c == 0xa0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200a) ||
           c == 0x2028 || c == 0x2029 || c == 0x202f || c == 0x205f || c == 0x3000;
}

// a string constant: javap's escapes, cut where Python's splitlines() cuts, stripped as the script strips the comment
static string literal(const string &raw) {
    vector<u32> out;
    auto esc = [&](const char *s) { for (; *s; s++) out.push_back((u8) *s); };
    for (u32 c : codepoints(raw)) {
        char b[8];
        if (c == '\t') esc("\\t");
        else if (c == '\n') esc("\\n");
        else if (c == '\r') esc("\\r");
        else if (c == '\b') esc("\\b");
        else if (c == '\f') esc("\\f");
        else if (c == '"') esc("\\\"");
        else if (c == '\'') esc("\\'");
        else if (c == '\\') esc("\\\\");
        else if (c < 0x20 || (c >= 0x7f && c < 0xa0)) { snprintf(b, sizeof b, "\\u%04x", c); esc(b); }
        else if (c >= 0xd800 && c < 0xe000) out.push_back('?');
        else if (c == 0x2028 || c == 0x2029) break;
        else out.push_back(c);
    }
    while (!out.empty() && pyspace(out.back())) out.pop_back();
    string s;
    for (u32 c : out) utf8(s, c);
    return s;
}

static string plain(const string &raw) {
    string s;
    for (u32 c : codepoints(raw)) utf8(s, c);
    return s;
}

// Java's Float.toString / Double.toString (shortest digits, JDK 19 on)
template <class T> static string number(T v) {
    if (std::isnan(v)) return "NaN";
    if (std::isinf(v)) return v < 0 ? "-Infinity" : "Infinity";
    string s = std::signbit(v) ? "-" : "";
    v = std::fabs(v);
    if (v == 0) return s + "0.0";
    char b[64];
    auto r = std::to_chars(b, b + sizeof b, v, std::chars_format::scientific);
    string e(b, r.ptr), d;
    size_t x = e.find('e');
    int exp = atoi(e.c_str() + x + 1);
    for (char c : e.substr(0, x)) if (c != '.') d += c;
    if (d.size() == 1) {  // Java then takes the two-digit decimal nearest to the value (4.9E-324, not 5E-324)
        snprintf(b, sizeof b, "%.1e", (double) v);
        d = {b[0], b[2]};
        exp = atoi(b + 4);
        if (d[1] == '0') d.pop_back();
    }
    if (exp >= -3 && exp < 7) {
        if (exp < 0) return s + "0." + string(-exp - 1, '0') + d;
        while ((int) d.size() < exp + 2) d += '0';
        return s + d.substr(0, exp + 1) + "." + d.substr(exp + 1);
    }
    return s + d.substr(0, 1) + "." + (d.size() > 1 ? d.substr(1) : "0") + "E" + std::to_string(exp);
}

// ---- class files

struct In {
    const string &d;
    size_t p = 0, end;
    explicit In(const string &s) : d(s), end(s.size()) {}
    void need(size_t n) const { if (p > end || end - p < n) throw std::runtime_error("truncated class file"); }
    u8 b1() { need(1); return d[p++]; }
    u16 b2() { need(2); u16 v = (u8) d[p] << 8 | (u8) d[p + 1]; p += 2; return v; }
    u32 b4() { u32 a = b2(); return a << 16 | b2(); }
    void skip(size_t n) { need(n); p += n; }
};

enum { UTF = 1, INT = 3, FLOAT, LONG, DOUBLE, CLASS, STRING, FIELD, METHOD, IMETHOD, NAT, HANDLE = 15, MTYPE, DYN, INDY, MODULE, PACKAGE };

struct Const { u8 tag = 0; u16 a = 0, b = 0; uint64_t bits = 0; string s; };

struct ClassFile {
    string data;
    vector<Const> cp;
    string name;  // zombie/iso/IsoChunk$1

    const Const &at(int i) const {
        if (i <= 0 || i >= (int) cp.size()) throw std::runtime_error("bad constant index");
        return cp[i];
    }
    const string &utf(int i) const { const Const &c = at(i); if (c.tag != UTF) throw std::runtime_error("not a Utf8 constant"); return c.s; }
    const string &cls(int i) const { return utf(at(i).a); }
};

static bool word(u8 c) { return c == '_' || (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c >= 0x80; }

static bool identifier(const string &s) {  // what javap prints without quotes (a class name or a member name)
    u8 before = '/';
    if (s.empty()) return false;
    for (u8 c : s) {
        bool digit = c >= '0' && c <= '9', part = word(c) || c == '$';
        if ((before == '/' && (!part || digit)) || (c != '/' && !part)) return false;
        before = c;
    }
    return true;
}

static string quoted(const string &s) { return identifier(s) ? plain(s) : "\"" + plain(s) + "\""; }

static bool all(const string &s, const char *extra) {
    for (u8 c : s) if (!word(c) && !strchr(extra, c)) return false;
    return !s.empty();
}

// "// Method owner.name:desc" through the script's regex: the owner dropped, or the whole comment when it does not match
static string member(const ClassFile &k, int idx, bool call) {
    const Const &c = k.at(idx), &nt = k.at(c.b);
    const string &name = k.utf(nt.a), &desc = k.utf(nt.b), &owner = k.cls(c.a);
    if (!call) return all(name, "$") ? plain(name) : "Field " + quoted(name) + ":" + plain(desc);
    bool own = owner == k.name;  // javap leaves the class's own name out
    if (all(name, "<>$") && (own || all(owner, "/$"))) return plain(name) + plain(desc);
    return string("?") + (c.tag == IMETHOD ? "InterfaceMethod " : "Method ") + (own ? "" : quoted(owner) + ".") + quoted(name) + ":" + plain(desc);
}

static string constant(const ClassFile &k, int idx) {
    const Const &c = k.at(idx);
    switch (c.tag) {
        case INT: return "const i " + std::to_string((int32_t) c.bits);
        case LONG: return "const l " + std::to_string((int64_t) c.bits) + "l";
        case FLOAT: { float f; u32 b = (u32) c.bits; memcpy(&f, &b, 4); return "const f " + number(f); }
        case DOUBLE: { double f; memcpy(&f, &c.bits, 8); return "const d " + number(f); }
        case STRING: { string s = literal(k.utf(c.a)); return s.empty() ? "const ? String" : "const S " + s; }
        case CLASS: return "const c " + quoted(k.utf(c.a));
        default: return "const ? tag " + std::to_string(c.tag);  // method types / handles / condy: javac emits none here
    }
}

static const char *const OPS[256] = {
    /* 0x00 */ 0, "aconst_null", "const i -1", "const i 0", "const i 1", "const i 2", "const i 3", "const i 4", "const i 5", "const l 0", "const l 1", "const f 0", "const f 1", "const f 2", "const d 0", "const d 1",
    /* 0x10 */ 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    /* 0x20 */ 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "iaload", "laload",
    /* 0x30 */ "faload", "daload", "aaload", "baload", "caload", "saload", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    /* 0x40 */ 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "iastore",
    /* 0x50 */ "lastore", "fastore", "dastore", "aastore", "bastore", "castore", "sastore", 0, 0, 0, 0, 0, 0, 0, 0, 0,
    /* 0x60 */ "iadd", "ladd", "fadd", "dadd", "isub", "lsub", "fsub", "dsub", "imul", "lmul", "fmul", "dmul", "idiv", "ldiv", "fdiv", "ddiv",
    /* 0x70 */ "irem", "lrem", "frem", "drem", "ineg", "lneg", "fneg", "dneg", "ishl", "lshl", "ishr", "lshr", "iushr", "lushr", "iand", "land",
    /* 0x80 */ "ior", "lor", "ixor", "lxor", 0, "i2l", "i2f", "i2d", "l2i", "l2f", "l2d", "f2i", "f2l", "f2d", "d2i", "d2l",
    /* 0x90 */ "d2f", "i2b", "i2c", "i2s", "lcmp", "fcmp", "fcmp", "dcmp", "dcmp", 0, 0, 0, 0, 0, 0, 0,
    /* 0xa0 */ 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "switch", "switch", 0, 0, 0, 0,
    /* 0xb0 */ 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "arraylength", "athrow",
    /* 0xc0 */ 0, 0, "monitorenter", "monitorexit"};

static void code(const ClassFile &k, In &in, u32 len, Tokens &tok) {
    static const char *const ATYPE[] = {"boolean", "char", "float", "double", "byte", "short", "int", "long"};
    size_t start = in.p, end = start + len;
    in.need(len);
    std::set<int> heads;
    auto add = [&](const string &t) { tok[t]++; };
    while (in.p < end) {
        int off = (int) (in.p - start);
        u8 op = in.b1();
        if (OPS[op]) add(OPS[op]);
        auto branch = [&](int d) { if (d <= 0) { heads.insert(off + d); tok["loops"] = (int) heads.size(); } };
        switch (op) {
            case 0x10: add("const i " + std::to_string((int8_t) in.b1())); break;
            case 0x11: add("const i " + std::to_string((int16_t) in.b2())); break;
            case 0x12: add(constant(k, in.b1())); break;
            case 0x13: case 0x14: add(constant(k, in.b2())); break;
            case 0x15 ... 0x19: case 0x36 ... 0x3a: case 0xa9: in.skip(1); break;
            case 0x84: in.skip(1); add("iinc " + std::to_string((int8_t) in.b1())); break;
            case 0x99 ... 0xa7: case 0xc6: case 0xc7: branch((int16_t) in.b2()); break;
            case 0xa8: in.skip(2); break;
            case 0xc8: branch((int32_t) in.b4()); break;
            case 0xc9: in.skip(4); break;
            case 0xaa: {
                in.skip((4 - (in.p - start) % 4) % 4 + 4);
                int32_t lo = in.b4(), hi = in.b4();
                in.skip(4 * (size_t) ((int64_t) hi - lo + 1));
                break;
            }
            case 0xab: in.skip((4 - (in.p - start) % 4) % 4 + 4); in.skip(8 * (size_t) in.b4()); break;
            case 0xb2: case 0xb4: add("get " + member(k, in.b2(), false)); break;
            case 0xb3: case 0xb5: add("put " + member(k, in.b2(), false)); break;
            case 0xb6 ... 0xb9: add("call " + member(k, in.b2(), true)); if (op == 0xb9) in.skip(2); break;
            case 0xba: {
                const Const &nt = k.at(k.at(in.b2()).b);
                add("indy " + plain(k.utf(nt.a)) + plain(k.utf(nt.b)));
                in.skip(2);
                break;
            }
            case 0xbb: add("new " + quoted(k.cls(in.b2()))); break;
            case 0xbc: { int t = in.b1(); add(string("newarray ") + (t >= 4 && t <= 11 ? ATYPE[t - 4] : "?")); break; }
            case 0xbd: add("anewarray " + quoted(k.cls(in.b2()))); break;
            case 0xc0: in.skip(2); break;
            case 0xc1: add("instanceof " + quoted(k.cls(in.b2()))); break;
            case 0xc4: in.skip(in.b1() == 0x84 ? 4 : 2); break;  // javap's iinc_w / iload_w: no token
            case 0xc5: add("multianewarray " + quoted(k.cls(in.b2()))); in.skip(1); break;
            default: if (op > 0xc9) throw std::runtime_error("unknown opcode"); break;
        }
    }
    if (in.p != end) throw std::runtime_error("bytecode does not end at its length");
}

// parameter types of a descriptor or generic signature as javap writes them
struct Types {
    const string &s;
    size_t p = 0;
    char get() { if (p >= s.size()) throw std::runtime_error("bad signature " + s); return s[p++]; }
    string type() {
        char c = get();
        switch (c) {
            case 'B': return "byte";
            case 'C': return "char";
            case 'D': return "double";
            case 'F': return "float";
            case 'I': return "int";
            case 'J': return "long";
            case 'S': return "short";
            case 'Z': return "boolean";
            case 'V': return "void";
            case '[': return type() + "[]";
            case 'T': { string n; while ((c = get()) != ';') n += c; return n; }
            case 'L': {
                string n;
                while ((c = get()) != ';') {
                    if (c == '/') n += '.';
                    else if (c == '<') n += args();
                    else n += c;
                }
                return n;
            }
        }
        throw std::runtime_error("bad signature " + s);
    }
    string args() {
        string r = "<";
        while (p < s.size() && s[p] != '>') {
            if (r.size() > 1) r += ", ";
            if (s[p] == '*') { p++; r += "?"; }
            else if (s[p] == '+') { p++; r += "? extends " + type(); }
            else if (s[p] == '-') { p++; r += "? super " + type(); }
            else r += type();
        }
        get();
        return r + ">";
    }
    string params(bool varargs) {
        if (s[p] == '<') for (int depth = 0;;) { char c = get(); depth += c == '<' ? 1 : c == '>' ? -1 : 0; if (!depth) break; }
        if (get() != '(') throw std::runtime_error("bad signature " + s);
        string r, last;
        while (p < s.size() && s[p] != ')') {
            last = type();
            r += (r.empty() ? "" : ", ") + last;
        }
        if (varargs && r.size() > 2 && r.compare(r.size() - 2, 2, "[]") == 0) r.replace(r.size() - 2, 2, "...");
        return r;
    }
};

static string degenerify(string s) {  // the script's re.sub(r"<[^<>]*>", "", s), twice
    for (int k = 0; k < 2; k++) {
        string o;
        for (size_t i = 0; i < s.size();) {
            if (s[i] == '<') {
                size_t e = s.find_first_of("<>", i + 1);
                if (e != string::npos && s[e] == '>') { i = e + 1; continue; }
            }
            o += s[i++];
        }
        s = o;
    }
    return s;
}

static string afterLast(const string &s, char c) { size_t i = s.rfind(c); return i == string::npos ? s : s.substr(i + 1); }

static string slurp(const fs::path &p) {
    std::ifstream f(p, std::ios::binary);
    if (!f) throw std::runtime_error("cannot read " + p.string());
    return string(std::istreambuf_iterator<char>(f), {});
}

static Methods parse(const fs::path &file) {
    ClassFile k;
    k.data = slurp(file);
    In in(k.data);
    if (in.b4() != 0xcafebabe) throw std::runtime_error("not a class file");
    in.skip(4);
    int n = in.b2();
    k.cp.resize(n);
    for (int i = 1; i < n; i++) {
        Const &c = k.cp[i];
        c.tag = in.b1();
        switch (c.tag) {
            case UTF: { int l = in.b2(); in.need(l); c.s = k.data.substr(in.p, l); in.p += l; break; }
            case INT: case FLOAT: c.bits = in.b4(); break;
            case LONG: case DOUBLE: { uint64_t h = in.b4(); c.bits = h << 32 | in.b4(); i++; break; }
            case CLASS: case STRING: case MTYPE: case MODULE: case PACKAGE: c.a = in.b2(); break;
            case FIELD: case METHOD: case IMETHOD: case NAT: case DYN: case INDY: c.a = in.b2(); c.b = in.b2(); break;
            case HANDLE: in.skip(3); break;
            default: throw std::runtime_error("unknown constant tag");
        }
    }
    in.skip(2);
    k.name = k.cls(in.b2());
    in.skip(2);
    in.skip(2 * (size_t) in.b2());
    auto attributes = [&](auto each) {
        for (int a = in.b2(); a > 0; a--) {
            const string &name = k.utf(in.b2());
            size_t len = in.b4(), end = in.p + len;
            in.need(len);
            each(name);
            in.p = end;
        }
    };
    for (int f = in.b2(); f > 0; f--) { in.skip(6); attributes([](const string &) {}); }

    Methods out;
    string self = afterLast(k.name, '/'), simple = afterLast(self, '$');
    for (int m = in.b2(); m > 0; m--) {
        int flags = in.b2();
        string name = k.utf(in.b2()), sig = k.utf(in.b2());
        Method r;
        attributes([&](const string &a) {
            if (a == "Signature") sig = k.utf(in.b2());
            if (a != "Code") return;
            in.skip(4);
            code(k, in, in.b4(), r.tokens);
            in.skip(8 * (size_t) in.b2());
            attributes([&](const string &b) {
                if (b != "LineNumberTable") return;
                for (int l = in.b2(); l > 0; l--) { in.skip(2); r.lines.insert(in.b2()); }
            });
        });
        string key;
        if (name == "<clinit>") key = "<clinit>()";
        else {
            string shown = name == "<init>" ? self : name;  // javap prints a constructor as Outer$Inner(...)
            Types t{sig};
            key = (shown == simple ? "<init>" : shown) + "(" + degenerify(t.params(flags & 0x80)) + ")";
        }
        out.put(plain(key), std::move(r));
    }
    return out;
}

// ---- the comparison

static Tokens minus(const Tokens &a, const Tokens &b) {
    Tokens r;
    for (auto &[t, n] : a) { auto it = b.find(t); int d = n - (it == b.end() ? 0 : it->second); if (d > 0) r[t] = d; }
    return r;
}

static bool benign(Tokens lost, Tokens gained) {  // see the Python function of the same name for each rule
    int pairs = std::min(lost["const i 0"], lost["const i 1"]);
    lost["const i 0"] -= pairs;
    lost["const i 1"] -= pairs;
    for (auto &[tok, n] : gained)
        if (tok.compare(0, 5, "iinc ") == 0 && n > 0) {
            int k = atoi(tok.c_str() + 5);
            int &c = lost["const i " + std::to_string(abs(k))], &op = lost[k > 0 ? "iadd" : "isub"];
            int m = std::min({n, c, op});
            n -= m;
            c -= m;
            op -= m;
        }
    for (const char *op : {"i2b", "i2c", "i2s"}) gained[op] = 0;
    for (auto &[t, n] : lost) if (n > 0) return false;
    for (auto &[t, n] : gained) if (n > 0) return false;
    return true;
}

static std::set<int> marks(const fs::path &src) {  // the lines holding "pzopt"
    std::set<int> r;
    string d = slurp(src);
    int line = 1;
    for (size_t p = 0; p < d.size(); line++) {
        size_t e = d.find_first_of("\r\n", p), stop = e == string::npos ? d.size() : e;
        if (std::string_view(d).substr(p, stop - p).find("pzopt") != string::npos) r.insert(line);
        p = e == string::npos ? d.size() : e + (d[e] == '\r' && e + 1 < d.size() && d[e + 1] == '\n' ? 2 : 1);
    }
    return r;
}

static bool edited(const Method &m, const std::set<int> &mk) {
    if (m.lines.empty()) return false;
    for (int l : m.lines) if (mk.count(l) || mk.count(l - 1)) return true;
    int lo = *m.lines.begin(), hi = *m.lines.rbegin();
    if (hi - lo < 2000) { auto it = mk.lower_bound(lo); if (it != mk.end() && *it <= hi) return true; }
    for (auto &[t, n] : m.tokens) if (t.find("pzopt") != string::npos) return true;
    return false;
}

static Methods poolLambdas(const Methods &in) {
    Methods out;
    Method pool;
    bool any = false;
    for (auto &k : in.order) {
        const Method &m = in.by.at(k);
        if (k.compare(0, 7, "lambda$") != 0) { out.put(k, m); continue; }
        any = true;
        for (auto &[t, n] : m.tokens) pool.tokens[t] += n;
        pool.lines.insert(m.lines.begin(), m.lines.end());
    }
    if (any) out.put("<lambdas>", std::move(pool));
    return out;
}

static string dotted(string s) { std::replace(s.begin(), s.end(), '/', '.'); return s; }
static string slashed(string s) { std::replace(s.begin(), s.end(), '.', '/'); return s; }

struct Report { string text, bad; int checked = 0, skipped = 0, mismatches = 0; };

struct Options {
    string classes, stock, src, allow, dump;
    bool verbose = false;
    vector<string> only;
};

static std::unordered_set<string> allowed;

static Report audit(const Options &o, const string &cls) {
    Report r;
    fs::path src = fs::path(o.src) / (slashed(cls.substr(0, cls.find('$'))) + ".java");
    if (!fs::exists(src)) return r;  // a hand-written shim, not a decompile
    fs::path file = slashed(cls) + ".class", ourFile = fs::path(o.classes) / file;
    Methods stock = poolLambdas(parse(fs::path(o.stock) / file)), ours;
    if (fs::exists(ourFile)) ours = poolLambdas(parse(ourFile));
    std::set<int> mk = marks(src);
    for (auto &key : stock.order) {
        const Method &sm = *stock.get(key), *om = ours.get(key);
        string name = cls + "#" + key;
        if (!om) {
            if (key == "<lambdas>" || key.compare(0, 7, "access$") == 0) continue;
            if (allowed.count(name)) continue;  // checked by hand: another key for the same method (anonymous-class ctors)
            r.mismatches++;
            r.bad += "MISMATCH " + name + "\n    missing from the override (removed or renamed)\n";
            continue;
        }
        if (edited(*om, mk)) {
            r.skipped++;
            if (o.verbose) r.text += "  edited, skipped: " + name + "\n";
            continue;
        }
        r.checked++;
        Tokens lost = minus(sm.tokens, om->tokens), gained = minus(om->tokens, sm.tokens);
        if ((lost.empty() && gained.empty()) || benign(lost, gained) || allowed.count(name)) continue;
        r.mismatches++;
        r.bad += "MISMATCH " + name + "\n";
        for (auto &[t, n] : lost) r.bad += "    jar only:      " + std::to_string(n) + " x " + t + "\n";
        for (auto &[t, n] : gained) r.bad += "    override only: " + std::to_string(n) + " x " + t + "\n";
    }
    return r;
}

static Report dump(const Options &o, const string &cls) {
    Report r;
    Methods ms = parse(fs::path(o.dump) / (slashed(cls) + ".class"));
    for (auto &key : ms.order) {
        const Method &m = *ms.get(key);
        r.text += cls + "#" + key + "\n";
        for (auto &[t, n] : m.tokens) r.text += "  " + std::to_string(n) + " x " + t + "\n";
        r.text += "  lines";
        for (int l : m.lines) r.text += " " + std::to_string(l);
        r.text += "\n";
    }
    return r;
}

int main(int argc, char **argv) {
    Options o;
    for (int i = 1; i < argc; i++) {
        string a = argv[i];
        string *to = a == "--classes" ? &o.classes : a == "--stock" ? &o.stock : a == "--src" ? &o.src : a == "--allow" ? &o.allow : a == "--dump" ? &o.dump : nullptr;
        if (to && i + 1 < argc) *to = argv[++i];
        else if (a == "-v") o.verbose = true;
        else if (a[0] == '-') { fprintf(stderr, "pzaudit: unknown argument %s\n", argv[i]); return 2; }
        else o.only.push_back(a);
    }
    string root = o.dump.empty() ? o.stock : o.dump;
    if (root.empty() || (o.dump.empty() && (o.classes.empty() || o.src.empty()))) {
        fprintf(stderr, "usage: pzaudit --classes DIR --stock DIR --src DIR --allow FILE [-v] [class ...] | --dump DIR [class ...]\n");
        return 2;
    }
    try {
        if (!o.allow.empty() && fs::exists(o.allow)) {
            std::ifstream f(o.allow);
            for (string l; std::getline(f, l);) {
                l = l.substr(0, l.find("  #"));
                size_t a = l.find_first_not_of(" \t\r"), b = l.find_last_not_of(" \t\r");
                if (a != string::npos && l[a] != '#') allowed.insert(l.substr(a, b - a + 1));
            }
        }
        vector<string> files;
        if (fs::is_directory(root))
            for (auto &e : fs::recursive_directory_iterator(root))
                if (e.path().extension() == ".class") {
                    string c = dotted(fs::relative(e.path(), root).generic_string());
                    files.push_back(c.substr(0, c.size() - 6));
                }
        std::sort(files.begin(), files.end());
        if (!o.only.empty())
            std::erase_if(files, [&](const string &f) { return std::find(o.only.begin(), o.only.end(), f.substr(0, f.find('$'))) == o.only.end(); });
        if (files.empty()) {
            fprintf(stderr, "no stock classes under %s (run scripts/build.sh first)\n", root.c_str());
            return 1;
        }
        vector<Report> reports(files.size());
        std::atomic<size_t> next{0};
        std::atomic<bool> failed{false};
        auto work = [&] {
            for (size_t i; (i = next++) < files.size();) {
                try {
                    reports[i] = o.dump.empty() ? audit(o, files[i]) : dump(o, files[i]);
                } catch (const std::exception &e) {
                    fprintf(stderr, "pzaudit: %s: %s\n", files[i].c_str(), e.what());
                    failed = true;
                }
            }
        };
        vector<std::thread> threads;
        for (unsigned k = 1, n = std::clamp(std::thread::hardware_concurrency(), 1u, 8u); k < n; k++) threads.emplace_back(work);
        work();
        for (auto &t : threads) t.join();
        if (failed) return 3;  // never "passed": a class it could not read
        int checked = 0, skipped = 0, bad = 0;
        for (auto &r : reports) { fwrite(r.text.data(), 1, r.text.size(), stdout); checked += r.checked; skipped += r.skipped; bad += r.mismatches; }
        if (!o.dump.empty()) return fflush(stdout) == 0 ? 0 : 3;
        for (auto &r : reports) fwrite(r.bad.data(), 1, r.bad.size(), stdout);
        printf("bytecode audit: %d unedited methods compared, %d edited skipped, %d mismatches\n", checked, skipped, bad);
        if (checked + skipped == 0) {
            printf("bytecode audit: nothing was compared, the audit proves nothing\n");
            return 1;
        }
        return bad ? 1 : 0;
    } catch (const std::exception &e) {
        fprintf(stderr, "pzaudit: %s\n", e.what());
        return 3;
    }
}
