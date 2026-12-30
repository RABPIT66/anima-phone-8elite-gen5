// 선택 항목인 Kagami-24k (Redstonexs/kagami-24k) 이미지 태그 분석기.
// 사용법: libanima_kagami.so <model_prob.onnx> <selected_tags.csv> <rgb_file> [threshold]
// rgb_file 형식: int32 width, int32 height, width*height*3 RGB 바이트 (NpuBackend.writeRgb와 동일, 448x448 흰색 패딩 권장)
// 표준 출력: @tag <score>\t<category>\t<name> (확률 내림차순), 마지막에 @done 또는 @fail <메시지>
// 별도 프로세스로 실행되어 추론이 끝나면 모델 메모리(약 700MB+)를 OS에 즉시 반환한다.
#include "onnxruntime_cxx_api.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <numeric>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

struct TagRow {
  std::string name;
  int category = 0;
};

static std::vector<std::string> parseCsvLine(const std::string& line) {
  std::vector<std::string> out;
  std::string cur;
  bool inQuotes = false;
  for (size_t i = 0; i < line.size(); i++) {
    char c = line[i];
    if (inQuotes) {
      if (c == '"' && i + 1 < line.size() && line[i + 1] == '"') {
        cur.push_back('"');
        i++;
      } else if (c == '"') {
        inQuotes = false;
      } else {
        cur.push_back(c);
      }
    } else if (c == '"') {
      inQuotes = true;
    } else if (c == ',') {
      out.push_back(cur);
      cur.clear();
    } else if (c != '\r') {
      cur.push_back(c);
    }
  }
  out.push_back(cur);
  return out;
}

static std::vector<TagRow> readSelectedTags(const std::string& path) {
  std::ifstream f(path);
  if (!f) throw std::runtime_error("selected_tags.csv를 열 수 없습니다.");
  std::string headerLine;
  if (!std::getline(f, headerLine)) throw std::runtime_error("selected_tags.csv가 비어 있습니다.");
  // UTF-8 BOM 제거
  if (headerLine.size() >= 3 && (unsigned char)headerLine[0] == 0xEF &&
      (unsigned char)headerLine[1] == 0xBB && (unsigned char)headerLine[2] == 0xBF) {
    headerLine.erase(0, 3);
  }
  auto headers = parseCsvLine(headerLine);
  int nameCol = -1, catCol = -1;
  for (size_t i = 0; i < headers.size(); i++) {
    if (headers[i] == "name") nameCol = (int)i;
    else if (headers[i] == "category") catCol = (int)i;
  }
  if (nameCol < 0) throw std::runtime_error("selected_tags.csv에 name 열이 없습니다.");

  std::vector<TagRow> rows;
  std::string line;
  while (std::getline(f, line)) {
    if (line.empty()) continue;
    auto cols = parseCsvLine(line);
    if ((int)cols.size() <= nameCol || cols[nameCol].empty()) continue;
    TagRow r;
    r.name = cols[nameCol];
    if (catCol >= 0 && (int)cols.size() > catCol && !cols[catCol].empty()) {
      r.category = std::atoi(cols[catCol].c_str());
    }
    rows.push_back(std::move(r));
  }
  if (rows.empty()) throw std::runtime_error("selected_tags.csv에서 태그를 읽지 못했습니다.");
  return rows;
}

static void readRgb(const std::string& path, int& w, int& h, std::vector<uint8_t>& rgb) {
  FILE* f = fopen(path.c_str(), "rb");
  if (!f) throw std::runtime_error("입력 그림 파일을 열 수 없습니다.");
  int wh[2] = {0, 0};
  if (fread(wh, 4, 2, f) != 2 || wh[0] <= 0 || wh[1] <= 0 || wh[0] > 8192 || wh[1] > 8192) {
    fclose(f);
    throw std::runtime_error("입력 그림 크기가 올바르지 않습니다.");
  }
  w = wh[0];
  h = wh[1];
  rgb.resize((size_t)w * h * 3);
  if (fread(rgb.data(), 1, rgb.size(), f) != rgb.size()) {
    fclose(f);
    throw std::runtime_error("입력 그림 데이터를 끝까지 읽지 못했습니다.");
  }
  fclose(f);
}

// WorkbenchKagami24kTagger._prepare와 동일: 정사각형 흰색 패딩 + (v/255 - 0.5)/0.5 + BGR NCHW
static std::vector<float> prepareBgrNchw(int w, int h, const std::vector<uint8_t>& rgb, int side) {
  std::vector<float> out((size_t)3 * side * side, 1.0f); // 흰색 = (255/255 - 0.5)/0.5 = +1.0
  const float ratio = (float)side / (float)std::max(w, h);
  const int rw = std::max(1, (int)std::lround(w * ratio));
  const int rh = std::max(1, (int)std::lround(h * ratio));
  const int ox = (side - rw) / 2;
  const int oy = (side - rh) / 2;
  const size_t plane = (size_t)side * side;

  for (int y = 0; y < rh; y++) {
    const float sy = (y + 0.5f) * (float)h / (float)rh - 0.5f;
    const int y0 = std::clamp((int)std::floor(sy), 0, h - 1);
    const int y1 = std::clamp(y0 + 1, 0, h - 1);
    const float fy = std::clamp(sy - y0, 0.0f, 1.0f);
    for (int x = 0; x < rw; x++) {
      const float sx = (x + 0.5f) * (float)w / (float)rw - 0.5f;
      const int x0 = std::clamp((int)std::floor(sx), 0, w - 1);
      const int x1 = std::clamp(x0 + 1, 0, w - 1);
      const float fx = std::clamp(sx - x0, 0.0f, 1.0f);
      const uint8_t* p00 = &rgb[((size_t)y0 * w + x0) * 3];
      const uint8_t* p10 = &rgb[((size_t)y0 * w + x1) * 3];
      const uint8_t* p01 = &rgb[((size_t)y1 * w + x0) * 3];
      const uint8_t* p11 = &rgb[((size_t)y1 * w + x1) * 3];
      const size_t dst = (size_t)(oy + y) * side + (ox + x);
      for (int c = 0; c < 3; c++) {
        float top = p00[c] * (1.0f - fx) + p10[c] * fx;
        float bot = p01[c] * (1.0f - fx) + p11[c] * fx;
        float v = top * (1.0f - fy) + bot * fy;
        // RGB -> BGR: channel (2 - c)
        out[(size_t)(2 - c) * plane + dst] = (v / 255.0f - 0.5f) / 0.5f;
      }
    }
  }
  return out;
}

int main(int argc, char** argv) {
  if (argc < 4) {
    printf("@fail 인자가 부족합니다: model_prob.onnx selected_tags.csv input.rgb [threshold]\n");
    return 2;
  }
  try {
    const std::string modelPath = argv[1];
    const std::string tagsPath = argv[2];
    const std::string rgbPath = argv[3];
    const float threshold = argc >= 5 ? std::clamp((float)std::atof(argv[4]), 0.0f, 1.0f) : 0.22f;

    auto tags = readSelectedTags(tagsPath);
    int w = 0, h = 0;
    std::vector<uint8_t> rgb;
    readRgb(rgbPath, w, h, rgb);

    Ort::Env env(ORT_LOGGING_LEVEL_ERROR, "kagami");
    Ort::SessionOptions so;
    so.SetIntraOpNumThreads(4);
    so.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
    Ort::Session session(env, modelPath.c_str(), so);

    Ort::AllocatorWithDefaultOptions alloc;
    auto inName = session.GetInputNameAllocated(0, alloc);
    auto outName = session.GetOutputNameAllocated(0, alloc);
    auto inInfo = session.GetInputTypeInfo(0).GetTensorTypeAndShapeInfo();
    auto inShape = inInfo.GetShape();
    int side = 448;
    if (inShape.size() == 4 && inShape[2] > 0) side = (int)inShape[2];

    auto inputF32 = prepareBgrNchw(w, h, rgb, side);
    auto memInfo = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    int64_t dims[4] = {1, 3, side, side};

    std::vector<__fp16> inputF16;
    Ort::Value inputTensor{nullptr};
    if (inInfo.GetElementType() == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT16) {
      inputF16.resize(inputF32.size());
      for (size_t i = 0; i < inputF32.size(); i++) inputF16[i] = (__fp16)inputF32[i];
      inputTensor = Ort::Value::CreateTensor(
          memInfo, inputF16.data(), inputF16.size() * sizeof(__fp16), dims, 4, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT16);
    } else {
      inputTensor = Ort::Value::CreateTensor<float>(memInfo, inputF32.data(), inputF32.size(), dims, 4);
    }

    const char* inNames[] = {inName.get()};
    const char* outNames[] = {outName.get()};
    auto outputs = session.Run(Ort::RunOptions{nullptr}, inNames, &inputTensor, 1, outNames, 1);

    auto outInfo = outputs[0].GetTensorTypeAndShapeInfo();
    size_t count = outInfo.GetElementCount();
    if (count != tags.size()) {
      throw std::runtime_error("Kagami 모델 출력 크기와 selected_tags.csv의 태그 수가 다릅니다.");
    }

    std::vector<float> probs(count);
    if (outInfo.GetElementType() == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT16) {
      const __fp16* raw = static_cast<const __fp16*>(outputs[0].GetTensorRawData());
      for (size_t i = 0; i < count; i++) probs[i] = (float)raw[i];
    } else {
      const float* raw = outputs[0].GetTensorData<float>();
      std::memcpy(probs.data(), raw, count * sizeof(float));
    }

    std::vector<size_t> order;
    order.reserve(256);
    for (size_t i = 0; i < count; i++) {
      float p = probs[i];
      if (!std::isfinite(p) || p < 0.0f || p > 1.0f) {
        throw std::runtime_error("확률 출력 모델(model_prob.onnx)이 아닙니다.");
      }
      if (p >= threshold) order.push_back(i);
    }
    std::sort(order.begin(), order.end(), [&](size_t a, size_t b) { return probs[a] > probs[b]; });

    for (size_t idx : order) {
      printf("@tag %.6f\t%d\t%s\n", probs[idx], tags[idx].category, tags[idx].name.c_str());
    }
    printf("@done\n");
    fflush(stdout);
    return 0;
  } catch (const std::exception& e) {
    printf("@fail %s\n", e.what());
    fflush(stdout);
    return 1;
  }
}
