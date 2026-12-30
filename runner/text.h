// 프롬프트 → 조건(512×1024). 토크나이저 → Qwen3(CPU int8) → 어댑터 → T5 가중치 곱 → 0 채우기.
// 부정 프롬프트(NegPip)는 comfyui-kludge negpip.py(MIT) 규칙을 따른다.
// 12GB+ 무오프로드 모드에서는 TextCache에 te8.onnx·ad8.onnx와 mmap 임베딩을 상주시켜 연속 생성 시 텍스트 인코딩 로딩(약 0.9~1.2초)을 생략한다.
#pragma once
#include "onnxruntime_cxx_api.h"
#include "tok.h"
#include <malloc.h>

struct TextInfo { size_t q, t; bool cut; double load, run; size_t neg; };

struct TextCache {
  std::string dir;
  Ort::Env env{ORT_LOGGING_LEVEL_ERROR, "t"};
  std::unique_ptr<Ort::Session> te, ad;
  const char *tokM = nullptr, *qEmb = nullptr, *tEmb = nullptr;
  size_t tokSz = 0, qSz = 0, tSz = 0;

  void release() {
    te.reset();
    ad.reset();
    if (tokM) { munmap((void*)tokM, tokSz); tokM = nullptr; tokSz = 0; }
    if (qEmb) { munmap((void*)qEmb, qSz); qEmb = nullptr; qSz = 0; }
    if (tEmb) { munmap((void*)tEmb, tSz); tEmb = nullptr; tSz = 0; }
    dir.clear();
    mallopt(M_PURGE, 0);
  }
  ~TextCache() { release(); }
};

static TextInfo encodeText(
    const std::string& d,
    const std::string& prompt,
    float* ctx,
    int threads = 4,
    bool pack = true,
    float* ctxv = nullptr,
    const std::string& negative = "",
    float strength = 1,
    TextCache* cache = nullptr) {
  using I = std::vector<int64_t>;
  if (cache && cache->dir != d) {
    cache->release();
    cache->dir = d;
  }
  const char* m = nullptr;
  size_t z = 0;
  if (cache) {
    if (!cache->tokM) cache->tokM = mapf(d + "tok.bin", &cache->tokSz);
    m = cache->tokM;
    z = cache->tokSz;
  } else {
    m = mapf(d + "tok.bin", &z);
  }
  if (!Tok::valid(m, z)) die("tok.bin");
  Tok tk(m);
  Tokens k = tk(prompt), kn;
  size_t nn = 0;
  if (ctxv && negative.size()) {
    kn = tk(negative);
    for (size_t i = 0; i < kn.t.size(); i++) {
      if (kn.t[i] > 1) k.t.push_back(kn.t[i]), k.w.push_back(kn.w[i] * -strength), nn++;
    }
  }
  if (!cache) munmap((void*)m, z);
  std::vector<I*> qs{&k.q};
  if (nn) qs.push_back(&kn.q);
  TextInfo r{k.q.size() + (nn ? kn.q.size() : 0), k.t.size(), k.t.size() > 512, 0, 0, nn};
  if (r.cut) k.t.resize(512), k.w.resize(512);

  auto mi = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
  std::unique_ptr<Ort::Env> localEnv;
  Ort::Env& env = cache ? cache->env : *(localEnv = std::make_unique<Ort::Env>(ORT_LOGGING_LEVEL_ERROR, "t"));
  const int64_t nq = r.q, nt = k.t.size();

  auto go = [&](const char* model, const char* ef, int n, const std::vector<I*>& ids, std::vector<const char*> in,
                std::unique_ptr<Ort::Session>* cachedSess, const char** cachedEmb, size_t* cachedEmbSz, auto first) {
    std::vector<float> out;
    std::unique_ptr<Ort::Session> localSess;
    std::unique_ptr<Ort::Session>& sp = cachedSess ? *cachedSess : localSess;
    const char* e = nullptr;
    size_t es = 0;
    if (cachedEmb) {
      if (!*cachedEmb) *cachedEmb = mapf(d + ef, cachedEmbSz);
      e = *cachedEmb;
      es = *cachedEmbSz;
    } else {
      e = mapf(d + ef, &es);
    }
    for (I* idp : ids) {
      I& id = *idp;
      std::vector<float> x(id.size() * 1024);
      const float* s = (const float*)e;
      const int8_t* q = (const int8_t*)e + (size_t)n * 4;
      for (size_t i = 0; i < id.size(); i++)
        for (int j = 0; j < 1024; j++)
          x[i * 1024 + j] = q[(size_t)id[i] * 1024 + j] * s[id[i]];
      auto t = clk::now();
      if (!sp) {
        Ort::SessionOptions so;
        so.SetIntraOpNumThreads(threads);
        so.DisableMemPattern();
        so.DisableCpuMemArena();
        if (!pack) so.AddConfigEntry("session.disable_prepacking", "1");
        sp = std::make_unique<Ort::Session>(env, (d + model).c_str(), so);
      }
      Ort::Session& ss = *sp;
      r.load += ms(t);
      t = clk::now();
      int64_t L = id.size(), s2[] = {1, L}, s3[] = {1, L, 1024};
      std::vector<Ort::Value> v;
      first(v, s2, id);
      v.push_back(Ort::Value::CreateTensor(mi, x.data(), x.size(), s3, 3));
      Ort::AllocatorWithDefaultOptions al;
      std::string on = ss.GetOutputNameAllocated(0, al).get();
      const char* o[] = {on.c_str()};
      auto y = ss.Run(Ort::RunOptions{nullptr}, in.data(), v.data(), v.size(), o, 1);
      const float* p = y[0].template GetTensorData<float>();
      out.insert(out.end(), p, p + L * 1024);
      r.run += ms(t);
    }
    if (!cachedEmb) munmap((void*)e, es);
    return out;
  };

  I mask(std::max(k.q.size(), kn.q.size()), 1);
  int64_t sh[] = {1, nq, 1024};
  auto h = go(
      "te8.onnx", "qwen_emb.bin", 151936, qs, {"input_ids", "attention_mask", "emb"},
      cache ? &cache->te : nullptr, cache ? &cache->qEmb : nullptr, cache ? &cache->qSz : nullptr,
      [&](auto& v, int64_t* s2, I& id) {
        v.push_back(Ort::Value::CreateTensor(mi, id.data(), id.size(), s2, 2));
        v.push_back(Ort::Value::CreateTensor(mi, mask.data(), id.size(), s2, 2));
      });
  auto c = go(
      "ad8.onnx", "t5_emb.bin", 32128, {&k.t}, {"qwen_hidden_states", "t5_input_ids", "emb"},
      cache ? &cache->ad : nullptr, cache ? &cache->tEmb : nullptr, cache ? &cache->tSz : nullptr,
      [&](auto& v, int64_t* s2, I&) {
        v.push_back(Ort::Value::CreateTensor(mi, h.data(), h.size(), sh, 3));
        v.push_back(Ort::Value::CreateTensor(mi, k.t.data(), nt, s2, 2));
      });
  memset(ctx, 0, 512 * 1024 * 4);
  if (ctxv) memset(ctxv, 0, 512 * 1024 * 4);
  for (int64_t i = 0; i < nt; i++) {
    for (int j = 0; j < 1024; j++) {
      float y = c[i * 1024 + j];
      ctx[i * 1024 + j] = y * (ctxv ? std::fabs(k.w[i]) : k.w[i]);
      if (ctxv) ctxv[i * 1024 + j] = y * k.w[i];
    }
  }
  return r;
}
