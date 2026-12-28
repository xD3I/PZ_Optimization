// JVMTI agent: which Java field misses the cache. Linux, AMD Zen 4 / 5, no root (perf_event_paranoid <= 2).
//   -agentpath:<this>.so=out=<dir>[,delay=<s>][,period=<ops>][,l3period=<ops>][,slice=<ms>]
// Three data streams, joined offline by analyze.py:
//   samples.bin  IBS op samples of every thread (program counter, data address, where the load was served from, latency). Two modes alternate every <slice> ms:
//                "all" (every op may be sampled: unbiased shares) and "l3only" (the hardware keeps only ops that missed the L3: many more DRAM samples for the same cost)
//   jit.bin      every compiled method with its pc -> (method, bytecode index) inline table, plus the JVM's own stubs
//   counters.tsv per thread and second: cycles, instructions, cycles in which retirement waited for a load, L3 fills, DRAM fills
#include <jvmti.h>
#include <jvmticmlr.h>
#include <linux/perf_event.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <dirent.h>
#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <atomic>
#include <map>
#include <string>
#include <unordered_set>
#include <vector>

static const int PAGES = 64;                       // data pages per CPU: 256 KB + 1, inside perf_event_mlock_kb
static std::string out = "/tmp/cachemap";
static long delayS = 0, periodAll = 400000, periodL3 = 50000, sliceMs = 1000;
static int ncpu;
static std::vector<int> fdAll, fdL3;
static std::vector<char*> rings;
static FILE *fSamples, *fJit, *fCounters, *fLog;
static pthread_mutex_t jitLock = PTHREAD_MUTEX_INITIALIZER;
static std::unordered_set<uint64_t> knownMethods;
static std::atomic<bool> stopping{false}, finished{false};
static pthread_t collector;
static bool started = false;
static uint64_t nSamples, nLost, nThrottle, nMethods;

static uint64_t mono() { timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000000000ull + t.tv_nsec; }
static uint64_t real() { timespec t; clock_gettime(CLOCK_REALTIME, &t); return t.tv_sec * 1000000000ull + t.tv_nsec; }
static int perfOpen(perf_event_attr* a, int pid, int cpu) { return syscall(SYS_perf_event_open, a, pid, cpu, -1, PERF_FLAG_FD_CLOEXEC); }
static int readInt(const char* p) { FILE* f = fopen(p, "r"); int v = -1; if (f) { if (fscanf(f, "%d", &v) != 1) v = -1; fclose(f); } return v; }

struct Sample { uint64_t ip, time, addr, data, data2, data3; uint32_t tid; uint16_t cpu; uint16_t l3only; };  // 56 bytes

static int openIbs(int cpu, bool l3only) {
  perf_event_attr a; memset(&a, 0, sizeof a);
  a.size = sizeof a;
  a.type = readInt("/sys/bus/event_source/devices/ibs_op/type");
  a.config = 1ull << 19 | (l3only ? 1ull << 16 : 0);        // cnt_ctl: count dispatched ops, not cycles; l3missonly
  a.config2 = 1;                                            // swfilt: the kernel drops the samples of kernel mode, needed for exclude_kernel
  a.sample_period = (l3only ? periodL3 : periodAll) & ~0xfull;
  a.sample_type = PERF_SAMPLE_IP | PERF_SAMPLE_TID | PERF_SAMPLE_TIME | PERF_SAMPLE_ADDR | PERF_SAMPLE_RAW;
  a.disabled = 1; a.inherit = 1; a.exclude_kernel = 1;
  a.use_clockid = 1; a.clockid = CLOCK_MONOTONIC;
  a.watermark = 1; a.wakeup_watermark = PAGES * 4096 / 4;
  return perfOpen(&a, 0, cpu);
}

static void drain() {
  const uint64_t size = PAGES * 4096ull;
  static char tmp[65536];
  for (int c = 0; c < (int)rings.size(); c++) {
    auto* p = (perf_event_mmap_page*)rings[c]; char* d = rings[c] + 4096;
    uint64_t head = __atomic_load_n(&p->data_head, __ATOMIC_ACQUIRE), t = p->data_tail;
    while (t < head) {
      auto* h = (perf_event_header*)(d + t % size);         // records are 8-byte aligned, the header never wraps
      uint32_t n = h->size; if (!n) break;
      char* r = (char*)h;
      if (t % size + n > size) { uint64_t first = size - t % size; memcpy(tmp, r, first); memcpy(tmp + first, d, n - first); r = tmp; }
      if (h->type == PERF_RECORD_SAMPLE) {
        auto* q = (uint64_t*)(r + sizeof(perf_event_header));   // ip, pid|tid, time, addr, raw size u32, caps u32, registers
        uint32_t raw = *(uint32_t*)(q + 4);
        if (raw >= 4 + 6 * 8) {
          auto* g = (uint64_t*)((char*)(q + 4) + 8);            // CTL, RIP, DATA, DATA2, DATA3, DC_LINAD
          Sample s{q[0], q[2], q[3], g[2], g[3], g[4], (uint32_t)(q[1] >> 32), (uint16_t)c, (uint16_t)(g[0] >> 16 & 1)};
          fwrite(&s, sizeof s, 1, fSamples); nSamples++;
        }
      } else if (h->type == PERF_RECORD_LOST) nLost += ((uint64_t*)(r + sizeof(perf_event_header)))[1];
      else if (h->type == PERF_RECORD_THROTTLE) nThrottle++;
      t += n;
    }
    __atomic_store_n(&p->data_tail, t, __ATOMIC_RELEASE);
  }
}

// Zen 4 / 5: cycles, instructions, no retirement because the oldest op is a load that is not complete, the same for any op, demand fills from the L3 / DRAM
static const uint64_t CTR[6] = {0x76, 0xc0, 0xa2d6, 0x02d6, 0x0243, 0x0843};
struct Thread { int fd[6]; uint64_t last[6]; std::string name; };
static std::map<int, Thread> threads;

static std::string comm(int tid) {
  char p[64], b[64] = ""; snprintf(p, sizeof p, "/proc/self/task/%d/comm", tid);
  if (FILE* f = fopen(p, "r")) { if (fgets(b, sizeof b, f)) b[strcspn(b, "\n")] = 0; fclose(f); }
  for (char* c = b; *c; c++) if (*c == '\t') *c = ' ';
  return b;
}

static void scanThreads(int self) {
  DIR* d = opendir("/proc/self/task"); if (!d) return;
  while (dirent* e = readdir(d)) {
    int tid = atoi(e->d_name); if (tid <= 0 || tid == self || threads.count(tid)) continue;
    Thread t; bool ok = true;
    for (int i = 0; i < 6; i++) {
      perf_event_attr a; memset(&a, 0, sizeof a); a.size = sizeof a; a.type = PERF_TYPE_RAW; a.config = CTR[i];
      a.exclude_kernel = 1; a.read_format = PERF_FORMAT_TOTAL_TIME_ENABLED | PERF_FORMAT_TOTAL_TIME_RUNNING;
      t.fd[i] = perfOpen(&a, tid, -1); t.last[i] = 0; if (t.fd[i] < 0) ok = false;
    }
    if (!ok) { static int said; if (said++ < 3) fprintf(fLog, "counters of tid %d: %s\n", tid, strerror(errno)); }
    threads[tid] = t;
  }
  closedir(d);
}

static void readCounters() {
  uint64_t now = mono();
  for (auto it = threads.begin(); it != threads.end();) {
    Thread& t = it->second; uint64_t delta[6]; bool any = false;
    std::string n = comm(it->first); if (!n.empty()) t.name = n;
    for (int i = 0; i < 6; i++) {
      uint64_t r[3] = {0, 0, 0}; delta[i] = 0;
      if (t.fd[i] >= 0 && read(t.fd[i], r, sizeof r) == sizeof r && r[2]) {
        uint64_t v = (uint64_t)((double)r[0] * r[1] / r[2]); delta[i] = v > t.last[i] ? v - t.last[i] : 0; t.last[i] = v > t.last[i] ? v : t.last[i];
      }
      any |= delta[i] != 0;
    }
    if (any) { fprintf(fCounters, "%lu\t%d\t%s", now, it->first, t.name.c_str()); for (uint64_t x : delta) fprintf(fCounters, "\t%lu", x); fputc('\n', fCounters); }
    if (n.empty()) { for (int f : t.fd) if (f >= 0) close(f); it = threads.erase(it); } else ++it;
  }
  fflush(fCounters);
}

static void setAll(std::vector<int>& fds, bool on) { for (int f : fds) ioctl(f, on ? PERF_EVENT_IOC_ENABLE : PERF_EVENT_IOC_DISABLE, 0); }

static void* collect(void*) {
  pthread_setname_np(pthread_self(), "cachemap");
  int self = syscall(SYS_gettid);
  uint64_t begin = mono() + delayS * 1000000000ull;
  while (!stopping && mono() < begin) usleep(50000);
  scanThreads(self); readCounters();
  bool l3 = false; setAll(fdAll, true);
  uint64_t slice = mono(), second = slice;
  while (!stopping) {
    usleep(5000); drain();
    uint64_t now = mono();
    if (now - slice >= sliceMs * 1000000ull) { slice = now; setAll(l3 ? fdL3 : fdAll, false); l3 = !l3; setAll(l3 ? fdL3 : fdAll, true); }
    if (now - second >= 1000000000ull) { second = now; scanThreads(self); readCounters(); fflush(fSamples); }
  }
  setAll(fdAll, false); setAll(fdL3, false); drain(); readCounters();
  fprintf(fLog, "samples=%lu lost=%lu throttled=%lu methods=%lu\n", nSamples, nLost, nThrottle, nMethods); fflush(fLog); fflush(fSamples);
  finished = true; return nullptr;
}

static void copyMaps() {
  FILE* a = fopen("/proc/self/maps", "r"); FILE* b = fopen((out + "/maps.txt").c_str(), "w"); char l[4096];
  if (a && b) while (fgets(l, sizeof l, a)) fputs(l, b);
  if (a) fclose(a); if (b) fclose(b);
}

static void w8(uint64_t v) { fwrite(&v, 8, 1, fJit); }
static void w4(uint32_t v) { fwrite(&v, 4, 1, fJit); }
static void wstr(const char* s) { uint32_t n = s ? strlen(s) : 0; w4(n); if (n) fwrite(s, 1, n, fJit); }

static void nameMethod(jvmtiEnv* j, jmethodID m) {            // 'M' id class name signature
  if (!knownMethods.insert((uint64_t)m).second) return;
  char *n = nullptr, *s = nullptr, *c = nullptr; jclass k = nullptr;
  if (j->GetMethodName(m, &n, &s, nullptr) == 0 && j->GetMethodDeclaringClass(m, &k) == 0) j->GetClassSignature(k, &c, nullptr);
  fputc('M', fJit); w8((uint64_t)m); wstr(c); wstr(n); wstr(s);
  if (n) j->Deallocate((unsigned char*)n); if (s) j->Deallocate((unsigned char*)s); if (c) j->Deallocate((unsigned char*)c);
}

static void JNICALL onLoad(jvmtiEnv* j, jmethodID m, jint size, const void* addr, jint, const jvmtiAddrLocationMap*, const void* info) {
  pthread_mutex_lock(&jitLock); nMethods++;
  nameMethod(j, m);
  std::vector<PCStackInfo*> pcs;
  for (auto* h = (const jvmtiCompiledMethodLoadRecordHeader*)info; h; h = h->next)
    if (h->kind == JVMTI_CMLR_INLINE_INFO) { auto* r = (const jvmtiCompiledMethodLoadInlineRecord*)h; for (int i = 0; i < r->numpcs; i++) pcs.push_back(&r->pcinfo[i]); }
  for (auto* p : pcs) for (int i = 0; i < p->numstackframes; i++) nameMethod(j, p->methods[i]);
  fputc('C', fJit); w8(mono()); w8((uint64_t)addr); w4(size); w8((uint64_t)m); w4(pcs.size());   // code: innermost frame first
  for (auto* p : pcs) { w4((uint32_t)((char*)p->pc - (char*)addr)); w4(p->numstackframes); for (int i = 0; i < p->numstackframes; i++) { w8((uint64_t)p->methods[i]); w4(p->bcis[i]); } }
  pthread_mutex_unlock(&jitLock);
}

static void JNICALL onStub(jvmtiEnv*, const char* name, const void* addr, jint size) {
  pthread_mutex_lock(&jitLock); fputc('S', fJit); w8((uint64_t)addr); w4(size); wstr(name); pthread_mutex_unlock(&jitLock);
}

static void JNICALL onDeath(jvmtiEnv*, JNIEnv*) {
  copyMaps(); stopping = true;
  for (int i = 0; i < 200 && !finished; i++) usleep(10000);
  pthread_mutex_lock(&jitLock); fflush(fJit); pthread_mutex_unlock(&jitLock);
}

extern "C" JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM* vm, char* options, void*) {
  std::string o = options ? options : "";
  for (size_t i = 0; i < o.size();) {
    size_t e = o.find(',', i); if (e == std::string::npos) e = o.size();
    std::string kv = o.substr(i, e - i); i = e + 1; size_t q = kv.find('='); if (q == std::string::npos) continue;
    std::string k = kv.substr(0, q), v = kv.substr(q + 1);
    if (k == "out") out = v; else if (k == "delay") delayS = atol(v.c_str()); else if (k == "period") periodAll = atol(v.c_str());
    else if (k == "l3period") periodL3 = atol(v.c_str()); else if (k == "slice") sliceMs = atol(v.c_str());
  }
  fSamples = fopen((out + "/samples.bin").c_str(), "wb"); fJit = fopen((out + "/jit.bin").c_str(), "wb");
  fCounters = fopen((out + "/counters.tsv").c_str(), "w"); fLog = fopen((out + "/agent.log").c_str(), "w");
  if (!fSamples || !fJit || !fCounters || !fLog) { fprintf(stderr, "cachemap: cannot write %s\n", out.c_str()); return 0; }
  setvbuf(fSamples, nullptr, _IOFBF, 1 << 20); setvbuf(fJit, nullptr, _IOFBF, 1 << 20);
  fprintf(fLog, "realtime_minus_monotonic_ns=%ld period=%ld l3period=%ld slice_ms=%ld delay=%ld pid=%d\n", (long)(real() - mono()), periodAll, periodL3, sliceMs, delayS, getpid());
  ncpu = sysconf(_SC_NPROCESSORS_ONLN);
  for (int c = 0; c < ncpu; c++) {
    int a = openIbs(c, false), b = openIbs(c, true);
    if (a < 0 || b < 0) { fprintf(fLog, "ibs_op cpu %d: %s\n", c, strerror(errno)); fflush(fLog); return 0; }
    void* m = mmap(nullptr, (PAGES + 1) * 4096, PROT_READ | PROT_WRITE, MAP_SHARED, a, 0);
    if (m == MAP_FAILED || ioctl(b, PERF_EVENT_IOC_SET_OUTPUT, a) != 0) { fprintf(fLog, "ring cpu %d: %s\n", c, strerror(errno)); fflush(fLog); return 0; }
    fdAll.push_back(a); fdL3.push_back(b); rings.push_back((char*)m);
  }
  jvmtiEnv* j; if (vm->GetEnv((void**)&j, JVMTI_VERSION_1_2) != 0) return 0;
  jvmtiCapabilities cap; memset(&cap, 0, sizeof cap); cap.can_generate_compiled_method_load_events = 1;
  if (j->AddCapabilities(&cap) != 0) { fprintf(fLog, "no compiled method load capability\n"); return 0; }
  jvmtiEventCallbacks cb; memset(&cb, 0, sizeof cb); cb.CompiledMethodLoad = onLoad; cb.DynamicCodeGenerated = onStub; cb.VMDeath = onDeath;
  j->SetEventCallbacks(&cb, sizeof cb);
  for (auto e : {JVMTI_EVENT_COMPILED_METHOD_LOAD, JVMTI_EVENT_DYNAMIC_CODE_GENERATED, JVMTI_EVENT_VM_DEATH}) j->SetEventNotificationMode(JVMTI_ENABLE, e, nullptr);
  pthread_create(&collector, nullptr, collect, nullptr); started = true;
  fprintf(fLog, "sampling %d cpus\n", ncpu); fflush(fLog);
  return 0;
}
