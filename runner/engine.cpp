// Galaxy S26 Ultra / Fold 8 (12GB+ RAM, Snapdragon 8 Elite Gen 5 / Hexagon HTP v81) 최적화 엔진.
// 단발 실행: engine <모델 폴더> <작업 폴더> <작업 파일>
// 상주 데몬: engine <모델 폴더> <작업 폴더> --daemon (표준 입력: run <작업파일> | cancel | unload | quit)
// 12GB+ 기기(MemTotal >= 10GB) 또는 ANIMA_NO_OFFLOAD=1일 때:
//   1) 512²·1024² 공유 컨텍스트를 한 번에 올려 중간 그래프 스왑(오프로드) 제거
//   2) 연속 생성 시 NPU DiT 워커·텍스트 인코더·NPU VAE 헤드를 상주시켜 모델 재로딩 제거
//   3) 디코드 시에도 가용 RAM이 충분하면 워커를 내리지 않고 headn.onnx 실행(부족 시 자동 안전 폴백)
// 8GB 기기 또는 ANIMA_NO_OFFLOAD=0일 때는 기존 8GB 저메모리 오프로드 전략으로 자동 동작한다.
#include "core.h"
#include "prep.h"
#include <atomic>
#include <condition_variable>
#include <deque>
#include <sys/resource.h>
#include <cstdarg>
#include <climits>
#include <iostream>

struct Cancel {};
struct RefF { S rgb, mod, set; int max; S read; float bias = 0; };
struct UL { S file, tab; float s; };
struct Job { int W = 1024, H = 1024, steps = 0; float ns = 1, cfg = 1.0f, refFidelity = 1.0f; S prompt, neg, model, plan = "sp8", base = "g_none", loraid, refid, out; uint64_t seed = 0; bool all = false, negpip = false, onepass = false; std::vector<RefF> refs; std::vector<UL> loras; };

static std::mutex om;
static std::atomic<bool> stopf{false};
static std::atomic<bool> exiting{false};
static std::mutex npu;
static std::atomic<long> low{1 << 30};
static pid_t pid[2] = {0, 0};
static Shm* s = nullptr;
static S d, w;

static void say(const char* f, ...) { std::lock_guard<std::mutex> k(om); va_list v; va_start(v, f); vprintf(f, v); va_end(v); putchar('\n'); fflush(stdout); }
[[noreturn]] static void quit(int c) { for (auto p : pid) if (p > 0) kill(p, SIGKILL); for (auto p : pid) if (p > 0) waitpid(p, nullptr, 0); _exit(c); }
[[noreturn]] static void fatal(const char* code, S m) { say("@fail %s %s", code, m.c_str()); quit(7); }
static void settle() { for (int i = 0; i < 60 && (s->busy[0] || s->busy[1]); i++) usleep(100000); }
static void check() { if (stopf) throw Cancel{}; }
static S slurp(S p) { std::ifstream f(p, std::ios::binary); return S(std::istreambuf_iterator<char>(f), {}); }
static void spit(S p, S t) { wr(p, t.data(), t.size()); }
static void prog(const char* st, int i, int n) { check(); say("@p %s %d %d", st, i, n); }
struct Timer { const char* n; clk::time_point t = clk::now(); ~Timer() { say("@t %s %.0f", n, ms(t)); } };

static bool detectNoOffload() {
  if (const char* e = getenv("ANIMA_NO_OFFLOAD")) return atoi(e) != 0;
  if (getenv("BOTH")) return true;
  return memTotalMB() >= 10000; // 12GB(약 11GB) / 16GB 기기 기본 무오프로드
}

static void await(int op) {
  for (;;) {
    timespec ts; clock_gettime(CLOCK_REALTIME, &ts); ts.tv_sec += 1;
    if (!sem_timedwait(&s->done, &ts)) break;
    for (auto& p : pid) {
      int st;
      if (p > 0 && waitpid(p, &st, WNOHANG) == p) {
        p = 0;
        fatal(op == LOAD ? "LOW_MEMORY" : "INTERNAL", op == LOAD ? "모델을 올리다가 엔진이 종료됐습니다." : "그리는 중에 엔진이 종료됐습니다.");
      }
    }
  }
  if (s->fail) fatal(op == LOAD || s->fail == 2 ? "LOW_MEMORY" : "INTERNAL", op == LOAD || s->fail == 2 ? "모델을 NPU에 올리지 못했습니다." : "NPU 계산이 실패했습니다.");
}

static void ready(int i) { for (int k = 0; k < 1200 && s->busy[i] && !s->fail; k++) { check(); usleep(5000); } }
static double call(int i, int op) { ready(i); std::lock_guard<std::mutex> k(npu); check(); s->op = op; sem_post(&s->go[i]); await(op); return s->t[i]; }
static void both(int op) { std::lock_guard<std::mutex> k(npu); check(); s->op = op; for (auto& q : s->go) sem_post(&q); await(op); await(op); }
static void bothForce(int op) { std::lock_guard<std::mutex> k(npu); s->op = op; for (auto& q : s->go) sem_post(&q); await(op); await(op); }

// 빈 램이 250MB(저메모리 300MB) 아래로 0.5초 이어지면 폰이 멈추기 전에 스스로 끝낸다
static void guard(bool noOffload) {
  const long floorMB = noOffload ? 250 : 300;
  std::thread([floorMB] {
    int bad = 0;
    for (;;) {
      long a = avail();
      if (a < low) low = a;
      bad = a < floorMB ? bad + 1 : 0;
      if (bad >= 5) fatal("LOW_MEMORY", "폰에 남은 메모리가 거의 없어 멈췄습니다.");
      usleep(100000);
    }
  }).detach();
}

static Job readJob(S p) {
  Job j; std::ifstream f(p);
  if (!f) throw Fail{"INTERNAL", "작업 파일을 읽지 못했습니다."};
  S l;
  while (std::getline(f, l)) {
    std::istringstream i(l); S k; i >> k;
    if (k == "prompt") i >> j.prompt;
    else if (k == "neg") i >> j.neg >> j.ns;
    else if (k == "seed") i >> j.seed;
    else if (k == "size") i >> j.W >> j.H;
    else if (k == "steps") i >> j.steps;
    else if (k == "cfg") i >> j.cfg;
    else if (k == "fidelity") i >> j.refFidelity;
    else if (k == "negpip") { int v = 0; i >> v; j.negpip = v != 0; }
    else if (k == "onepass") { int v = 0; i >> v; j.onepass = v != 0; }
    else if (k == "model") i >> j.model;
    else if (k == "plan") i >> j.plan;
    else if (k == "base") i >> j.base;
    else if (k == "loraid") i >> j.loraid;
    else if (k == "refid") i >> j.refid;
    else if (k == "out") i >> j.out;
    else if (k == "read") { S v; i >> v; j.all = v == "all"; }
    else if (k == "lora") { UL u; i >> u.file >> u.tab >> u.s; j.loras.push_back(u); }
    else if (k == "ref") { RefF r; i >> r.rgb >> r.mod >> r.set >> r.max >> r.read >> r.bias; j.refs.push_back(r); }
  }
  return j;
}

struct Engine {
  bool noOffload = detectNoOffload();
  bool daemonMode = false;
  bool workersLoaded = false;
  bool loadedHas768 = false;
  S loadedModel, loadedGen, loadedWeightModel;

  // 프롬프트 텍스트 임베딩 캐시 (같은 프롬프트로 시드만 바꿔 연사 시 TEXT 단계 0ms)
  S cachedTextKey;
  V cachedCtx, cachedCtxv, cachedUctx;
  bool cachedCut = false;

  int IW = 1024, IH = 1024;
  V ew, fw, ctx = V(512 * 1024), ctxv = V(512 * 1024), feat, prev, lat;
  Ort::MemoryInfo mi = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
  TextCache textCache;
  std::unique_ptr<Ort::Env> headEnv;
  std::unique_ptr<Ort::Session> headSess;

  void unloadAll() {
    headSess.reset();
    headEnv.reset();
    textCache.release();
    cachedTextKey.clear();
    cachedCtx.clear(); cachedCtxv.clear(); cachedUctx.clear();
    cachedCut = false;
    if (workersLoaded) {
      bothForce(UNLOAD);
      workersLoaded = false;
      loadedHas768 = false;
      loadedModel.clear();
      loadedGen.clear();
    }
    mallopt(M_PURGE, 0);
    say("unloaded resident models avail %ld", avail());
  }

  void embed(const V& L, int LW, int N, int gw, const std::vector<int>* src) {
    H* x = s->h[0]; const int LH = L.size() / 16 / LW;
    par(N, [&](int k) {
      int q = src ? (*src)[k] : k, i = q / gw, j = q % gw; float v[64];
      for (int c = 0; c < 16; c++) for (int m = 0; m < 2; m++) for (int n = 0; n < 2; n++) v[c * 4 + m * 2 + n] = L[(c * LH + 2 * i + m) * LW + 2 * j + n];
      for (int o = 0; o < D; o++) { float z = 0; for (int e = 0; e < 64; e++) z += ew[o * 64 + e] * v[e]; x[k * D + o] = z / 8; }
    });
  }
  static void crop(const V& q, int h, int n, V& t, int g, int m) { int k = std::min(n, m), r = std::min(h, g); for (int c = 0; c < 16; c++) for (int i = 0; i < r; i++) memcpy(&t[(c * g + i) * m], &q[(c * h + i) * n], k * 4); }
  static std::vector<int> fill(int n, int N) { std::vector<int> q(N); for (int k = 0; k < N; k++) q[k] = k < n ? k : std::min(n - 1, (int)((k - n + .5) * n / (N - n))); return q; }
  static unsigned char u8(float v) { return (unsigned char)std::lround(std::clamp((v + 1) * 127.5f, 0.f, 255.f)); }

  bool headNpu(std::vector<unsigned char>& px, bool keepSession) {
    if (getenv("HEADCPU") || access((d + "headn.onnx").c_str(), R_OK)) return false;
    auto t = clk::now();
    try {
      const int G = 64, U = 128, GH = IH / 16, GW = IW / 16;
      std::vector<H> f((size_t)G * G * D), l(G * G * 64), o((size_t)U * U * 192);
      auto part = [&](int L, int k) { return k ? L - G : 0; };
      const int nh = GH <= G ? 1 : 2, nw = GW <= G ? 1 : 2;
      auto put = [&](int oy, int ox) {
        par(G * G, [&](int k) {
          const int i = k / G + oy, q = k % G + ox;
          H *a = &f[(size_t)k * D], *b = &l[k * 64];
          if (i < 0 || q < 0 || i >= GH || q >= GW) { std::fill(a, a + D, (H)0); std::fill(b, b + 64, (H)0); return; }
          const float* z = &feat[((size_t)i * GW + q) * D];
          for (int e = 0; e < D; e++) a[e] = (H)z[e];
          for (int c = 0; c < 16; c++) for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) b[c * 4 + y * 2 + x] = (H)prev[(size_t)(c * GH * 2 + 2 * i + y) * GW * 2 + 2 * q + x];
        });
      };
      std::unique_ptr<Ort::Env> localEnv;
      std::unique_ptr<Ort::Session> localSess;
      Ort::Session* hp = nullptr;
      if (keepSession) {
        if (!headEnv) headEnv = std::make_unique<Ort::Env>(ORT_LOGGING_LEVEL_ERROR, "h");
        if (!headSess) {
          Ort::SessionOptions so; so.AddConfigEntry("session.disable_cpu_ep_fallback", "1");
          so.AppendExecutionProvider("QNN", {
            {"backend_path", "libQnnHtp.so"},
            {"htp_performance_mode", "burst"},
            {"enable_htp_fp16_precision", "1"},
          });
          headSess = std::make_unique<Ort::Session>(*headEnv, (d + "headn.onnx").c_str(), so);
        }
        hp = headSess.get();
      } else {
        localEnv = std::make_unique<Ort::Env>(ORT_LOGGING_LEVEL_ERROR, "h");
        Ort::SessionOptions so; so.AddConfigEntry("session.disable_cpu_ep_fallback", "1");
        so.AppendExecutionProvider("QNN", {
          {"backend_path", "libQnnHtp.so"},
          {"htp_performance_mode", "burst"},
          {"enable_htp_fp16_precision", "1"},
        });
        localSess = std::make_unique<Ort::Session>(*localEnv, (d + "headn.onnx").c_str(), so);
        hp = localSess.get();
      }
      double a = ms(t);
      int64_t sf[] = {1, G, G, D}, sl[] = {1, G, G, 64}, sp[] = {1, U, U, 192};
      const auto F16 = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT16;
      Ort::Value in[] = {Ort::Value::CreateTensor(mi, f.data(), f.size() * 2, sf, 4, F16), Ort::Value::CreateTensor(mi, l.data(), l.size() * 2, sl, 4, F16)},
                 out = Ort::Value::CreateTensor(mi, o.data(), o.size() * 2, sp, 4, F16);
      const char *ni[] = {"feat", "lat"}, *no[] = {"px"};
      for (int ky = 0; ky < nh; ky++) for (int kx = 0; kx < nw; kx++) {
        const int oy = part(GH, ky), ox = part(GW, kx); put(oy, ox);
        hp->Run(Ort::RunOptions{nullptr}, ni, in, 2, no, &out, 1);
        for (H v : o) if (!std::isfinite((float)v)) { say("npu head: not finite"); headSess.reset(); return false; }
        const int y0 = ky ? GH / 2 * 16 : 0, y1 = ky || nh == 1 ? IH : GH / 2 * 16, x0 = kx ? GW / 2 * 16 : 0, x1 = kx || nw == 1 ? IW : GW / 2 * 16;
        par(y1 - y0, [&](int yy) {
          const int Y = y0 + yy, y = Y - oy * 16;
          for (int X = x0; X < x1; X++) {
            const int x = X - ox * 16;
            const H* p = &o[((size_t)(y / 8) * U + x / 8) * 192 + (y % 8) * 24 + (x % 8) * 3];
            unsigned char* r = &px[((size_t)Y * IW + X) * 4];
            for (int c = 0; c < 3; c++) r[c] = u8(p[c]);
            r[3] = 255;
          }
        });
      }
      double b = ms(t);
      say("npu head loaded %.0f ran %.0f ms total %.0f avail %ld", a, b - a, ms(t), avail());
      return true;
    } catch (const std::exception& x) {
      say("npu head failed: %.200s", x.what());
      headSess.reset();
      return false;
    }
  }

  void headCpu(std::vector<unsigned char>& px, clk::time_point t0) {
    struct { clk::time_point t; } t{t0};
    Ort::Env env(ORT_LOGGING_LEVEL_ERROR, "h"); Ort::SessionOptions so; so.SetIntraOpNumThreads(4);
    Ort::Session h(env, (d + "head.onnx").c_str(), so);
    say("head loaded %.0f ms avail %ld", ms(t.t), avail());
    std::vector<H> l16(prev.begin(), prev.end());
    int64_t sf[] = {1, 1, IH / 16, IW / 16, D}, s5[] = {1, 16, 1, IH / 8, IW / 8};
    Ort::Value v[] = {Ort::Value::CreateTensor<float>(mi, feat.data(), feat.size(), sf, 5), Ort::Value::CreateTensor(mi, l16.data(), l16.size() * 2, s5, 5, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT16)};
    const char *hin[] = {"feat", "latent"}, *ho[] = {"image"};
    rusage u0, u1; getrusage(RUSAGE_SELF, &u0); const auto tr = clk::now();
    auto o = h.Run(Ort::RunOptions{nullptr}, hin, v, 2, ho, 1);
    getrusage(RUSAGE_SELF, &u1);
    { auto z = [](timeval a, timeval b) { return (b.tv_sec - a.tv_sec) * 1000. + (b.tv_usec - a.tv_usec) / 1000.; };
      say("head run %.0f ms user %.0f sys %.0f minflt %ld nivcsw %ld", ms(tr), z(u0.ru_utime, u1.ru_utime), z(u0.ru_stime, u1.ru_stime), u1.ru_minflt - u0.ru_minflt, u1.ru_nivcsw - u0.ru_nivcsw); }
    const float* p = o[0].GetTensorData<float>();
    say("head ran %.0f ms avail %ld lowest %ld faults %ld", ms(t.t), avail(), low.load(), [] { rusage u; getrusage(RUSAGE_SELF, &u); return u.ru_majflt; }());
    par(IH, [&](int y) { for (int i = y * IW; i < (y + 1) * IW; i++) { for (int c = 0; c < 3; c++) px[i * 4 + c] = (unsigned char)std::lround(std::clamp((p[c * IW * IH + i] + 1) * 127.5f, 0.f, 255.f)); px[i * 4 + 3] = 255; } });
  }

  void preview(float k, int LH, int LW, int step) {
    static const float M[17][3] = {{-0.0263, -0.0232, 0.3965}, {-0.0152, -0.0401, -0.0181}, {0.2782, 0.1684, 0.1128}, {0.2618, 0.3975, 0.2365}, {-0.0088, -0.0373, -0.0685}, {0.0675, -0.0670, -0.0301}, {-0.1965, -0.3077, -0.1936}, {-0.1083, 0.0261, 0.0318}, {-0.3026, -0.2895, -0.4185}, {-0.0897, 0.1051, 0.1967}, {0.0096, 0.2096, 0.0627}, {-0.0215, 0.0224, 0.0180}, {-0.1171, 0.0882, 0.1894}, {0.0425, 0.0028, 0.0171}, {0.2565, 0.0786, 0.2271}, {0.0901, 0.0269, 0.0996}, {-0.1804, -0.1257, -0.4159}};
    auto t = clk::now(); const int n = LH * LW; std::vector<unsigned char> o(8 + n * 4, 255); const int wh[2] = {LW, LH}; memcpy(o.data(), wh, 8);
    for (int i = 0; i < n; i++) { float c[3] = {M[16][0], M[16][1], M[16][2]}; for (int h = 0; h < 16; h++) { const float a = prev[h * n + i], v = a - k * (lat[h * n + i] - a); for (int z = 0; z < 3; z++) c[z] += v * M[h][z]; } for (int z = 0; z < 3; z++) o[8 + i * 4 + z] = u8(c[z]); }
    const S f = w + "preview.bin"; wr(f + ".tmp", o.data(), o.size()); if (!rename((f + ".tmp").c_str(), f.c_str())) say("@v %d", step);
    if (getenv("DUMP")) wr(w + "preview" + std::to_string(step) + ".bin", o.data(), o.size()), say("preview %.1f ms", ms(t));
  }

  void run(const Job& j) {
    auto T0 = clk::now();
    low = avail();
    const long totMB = memTotalMB();
    say("@pid %d", getpid());
    say("start avail %ld total %ld mode %s%s", avail(), totMB, noOffload ? "no-offload" : "8gb-offload", daemonMode ? "+daemon" : "");
    IW = j.W; IH = j.H;
    S m = d;
    if (j.model.size()) {
      if (j.model.size() > 60) throw Fail{"INTERNAL", "모델 이름이 너무 깁니다."};
      strcpy(s->sub, (j.model + "/").c_str());
      m = d + s->sub;
    } else {
      s->sub[0] = '\0';
    }
    if (loadedWeightModel != m || ew.empty() || fw.empty()) {
      ew = rd(!access((m + "embed_w.bin").c_str(), R_OK) ? (m + "embed_w.bin") : (d + "embed_w.bin"), D * 64);
      fw = rd(m + "final_w.bin", 64 * D);
      loadedWeightModel = m;
    }

    const bool useCfg = j.cfg > 1.01f;
    const bool useNegPip = !useCfg && j.negpip && j.neg.size();
    V uctx;
    prog("TEXT", 0, 0);
    {
      Timer t{"TEXT"};
      const S pStr = slurp(j.prompt);
      const S nStr = j.neg.size() ? slurp(j.neg) : S();
      const S tKey = (useCfg ? "C|" : (useNegPip ? "P|" : "N|")) + std::to_string(j.ns) + "|" + pStr + "\x1f" + ((useCfg || useNegPip) ? nStr : S());
      if (daemonMode && tKey == cachedTextKey && cachedCtx.size() == ctx.size() && cachedCtxv.size() == ctxv.size() && (!useCfg || cachedUctx.size() == 512 * 1024)) {
        ctx = cachedCtx;
        ctxv = cachedCtxv;
        if (useCfg) uctx = cachedUctx;
        say("text cache hit (0 ms)%s", cachedCut ? " cut" : "");
        if (cachedCut) say("@cut");
      } else {
        bool keepText = noOffload && daemonMode && avail() >= 1100;
        if (!keepText && (textCache.te || textCache.ad)) textCache.release();
        TextCache* tc = keepText ? &textCache : nullptr;
        bool cut = false;
        if (useCfg) {
          TextInfo i = encodeText(d + "t/", pStr, ctx.data(), 6, true, ctxv.data(), "", 1.f, tc);
          uctx.resize(512 * 1024);
          if (nStr.size()) { encodeText(d + "t/", nStr, uctx.data(), 6, true, nullptr, "", 1.f, tc); }
          else { rdto(d + "empty_ctx.bin", uctx.data(), uctx.size() * 4); }
          cut = i.cut;
          say("text qwen %zu t5 %zu cfg %.2f load %.0f run %.0f%s", i.q, i.t, j.cfg, i.load, i.run, i.cut ? " cut" : "");
          if (i.cut) say("@cut");
        } else {
          TextInfo i = encodeText(d + "t/", pStr, ctx.data(), 6, true, ctxv.data(), useNegPip ? nStr : "", j.ns, tc);
          cut = i.cut;
          say("text qwen %zu t5 %zu neg %zu negpip %d load %.0f run %.0f%s", i.q, i.t, i.neg, useNegPip ? 1 : 0, i.load, i.run, i.cut ? " cut" : "");
          if (i.cut) say("@cut");
        }
        if (daemonMode) {
          cachedTextKey = tKey;
          cachedCtx = ctx;
          cachedCtxv = ctxv;
          cachedUctx = useCfg ? uctx : V();
          cachedCut = cut;
        }
      }
      if (getenv("DUMP")) wr(w + "ctx.bin", ctx.data(), ctx.size() * 4), wr(w + "ctxv.bin", ctxv.data(), ctxv.size() * 4);
    }

    // LoRA: 모드용 묶음에 사용자 LoRA를 이어 붙인다
    S gen = j.base;
    if (j.loras.size()) {
      prog("LORA", 0, 0); Timer t{"LORA"};
      gen = w + "lora";
      const S key = j.base + "|" + j.loraid;
      if (slurp(gen + ".key") != key || access((gen + ".ab").c_str(), R_OK) || access((gen + ".g").c_str(), R_OK)) {
        unlink((gen + ".key").c_str());
        std::vector<Lora> us(j.loras.size());
        for (size_t i = 0; i < us.size(); i++) readLora(us[i], j.loras[i].file, j.loras[i].tab, j.loras[i].s);
        float mx = addLora(d, j.base, us, gen);
        for (auto& u : us) munmap((void*)u.f, u.n);
        spit(gen + ".key", key);
        say("lora max %.3f", mx);
      }
    }
    if (gen.size() > 250) throw Fail{"INTERNAL", "경로가 너무 깁니다."};
    strcpy(s->gen, gen.c_str());

    // 참조 그림 → 잠재값
    if (j.refs.size() > MAXREF) throw Fail{"INTERNAL", "참조 그림이 너무 많습니다."};
    const bool ref = j.refs.size();
    std::vector<V> rl(j.refs.size());
    const int nr = j.refs.size();
    double tr = 0;
    auto tq = clk::now();
    if (ref) {
      const S fl = w + "ref.lat", fk = w + "ref.key";
      const bool have = slurp(fk) == j.refid && !access(fl.c_str(), R_OK);
      FILE* io = nullptr;
      if (!have) unlink(fk.c_str());
      io = fopen(fl.c_str(), have ? "rb" : "wb");
      if (!io) throw Fail{"INTERNAL", "작업 폴더에 쓰지 못했습니다."};
      Ort::Env env(ORT_LOGGING_LEVEL_ERROR, "e");
      Ort::SessionOptions so; so.SetIntraOpNumThreads(4); so.DisableMemPattern(); so.DisableCpuMemArena();
      std::unique_ptr<Ort::Session> e;
      int at = 0; s->nsl = nr;
      for (int r = 0; r < nr; r++) {
        prog("REFERENCE", r + 1, nr * 2);
        int wh[2];
        if (have) {
          if (fread(wh, 4, 2, io) != 2) wh[0] = 0;
          const size_t z = (size_t)wh[0] * wh[1] / 4;
          rl[r].resize(z);
          if (!z || fread(rl[r].data(), 4, z, io) != z) { unlink(fk.c_str()); throw Fail{"INTERNAL", "참조 그림의 저장된 값이 깨졌습니다. 다시 시도하세요."}; }
        } else {
          if (!e) e = std::make_unique<Ort::Session>(env, (d + "enc.onnx").c_str(), so);
          Img g = fit(readImg(j.refs[r].rgb), j.refs[r].max);
          const int n = g.w * g.h;
          V im(3 * n);
          for (int i = 0; i < n; i++) for (int c = 0; c < 3; c++) im[c * n + i] = g.p[i * 3 + c] / 127.5f - 1;
          int64_t si[] = {1, 3, g.h, g.w};
          Ort::Value v = Ort::Value::CreateTensor<float>(mi, im.data(), im.size(), si, 4);
          const char *in[] = {"image"}, *on[] = {"latent"};
          auto o = e->Run(Ort::RunOptions{nullptr}, in, &v, 1, on, 1);
          const H* p = (const H*)o[0].GetTensorRawData();
          rl[r].assign(p, p + n / 4);
          wh[0] = g.w; wh[1] = g.h;
          fwrite(wh, 4, 2, io);
          fwrite(rl[r].data(), 4, n / 4, io);
        }
        Slot& l = s->sl[r]; l.gw = wh[0] / 16; l.gh = wh[1] / 16; l.n = l.gw * l.gh; l.at = at; at += l.n;
        l.all = j.refs[r].read.empty() ? j.all : j.refs[r].read == "all";
        strcpy(l.set, j.refs[r].set.c_str());
        if (at > NR) throw Fail{"INTERNAL", "참조 토큰이 너무 많습니다."};
      }
      fclose(io);
      if (!have) spit(fk, j.refid);
    }
    tr = ms(tq);

    S planName = j.plan;
    if (j.steps > 0 && j.steps != 8) {
      S prefix = j.plan.substr(0, 2);
      S cand = prefix + std::to_string(j.steps);
      if (!access((m + cand + ".txt").c_str(), R_OK) && !access((m + cand + "_mods.bin").c_str(), R_OK) && !access((m + cand + "_fmods.bin").c_str(), R_OK)) {
        planName = cand;
      }
    }
    auto readPlan = [&](const S& path) {
      std::vector<St> out; FILE* f = fopen(path.c_str(), "r"); int n = 0;
      if (!f || fscanf(f, "%d", &n) != 1) throw Fail{"INTERNAL", "모르는 속도 모드입니다."};
      out.resize(n);
      for (auto& p : out) if (fscanf(f, "%d %f %f %f", &p.g, &p.s, &p.sn, &p.e) != 4) throw Fail{"INTERNAL", "속도 모드 파일이 잘못됐습니다."};
      fclose(f); return out;
    };
    S planTxt = !access((m + planName + ".txt").c_str(), R_OK) ? (m + planName + ".txt") : (d + planName + ".txt");
    std::vector<St> baseP = readPlan(planTxt), P = baseP;
    const int wantSteps = j.steps > 0 ? std::clamp(j.steps, 4, 30) : (int)baseP.size();
    const bool baseHasHi = std::any_of(baseP.begin(), baseP.end(), [](const St& p) { return p.g == 64; });
    const bool useOnePassHi = j.onepass && baseHasHi;
    const bool resample = useOnePassHi || wantSteps != (int)baseP.size();
    if (resample) {
      auto shiftSig = [](float t) { return 3.f * t / (1.f + 2.f * t); };
      int split = -1;
      for (int i = 0; i < (int)baseP.size(); i++) if (baseP[i].e > 0) { split = i; break; }
      P.clear();
      if (useOnePassHi) {
        // 고정밀 1-Pass: 1스텝부터 마지막 스텝까지 전 구간을 고해상도(768/1024) 레이턴트로 직접 생성
        for (int i = 0; i < wantSteps; i++) {
          float t0 = 1.f - (float)i / wantSteps, t1 = 1.f - (float)(i + 1) / wantSteps;
          P.push_back(St{64, shiftSig(t0), shiftSig(t1), 0.f});
        }
        say("1-pass high-res %s: %d steps (full resolution from step 1)", planName.c_str(), wantSteps);
      } else if (split > 0 && split < (int)baseP.size()) {
        // 비대칭 2-Pass Latent Upscale: 1차(저해상도)로 구도/형태를 충분히 잡고 2차(고해상도)는 2~3스텝 중심으로 캡핑
        int kHi = wantSteps <= 7 ? 2 : (wantSteps <= 13 ? 3 : std::min(5, 3 + (wantSteps - 12) / 4));
        int kLo = std::clamp(wantSteps - kHi, 1, wantSteps - 1);
        kHi = wantSteps - kLo;
        // 2차 패스가 2스텝이면 1차를 조금 더 깊게(tLoEnd=0.30) 내려가고 재노이즈(e=0.45)를 낮춰 선명도와 안정성 극대화
        const float tLoEnd = kHi <= 2 ? 0.30f : (1.f - (float)split / (float)baseP.size());
        const float sLoEnd = shiftSig(tLoEnd);
        const float eHi = kHi <= 2 ? 0.45f : baseP[split].e;
        const float hiMax = kHi <= 2 ? (1.f - (1.f - sLoEnd) / (1.f + eHi)) : baseP[split].s;
        for (int i = 0; i < kLo; i++) {
          float t0 = 1.f - (1.f - tLoEnd) * i / kLo, t1 = 1.f - (1.f - tLoEnd) * (i + 1) / kLo;
          P.push_back(St{baseP[0].g, shiftSig(t0), shiftSig(t1), 0.f});
        }
        for (int i = 0; i < kHi; i++) {
          float u0 = 1.f - (float)i / kHi, u1 = 1.f - (float)(i + 1) / kHi;
          float s0 = hiMax * shiftSig(u0), s1 = hiMax * shiftSig(u1);
          P.push_back(St{baseP[split].g, s0, s1, i == 0 ? eHi : 0.f});
        }
        say("resampled asymmetric 2-pass %s: %d+%d steps (e=%.3f hiMax=%.3f)", planName.c_str(), kLo, kHi, eHi, hiMax);
      } else {
        for (int i = 0; i < wantSteps; i++) {
          float t0 = 1.f - (float)i / wantSteps, t1 = 1.f - (float)(i + 1) / wantSteps;
          P.push_back(St{baseP[0].g, shiftSig(t0), shiftSig(t1), 0.f});
        }
        say("resampled plan %s: %zu -> %zu steps", planName.c_str(), baseP.size(), P.size());
      }
    }

    const bool two = std::any_of(P.begin(), P.end(), [](const St& p) { return p.g == 64; });
    const bool lows = std::any_of(P.begin(), P.end(), [](const St& p) { return p.g == 32; });
    const bool has768 = !access((m + "p0_768.onnx").c_str(), R_OK) && !access((m + "p1_768.onnx").c_str(), R_OK);
    s->gh[1] = two ? IH / 16 : 0; s->gw[1] = two ? IW / 16 : 0;
    s->gh[0] = two ? IH / 32 : IH / 16; s->gw[0] = two ? IW / 32 : IW / 16;
    if (IW < 256 || IH < 256 || IW % 32 || IH % 32 || s->gh[0] * s->gw[0] > 1024 || s->gh[1] * s->gw[1] > 4096 || std::max(IW, IH) > 1792)
      throw Fail{"INTERNAL", "그릴 수 없는 크기입니다."};
    const int hiRes = (has768 && two && s->gh[1] * s->gw[1] <= 2400) ? 2 : 1;
    const int hiCap = hiRes == 2 ? 2400 : 4096;
    const std::vector<int> fil[2] = {fill(s->gh[0] * s->gw[0], 1024), fill(std::max(1, s->gh[1] * s->gw[1]), hiCap)};
    say("size %dx%d tokens %d %d graph=%s", IW, IH, s->gh[0] * s->gw[0], s->gh[1] * s->gw[1], !two ? "512" : (hiRes == 2 ? "512+768(2400)" : "512+1024(4096)"));

    auto lvl = [&](size_t q) { return P[std::min(q, P.size() - 1)].g == 64 ? hiRes : 0; };
    // 12GB+ 무오프로드 모드에서는 1024²·768²·512² 그래프를 공유 컨텍스트로 동시에 올려 중간 스왑을 없앤다.
    const bool wantOne = !noOffload;
    s->one = wantOne;
    s->has768 = has768;
    s->hold = ref ? 0 : lvl(0);

    const bool warmHit = workersLoaded && loadedModel == j.model && loadedHas768 == has768 && !wantOne;
    {
      Timer t{"LOAD"};
      if (warmHit) {
        prog("LOAD", 2, 2);
        if (loadedGen != gen || j.loras.size()) {
          both(SET);
          loadedGen = gen;
        }
        say("resident hit (no-offload) model=%s has768=%d avail %ld", j.model.empty() ? "default" : j.model.c_str(), has768 ? 1 : 0, avail());
      } else {
        if (workersLoaded) {
          both(UNLOAD);
          workersLoaded = false;
        }
        prog("LOAD", 1, 2); call(1, LOAD);
        prog("LOAD", 2, 2); call(0, LOAD);
        workersLoaded = true;
        loadedHas768 = has768;
        loadedModel = j.model;
        loadedGen = gen;
        say("loaded %.0f + %.0f (%s%s) avail %ld", s->t[1], s->t[0], wantOne ? "swap" : "both-shared", has768 ? "+768" : "", avail());
      }
    }

    tq = clk::now();
    for (auto& q : s->rb) std::fill(q, q + NR, -1000.f);
    if (ref) {
      rdto(d + "empty_ctx.bin", s->ctx, sizeof s->ctx);
      memcpy(s->ctxv, s->ctx, sizeof s->ctx);
      for (int r = 0; r < nr; r++) {
        prog("REFERENCE", nr + r + 1, nr * 2);
        const Slot& l = s->sl[r];
        std::vector<int> src(NR);
        for (int k = 0; k < NR; k++) src[k] = k < l.n ? k : (size_t)(k - l.n) * l.n / (NR - l.n);
        embed(rl[r], l.gw * 2, NR, l.gw, &src);
        rope(*s, s->rc, s->rs, NR, l.gw, 10, 0, 0, &src);
        rdto(m + j.refs[r].mod, s->M, sizeof s->M);
        s->slot = r;
        s->hold = r + 1 < nr ? 0 : lvl(0);
        call(0, REF); call(1, REF);
      }
      both(KV);
    }
    if (ref) say("@t REFERENCE %.0f", tr + ms(tq));
    float condRb[4][NR], uncondRb[4][NR];
    for (int g = 0; g < 4; g++) {
      std::fill(condRb[g], condRb[g] + NR, -1000.f);
      std::fill(uncondRb[g], uncondRb[g] + NR, -1000.f);
    }
    const float refFid = std::clamp(j.refFidelity, 0.0f, 1.0f);
    if (ref) {
      int tot = s->sl[s->nsl - 1].at + s->sl[s->nsl - 1].n;
      const float uncondDelta = (refFid >= 0.999f) ? -1000.f : (refFid <= 0.001f ? 0.f : std::log(1.0f - refFid));
      for (int r = 0; r < nr; r++) {
        const Slot& l = s->sl[r];
        for (int g = l.all ? 0 : 2; g < 3; g++) {
          std::fill(condRb[g] + l.at, condRb[g] + l.at + l.n, j.refs[r].bias);
          const float ub = (j.refs[r].bias <= -500.f || uncondDelta <= -500.f) ? -1000.f : (j.refs[r].bias + uncondDelta);
          std::fill(uncondRb[g] + l.at, uncondRb[g] + l.at + l.n, ub);
        }
      }
      memcpy(s->rb, condRb, sizeof s->rb);
      say("refs %d tokens %d fidelity %.2f", nr, tot, refFid);
    }

    const int NS = P.size(), baseNS = baseP.size();
    const bool lo = lows && two;
    const int hh = IH / 8, ww = IW / 8;
    V fm = rd(m + planName + "_fmods.bin", baseNS * 2 * D), xn;
    size_t msz;
    const float* mods = (const float*)mapf(m + planName + "_mods.bin", &msz);
    struct Un { const void* p; size_t n; ~Un() { munmap((void*)p, n); } } un{mods, msz};

    auto findPair = [&](int g, float sig, int& i0, int& i1, float& alpha) {
      std::vector<int> idx;
      if (useOnePassHi) {
        for (int i = 0; i < baseNS; i++) idx.push_back(i);
        std::sort(idx.begin(), idx.end(), [&](int a, int b) { return baseP[a].s > baseP[b].s; });
      } else {
        for (int i = 0; i < baseNS; i++) if (baseP[i].g == g) idx.push_back(i);
        if (idx.empty()) for (int i = 0; i < baseNS; i++) idx.push_back(i);
      }
      if (sig >= baseP[idx.front()].s) { i0 = i1 = idx.front(); alpha = 0.f; return; }
      if (sig <= baseP[idx.back()].s) { i0 = i1 = idx.back(); alpha = 0.f; return; }
      for (size_t k = 0; k + 1 < idx.size(); k++) {
        float a = baseP[idx[k]].s, b = baseP[idx[k + 1]].s;
        if (sig <= a && sig >= b) { i0 = idx[k]; i1 = idx[k + 1]; alpha = (a > b) ? (a - sig) / (a - b) : 0.f; return; }
      }
      i0 = i1 = idx.back(); alpha = 0.f;
    };

    lat = randn(j.seed, 16 * hh * ww);
    if (lo) { xn = randn(j.seed + 1000, 16 * hh * ww); V t(16 * hh / 2 * ww / 2); crop(dct(lat, hh, ww, false), hh, ww, t, hh / 2, ww / 2); lat = dct(t, hh / 2, ww / 2, true); }
    memcpy(s->ctx, ctx.data(), sizeof s->ctx);
    memcpy(s->ctxv, ctxv.data(), sizeof s->ctxv);
    {
      Timer t{"SAMPLE"}; int cur = 0; V fstep(2 * D);
      // 고속 진짜 CFG (초반 고노이즈 3스텝 풀 CFG + 이후 격스텝 가이던스 델타 캐싱) + APG + 2차 다단계 DPM++ 2M 보간
      const int cfgEligible = (int)std::count_if(P.begin(), P.end(), [&](const St& st) { return !lo || st.g != 64; });
      V lastDelta, prevVel;
      bool hasDelta = false, hasPrevVel = false;
      float deltaDecay = 1.f, prevDs = 0.f;
      int cfgStepIdx = 0;

      for (int q = 0; q < NS; q++) {
        prog("SAMPLE", q + 1, NS); auto tt = clk::now();
        const int z = P[q].g == 64 ? hiRes : 0, fz = z ? 1 : 0, N = z == 2 ? 2400 : z == 1 ? 4096 : 1024;
        const int GH = s->gh[fz], GW = s->gw[fz], n = GH * GW, L = GW * 2, LH = GH * 2;
        if (cur != P[q].g) {
          rope(*s, s->rc, s->rs, N, GW, 0, 0, 0, &fil[fz]);
          cur = P[q].g;
          hasDelta = false;
          hasPrevVel = false;
        }
        if (P[q].e > 0) {
          float e = P[q].e; V X = xn; for (auto& v : X) v *= e;
          crop(dct(lat, hh / 2, ww / 2, false), hh / 2, ww / 2, X, hh, ww);
          lat = dct(X, hh, ww, true);
          float k = 2 / (1 + e); for (auto& v : lat) v *= k;
          hasDelta = false;
          hasPrevVel = false;
        }
        feat.resize((size_t)n * D); prev = lat;
        const float *sh = nullptr, *sl = nullptr;
        if (!resample) {
          memcpy(s->M, mods + (size_t)q * 28 * 9 * D, sizeof s->M);
          sh = &fm[q * 2 * D]; sl = sh + D;
        } else {
          int i0 = 0, i1 = 0; float a = 0.f; findPair(P[q].g, P[q].s, i0, i1, a);
          const float *m0 = mods + (size_t)i0 * 28 * 9 * D, *m1 = mods + (size_t)i1 * 28 * 9 * D;
          const size_t cnt = 28 * 9 * D;
          for (size_t k = 0; k < cnt; k++) s->M[k] = m0[k] * (1.f - a) + m1[k] * a;
          const float *f0 = &fm[i0 * 2 * D], *f1 = &fm[i1 * 2 * D];
          for (int k = 0; k < 2 * D; k++) fstep[k] = f0[k] * (1.f - a) + f1[k] * a;
          sh = fstep.data(); sl = fstep.data() + D;
        }
        float ds = P[q].sn - P[q].s;
        auto project = [&](V* outVel, bool saveFeat) {
          const H* Y = s->h[2];
          par(n, [&](int k) {
            const H* p = Y + (size_t)k * D; double u = 0, zz = 0;
            for (int o = 0; o < D; o++) u += p[o]; u /= D;
            for (int o = 0; o < D; o++) zz += (p[o] - u) * (p[o] - u);
            float r = 1 / std::sqrt(zz / D + 1e-6 / 64);
            float fbuf[D]; float* f = saveFeat ? &feat[k * D] : fbuf;
            for (int o = 0; o < D; o++) f[o] = float(p[o] - u) * r * (1 + sl[o]) + sh[o];
            int i = k / GW, jj = k % GW;
            for (int e = 0; e < 64; e++) {
              float v = 0; for (int o = 0; o < D; o++) v += fw[e * D + o] * f[o];
              int p1 = e / 32, p2 = e / 16 % 2, c = e % 16;
              size_t idx = (size_t)(c * LH + 2 * i + p1) * L + 2 * jj + p2;
              if (outVel) (*outVel)[idx] = v; else lat[idx] += v * ds;
            }
          });
        };
        double x = 0, y = 0;
        // 대안 A: 1차 패스 초반 3스텝 풀 CFG + 격스텝 델타 캐시, 2차 고해상도 패스도 재노이즈 직후 첫 스텝(e>0) 풀 CFG 1회 + 나머지 델타 캐시
        const bool isPass2Hi = lo && P[q].g == 64;
        const bool stepEligible = useCfg;
        const bool freshUncond = stepEligible && (
          (isPass2Hi && P[q].e > 0) ||
          (!isPass2Hi && (
            cfgStepIdx < 3 ||
            cfgEligible <= 4 ||
            (cfgEligible >= 6 && (cfgStepIdx - 2) % 2 == 0)
          ))
        );
        V vCur(lat.size());
        const char* modeTag = "cond";
        auto applyStepCondRb = [&]() {
          if (!ref) return;
          const float stepFrac = (NS > 1) ? ((float)q / (float)(NS - 1)) : 0.f;
          const float cutoff = 0.35f + 0.65f * refFid;
          if (refFid < 0.999f && stepFrac > cutoff) {
            const float lateDelta = std::log(std::max(0.05f, refFid));
            for (int g = 0; g < 4; g++) {
              for (int k = 0; k < NR; k++) {
                s->rb[g][k] = (condRb[g][k] <= -500.f) ? -1000.f : (condRb[g][k] + lateDelta);
              }
            }
          } else {
            memcpy(s->rb, condRb, sizeof s->rb);
          }
        };
        if (freshUncond) {
          V vc(lat.size()), vu(lat.size());
          applyStepCondRb();
          memcpy(s->ctx, ctx.data(), sizeof s->ctx); memcpy(s->ctxv, ctxv.data(), sizeof s->ctxv);
          embed(prev, L, N, GW, &fil[fz]); s->res = z; s->hold = z;
          x = call(0, GEN); y = call(1, GEN);
          project(&vc, true);
          if (ref) memcpy(s->rb, uncondRb, sizeof s->rb);
          memcpy(s->ctx, uctx.data(), sizeof s->ctx); memcpy(s->ctxv, uctx.data(), sizeof s->ctxv);
          embed(prev, L, N, GW, &fil[fz]); s->res = z; s->hold = lvl(q + 1);
          x += call(0, GEN); y += call(1, GEN);
          project(&vu, false);
          if (ref) memcpy(s->rb, condRb, sizeof s->rb);
          // APG (Adaptive Projected Guidance): 직교 성분(태그·화풍 방향)은 100% 보존, 평행 과포화 성분만 0.5배 완화
          lastDelta.resize(lat.size());
          double dotDvc = 0.0, normVc2 = 1e-8;
          for (size_t k = 0; k < lat.size(); k++) {
            double dk = (double)vc[k] - (double)vu[k];
            dotDvc += dk * (double)vc[k];
            normVc2 += (double)vc[k] * (double)vc[k];
          }
          const float proj = (j.cfg > 1.5f) ? (float)(dotDvc / normVc2) : 0.f;
          const float parScale = (j.cfg > 1.5f) ? 0.5f : 0.f;
          double sumG2 = 0.0;
          for (size_t k = 0; k < lat.size(); k++) {
            float dk = vc[k] - vu[k];
            float dApg = dk - parScale * proj * vc[k];
            lastDelta[k] = dApg;
            float g = vc[k] + (j.cfg - 1.f) * dApg;
            vCur[k] = g;
            sumG2 += (double)g * (double)g;
          }
          // 고 CFG(3.0~7.0)에서도 색 번짐/폭주를 막되 프롬프트 준수율을 해치지 않는 완만한 분산 리스케일 (대안 A)
          const double rmsVc = std::sqrt(normVc2 / lat.size());
          const double rmsG = std::sqrt(sumG2 / lat.size() + 1e-8);
          if (rmsG > rmsVc * 1.45) {
            const float target = (float)(rmsVc * 1.45);
            const float blend = 0.65f + 0.35f * (target / (float)rmsG);
            for (size_t k = 0; k < lat.size(); k++) vCur[k] *= blend;
          }
          hasDelta = true;
          deltaDecay = 1.f;
          modeTag = "cfg";
          cfgStepIdx++;
        } else if (stepEligible && hasDelta && lastDelta.size() == lat.size()) {
          applyStepCondRb();
          memcpy(s->ctx, ctx.data(), sizeof s->ctx); memcpy(s->ctxv, ctxv.data(), sizeof s->ctxv);
          embed(lat, L, N, GW, &fil[fz]); s->res = z; s->hold = lvl(q + 1);
          x = call(0, GEN); y = call(1, GEN);
          project(&vCur, true);
          deltaDecay *= 0.85f;
          const float wDelta = (j.cfg - 1.f) * deltaDecay;
          for (size_t k = 0; k < lat.size(); k++) vCur[k] += wDelta * lastDelta[k];
          modeTag = "cfg-cache";
          cfgStepIdx++;
        } else {
          applyStepCondRb();
          if (useCfg) { memcpy(s->ctx, ctx.data(), sizeof s->ctx); memcpy(s->ctxv, ctxv.data(), sizeof s->ctxv); }
          embed(lat, L, N, GW, &fil[fz]); s->res = z; s->hold = lvl(q + 1);
          x = call(0, GEN); y = call(1, GEN);
          project(&vCur, true);
          if (stepEligible) cfgStepIdx++;
        }

        // 2차 다단계 DPM++ 2M 보간 (마지막 0-수렴 스텝 제외, 추가 NPU 연산 0ms)
        const bool lastInPass = (q == NS - 1) || (q + 1 < NS && (P[q + 1].e > 0 || P[q + 1].g != P[q].g));
        if (hasPrevVel && !lastInPass && prevVel.size() == vCur.size() && std::fabs(prevDs) > 1e-6f) {
          const float r = std::clamp(ds / prevDs, 0.25f, 1.25f);
          const float c2 = 0.35f * r;
          for (size_t k = 0; k < lat.size(); k++) {
            lat[k] += ((1.f + c2) * vCur[k] - c2 * prevVel[k]) * ds;
          }
        } else {
          for (size_t k = 0; k < lat.size(); k++) lat[k] += vCur[k] * ds;
        }
        prevVel = std::move(vCur);
        prevDs = ds;
        hasPrevVel = true;

        for (float f : lat) if (!std::isfinite(f)) throw Fail{"INTERNAL", "계산 값이 깨졌습니다."};
        say("step %d/%d [%s] %.0f ms (npu %.0f + %.0f) avail %ld", q + 1, NS, modeTag, ms(tt), x, y, avail());
        if (q + 1 < NS) preview(P[q].s / ds, LH, L, q + 1);
      }
    }
    if (getenv("DUMP")) wr(w + "lat.bin", lat.data(), lat.size() * 4), wr(w + "feat.bin", feat.data(), feat.size() * 4), wr(w + "prev.bin", prev.data(), prev.size() * 4);

    prog("DECODE", 0, 0);
    {
      Timer t{"DECODE"};
      std::vector<unsigned char> px((size_t)IW * IH * 4);
      bool decoded = false;
      // 12GB+ 무오프로드: 가용 RAM이 충분하면 워커를 내리지 않고 headn.onnx 실행(상주 유지!)
      if (noOffload && avail() >= 450) {
        decoded = headNpu(px, /*keepSession=*/daemonMode);
      }
      if (!decoded) {
        if (daemonMode) {
          unloadAll();
          say("fallback freed avail %ld at %.0f ms", avail(), ms(t.t));
        } else {
          for (int i = 0; i < 2; i++) {
            if (pid[i] > 0) { s->op = QUIT; sem_post(&s->go[i]); waitpid(pid[i], nullptr, 0); pid[i] = 0; }
          }
          workersLoaded = false;
          say("freed avail %ld at %.0f ms cpuset %s", avail(), ms(t.t), slurp("/proc/self/cpuset").c_str());
        }
        if (!headNpu(px, /*keepSession=*/false)) headCpu(px, t.t);
      }
      wr(j.out, px.data(), px.size());
    }
    say("total %.1f s lowest avail %ld now %ld", ms(T0) / 1000, low.load(), avail());
  }
};

int main(int argc, char** a) {
  auto full = [](const char* p) { char b[PATH_MAX]; if (!realpath(p, b)) die(S("path ") + p); return S(b) + "/"; };
  if (argc < 4) die("usage: engine <models> <work> <job|--daemon>");
  d = full(a[1]);
  w = full(a[2]);
  const bool isDaemon = S(a[3]) == "--daemon";
  signal(SIGPIPE, SIG_IGN);
  s = (Shm*)mmap(nullptr, sizeof(Shm), PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
  for (auto& q : s->go) sem_init(&q, 1, 0);
  sem_init(&s->done, 1, 0);
  rdto(d + "freq.bin", s->freq, 67 * 4);
  for (int i = 0; i < 2; i++) {
    if (!(pid[i] = fork())) {
      prctl(PR_SET_PDEATHSIG, SIGKILL);
      if (getppid() == 1) _exit(6);
      close(0);
      worker(i, s, d);
    }
  }

  Engine eng;
  eng.daemonMode = isDaemon;
  guard(eng.noOffload);

  if (!isDaemon) {
    std::thread([] {
      S l;
      while (std::getline(std::cin, l) && l != "cancel") {}
      stopf = true; npu.lock(); settle(); say("@cancelled"); quit(0);
    }).detach();
    try {
      eng.run(readJob(a[3]));
      npu.lock(); say("@done"); quit(0);
    } catch (const Cancel&) {
      npu.lock(); settle(); say("@cancelled"); quit(0);
    } catch (const Fail& f) {
      fatal(f.code.c_str(), f.msg);
    } catch (const std::exception& x) {
      fatal("INTERNAL", S(x.what()).substr(0, 200));
    }
  }

  // 상주 데몬 모드: 표준 입력 명령(run <job> / cancel / unload / quit) 처리
  std::mutex qm;
  std::condition_variable qcv;
  std::deque<S> cmdQueue;
  std::thread([&] {
    S l;
    while (std::getline(std::cin, l)) {
      if (l == "cancel") {
        stopf = true;
      } else if (l == "quit") {
        stopf = true; exiting = true;
        { std::lock_guard<std::mutex> lk(qm); cmdQueue.push_back("quit"); }
        qcv.notify_all();
        return;
      } else if (l == "unload" || l.rfind("run ", 0) == 0) {
        { std::lock_guard<std::mutex> lk(qm); cmdQueue.push_back(l); }
        qcv.notify_all();
      }
    }
    // 표준 입력이 끊기면(앱 종료) 즉시 정리 후 종료
    stopf = true; exiting = true;
    { std::lock_guard<std::mutex> lk(qm); cmdQueue.push_back("quit"); }
    qcv.notify_all();
    usleep(500000);
    quit(0);
  }).detach();

  say("@ready %ld %d", memTotalMB(), eng.noOffload ? 1 : 0);

  for (;;) {
    S cmd;
    {
      std::unique_lock<std::mutex> lk(qm);
      qcv.wait(lk, [&] { return !cmdQueue.empty() || exiting.load(); });
      if (exiting.load() && cmdQueue.empty()) break;
      cmd = cmdQueue.front();
      cmdQueue.pop_front();
    }
    if (cmd == "quit") break;
    if (cmd == "unload") {
      eng.unloadAll();
      say("@unloaded");
      continue;
    }
    if (cmd.rfind("run ", 0) == 0) {
      stopf = false;
      s->fail = 0;
      S jobPath = cmd.substr(4);
      try {
        eng.run(readJob(jobPath));
        say("@done");
      } catch (const Cancel&) {
        { std::lock_guard<std::mutex> k(npu); settle(); }
        stopf = false;
        say("@cancelled");
      } catch (const Fail& f) {
        say("@fail %s %s", f.code.c_str(), f.msg.c_str());
        if (f.code == "LOW_MEMORY") eng.unloadAll();
      } catch (const std::exception& x) {
        say("@fail INTERNAL %s", S(x.what()).substr(0, 200).c_str());
      }
    }
  }
  quit(0);
}
