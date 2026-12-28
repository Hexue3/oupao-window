// Independent CPU OCR pipeline using ONNX Runtime (MIT) and OpenCV (Apache-2.0).
// Model preprocessing/CTC contract: Apache-2.0 PaddleOCR PP-OCRv6 tiny.
#include <jni.h>
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include "onnxruntime_c_api.h"
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <exception>
#include <limits>
#include <locale>
#include <memory>
#include <mutex>
#include <sstream>
#include <stdexcept>
#include <string>
#include <thread>
#include <time.h>
#include <vector>

// libomp's default affinity probing asserts on some heterogeneous Android kernels
// (__kmp_create_affinity_none_places). Static initializers may start OpenMP before
// JNI_OnLoad, so set the environment from an early library constructor as well.
__attribute__((constructor(101))) static void aicy_configure_openmp() {
    setenv("KMP_AFFINITY", "disabled", 1);
    setenv("KMP_INIT_AT_FORK", "FALSE", 1);
}

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM*, void*) {
    setenv("KMP_AFFINITY", "disabled", 1);
    setenv("KMP_INIT_AT_FORK", "FALSE", 1);
    __android_log_print(ANDROID_LOG_INFO, "OupaoOcr",
        "OpenMP env KMP_AFFINITY=%s KMP_INIT_AT_FORK=%s",
        getenv("KMP_AFFINITY") ? getenv("KMP_AFFINITY") : "(unset)",
        getenv("KMP_INIT_AT_FORK") ? getenv("KMP_INIT_AT_FORK") : "(unset)");
    return JNI_VERSION_1_6;
}

namespace {
using Quad = std::array<cv::Point2f, 4>;
constexpr int kMaxCandidates = 256;
// 640 (was 320): long lines lost characters at the 320 clamp (0/O eval CER 3.89% -> 2.84%).
constexpr int kMaxRecWidth = 640;
constexpr int kRecHeight = 48;
// The recognizer is exported with a dynamic width; bucket crops so ORT keeps a small,
// reusable set of shapes instead of one per text line.
constexpr int kRecWidthStep = 32;

void require(bool ok, const char* message) {
    if (!ok) throw std::runtime_error(message);
}
void checkDeadline(int64_t deadline) {
    timespec now{};
    require(clock_gettime(CLOCK_MONOTONIC, &now) == 0, "Cannot read monotonic clock");
    require(deadline > 0 && int64_t(now.tv_sec) * 1000000000LL + now.tv_nsec < deadline,
            "OCR deadline exceeded");
}
int64_t nowMs() {
    timespec now{};
    require(clock_gettime(CLOCK_MONOTONIC, &now) == 0, "Cannot read monotonic clock");
    return int64_t(now.tv_sec) * 1000 + now.tv_nsec / 1000000;
}
// Decode strict UTF-8 ourselves so supplementary-plane characters reach Java as surrogate pairs.
std::u16string utf16(const std::string& s) {
    std::u16string out;
    for (size_t i = 0; i < s.size();) {
        uint32_t cp = static_cast<unsigned char>(s[i++]);
        int continuation = 0;
        uint32_t minimum = 0;
        if (cp < 0x80) {}
        else if (cp >= 0xc2 && cp <= 0xdf) { cp &= 31; continuation = 1; minimum = 0x80; }
        else if (cp >= 0xe0 && cp <= 0xef) { cp &= 15; continuation = 2; minimum = 0x800; }
        else if (cp >= 0xf0 && cp <= 0xf4) { cp &= 7; continuation = 3; minimum = 0x10000; }
        else throw std::runtime_error("Invalid UTF-8 in OCR assets/result");
        for (int n = 0; n < continuation; ++n) {
            require(i < s.size(), "Truncated UTF-8");
            uint32_t b = static_cast<unsigned char>(s[i++]);
            require((b & 0xc0) == 0x80, "Invalid UTF-8 continuation");
            cp = (cp << 6) | (b & 63);
        }
        require(cp >= minimum && cp <= 0x10ffff && !(cp >= 0xd800 && cp <= 0xdfff),
                "Invalid Unicode codepoint");
        if (cp < 0x10000) out.push_back(static_cast<char16_t>(cp));
        else { cp -= 0x10000; out.push_back(char16_t(0xd800 + (cp >> 10)));
               out.push_back(char16_t(0xdc00 + (cp & 1023))); }
    }
    return out;
}
std::string readAsset(AAssetManager* assets, const char* name) {
    std::unique_ptr<AAsset, decltype(&AAsset_close)> asset(
        AAssetManager_open(assets, name, AASSET_MODE_BUFFER), AAsset_close);
    require(bool(asset), "Missing OCR asset");
    auto length = AAsset_getLength64(asset.get());
    require(length > 0 && length <= 64LL * 1024 * 1024, "Invalid OCR asset size");
    std::string bytes(size_t(length), '\0');
    size_t done = 0;
    while (done < bytes.size()) {
        int got = AAsset_read(asset.get(), bytes.data() + done, bytes.size() - done);
        require(got > 0, "Cannot read OCR asset");
        done += size_t(got);
    }
    return bytes;
}
struct Engine {
    const OrtApi* api = nullptr;
    OrtEnv* env = nullptr;
    OrtSession* det = nullptr;
    OrtSession* rec = nullptr;
    OrtMemoryInfo* memory = nullptr;
    std::vector<std::string> dict;

    explicit Engine(AAssetManager* assets) {
        api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
        require(api != nullptr, "ONNX Runtime API unavailable");
        // OpenCV's OpenMP backend aborts during affinity setup on this kernel; run its fast
        // paths serially. ONNX Runtime manages its own worker threads.
        cv::setNumThreads(0);
        check(api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "oupao_screen_ocr", &env), "ORT environment");
        check(api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &memory),
              "ORT memory info");
        det = createSession(assets, "ocr/det.ort", 4);
        rec = createSession(assets, "ocr/rec.ort", 1);
        loadDictionary(assets);
    }

    ~Engine() {
        if (det != nullptr) api->ReleaseSession(det);
        if (rec != nullptr) api->ReleaseSession(rec);
        if (memory != nullptr) api->ReleaseMemoryInfo(memory);
        if (env != nullptr) api->ReleaseEnv(env);
    }

    void check(OrtStatus* status, const char* what) {
        if (status == nullptr) return;
        std::string message = api->GetErrorMessage(status);
        api->ReleaseStatus(status);
        throw std::runtime_error(std::string(what) + ": " + message);
    }

    OrtSession* createSession(AAssetManager* assets, const char* name, int threads) {
        std::string model = readAsset(assets, name);
        OrtSessionOptions* options = nullptr;
        check(api->CreateSessionOptions(&options), "ORT session options");
        check(api->SetIntraOpNumThreads(options, threads), "ORT thread count");
        // The CPU arena keeps peak activation memory for the process lifetime. This process is
        // long-lived, so hand allocations back after each inference instead of caching the peak.
        check(api->DisableCpuMemArena(options), "ORT CPU arena");
        // BASIC avoids contrib fusions (e.g. FusedConv) that minimal/mobile builds omit.
        check(api->SetSessionGraphOptimizationLevel(options, ORT_ENABLE_BASIC), "ORT graph level");
        OrtSession* session = nullptr;
        check(api->CreateSessionFromArray(env, model.data(), model.size(), options, &session),
              name);
        api->ReleaseSessionOptions(options);
        return session;
    }

    void loadDictionary(AAssetManager* assets) {
        std::string bytes = readAsset(assets, "ocr/dict.txt");
        utf16(bytes);
        dict.emplace_back(); // CTC blank = 0.
        size_t start = 0;
        while (start < bytes.size()) {
            size_t end = bytes.find('\n', start);
            if (end == std::string::npos) end = bytes.size();
            std::string item = bytes.substr(start, end - start);
            if (!item.empty() && item.back() == '\r') item.pop_back();
            require(!item.empty(), "Empty entry in OCR dictionary");
            dict.push_back(std::move(item));
            start = end + 1;
        }
        dict.emplace_back(" "); // PaddleOCR use_space_char=true.
        // The class count comes from the dictionary so a model swap needs no code change.
        require(dict.size() >= 3, "OCR dictionary is too small");
    }

    /** Runs one float32 NCHW model and returns its output plus the original shape. */
    std::vector<float> run(OrtSession* session, std::vector<float>& input,
                           const int64_t* shape, size_t dims,
                           std::vector<int64_t>& outputShape) {
        OrtValue* value = nullptr;
        check(api->CreateTensorWithDataAsOrtValue(memory, input.data(),
                  input.size() * sizeof(float), shape, dims,
                  ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &value), "ORT input tensor");
        const char* inputNames[] = {"x"};
        const char* outputNames[] = {"fetch_name_0"};
        OrtValue* output = nullptr;
        OrtStatus* status = api->Run(session, nullptr, inputNames, &value, 1,
                                     outputNames, 1, &output);
        api->ReleaseValue(value);
        check(status, "ORT inference");
        OrtTensorTypeAndShapeInfo* info = nullptr;
        check(api->GetTensorTypeAndShape(output, &info), "ORT output info");
        size_t count = 0;
        check(api->GetDimensionsCount(info, &count), "ORT output dims");
        outputShape.resize(count);
        check(api->GetDimensions(info, outputShape.data(), count), "ORT output shape");
        size_t total = 1;
        for (int64_t dimension : outputShape) total *= size_t(dimension);
        float* data = nullptr;
        check(api->GetTensorMutableData(output, reinterpret_cast<void**>(&data)),
              "ORT output data");
        std::vector<float> result(data, data + total);
        api->ReleaseTensorTypeAndShapeInfo(info);
        api->ReleaseValue(output);
        return result;
    }
};
std::mutex engineMutex;
std::unique_ptr<Engine> engine;

class Pixels {
    JNIEnv* env_;
    jobject bitmap_;
public:
    void* data = nullptr;
    Pixels(JNIEnv* env, jobject bitmap) : env_(env), bitmap_(bitmap) {
        require(AndroidBitmap_lockPixels(env, bitmap, &data) == ANDROID_BITMAP_RESULT_SUCCESS,
                "Cannot lock Bitmap pixels");
        // Even an anomalous null address after a successful lock must be unlocked.
        if (!data) { AndroidBitmap_unlockPixels(env_, bitmap_); throw std::runtime_error("Null Bitmap pixels"); }
    }
    ~Pixels() { AndroidBitmap_unlockPixels(env_, bitmap_); }
    Pixels(const Pixels&) = delete;
    Pixels& operator=(const Pixels&) = delete;
};
/** Locks the software bitmap and exposes it as a read-only RGBA view; no full-frame copy. */
cv::Mat bitmapRgba(JNIEnv* env, jobject bitmap, std::unique_ptr<Pixels>& lock) {
    AndroidBitmapInfo info{};
    require(bitmap && AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS,
            "Cannot inspect Bitmap");
    require(info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && info.width > 0 && info.height > 0
            && info.width <= 16384 && info.height <= 16384
            && uint64_t(info.width) * info.height <= 32ULL * 1024 * 1024
            && uint64_t(info.stride) >= uint64_t(info.width) * 4,
            "Expected software ARGB_8888 Bitmap within 32 megapixels");
    lock = std::make_unique<Pixels>(env, bitmap);
    return cv::Mat(int(info.height), int(info.width), CV_8UC4, lock->data, info.stride);
}
Quad orderedQuad(const cv::RotatedRect& rect) {
    Quad q;
    rect.points(q.data());
    cv::Point2f center = rect.center;
    std::sort(q.begin(), q.end(), [center](const auto& a, const auto& b) {
        return std::atan2(a.y - center.y, a.x - center.x) < std::atan2(b.y - center.y, b.x - center.x);
    });
    auto first = std::min_element(q.begin(), q.end(), [](const auto& a, const auto& b) {
        return a.x + a.y < b.x + b.y;
    });
    std::rotate(q.begin(), first, q.end());
    return q;
}
float distance(const cv::Point2f& a, const cv::Point2f& b) { return float(cv::norm(a - b)); }
float contourScore(const cv::Mat& probabilities, const std::vector<cv::Point>& contour) {
    cv::Rect bounds = cv::boundingRect(contour) & cv::Rect(0, 0, probabilities.cols, probabilities.rows);
    if (bounds.empty()) return 0;
    std::vector<cv::Point> local;
    local.reserve(contour.size());
    for (auto p : contour) local.push_back(p - bounds.tl());
    cv::Mat mask(bounds.size(), CV_8UC1, cv::Scalar(0));
    cv::fillPoly(mask, std::vector<std::vector<cv::Point>>{local}, cv::Scalar(255));
    return float(cv::mean(probabilities(bounds), mask)[0]);
}
/** Packs an RGBA image as BGR NCHW floats with the detector's ImageNet normalization. */
void packDetection(const cv::Mat& rgba, std::vector<float>& out) {
    const int w = rgba.cols;
    const int h = rgba.rows;
    out.resize(size_t(3) * w * h);
    for (int y = 0; y < h; ++y) {
        const uchar* row = rgba.ptr<uchar>(y);
        float* b = out.data() + size_t(y) * w;
        float* g = b + size_t(w) * h;
        float* r = g + size_t(w) * h;
        for (int x = 0; x < w; ++x) {
            const uchar* pixel = row + size_t(x) * 4;
            b[x] = (float(pixel[2]) - 123.675f) / 58.395f;
            g[x] = (float(pixel[1]) - 116.28f) / 57.12f;
            r[x] = (float(pixel[0]) - 103.53f) / 57.375f;
        }
    }
}

/** Packs the padded recognition crop with PaddleOCR's (x / 127.5 - 1) normalization. */
void packRecognition(const cv::Mat& rgba, std::vector<float>& out) {
    const int w = rgba.cols;
    const int h = rgba.rows;
    out.resize(size_t(3) * w * h);
    for (int y = 0; y < h; ++y) {
        const uchar* row = rgba.ptr<uchar>(y);
        float* b = out.data() + size_t(y) * w;
        float* g = b + size_t(w) * h;
        float* r = g + size_t(w) * h;
        for (int x = 0; x < w; ++x) {
            const uchar* pixel = row + size_t(x) * 4;
            b[x] = (float(pixel[2]) - 127.5f) / 127.5f;
            g[x] = (float(pixel[1]) - 127.5f) / 127.5f;
            r[x] = (float(pixel[0]) - 127.5f) / 127.5f;
        }
    }
}

struct Candidate { Quad corners; float detectorScore; };

// Detector sometimes misses a thin leading '1' on a phone-number line (its probability there
// can be 0). For a pure 7..12 digit line, retry with the box widened horizontally; accept only
// when the new text contains the old one (that recovers 3271840901 -> 13271840901).
bool isShortDigitText(const std::string& text) {
    if (text.size() < 7 || text.size() > 12) return false;
    for (unsigned char c : text) if (c < '0' || c > '9') return false;
    return true;
}
void padQuadHorizontally(Quad& q, float pad) {
    float cx = (q[0].x + q[1].x + q[2].x + q[3].x) / 4;
    for (auto& p : q) p.x += p.x < cx ? -pad : pad;
}
std::vector<Candidate> detect(Engine& e, const cv::Mat& rgba, int64_t deadline) {
    checkDeadline(deadline);
// Preserve aspect ratio; short side targets 736 while the long side never exceeds 1600.
// Do not lower to 640: on 1216x2640 screens the detection box shrank and clipped the leading
// digit of a phone number (13271840901 -> 3271840901). 736 is the safe value.
const float scale = std::min(736.f / std::min(rgba.cols, rgba.rows),
                                 1600.f / std::max(rgba.cols, rgba.rows));
    int w = std::max(1, int(std::lround(rgba.cols * scale)));
    int h = std::max(1, int(std::lround(rgba.rows * scale)));
    cv::Mat resized, padded;
    cv::resize(rgba, resized, cv::Size(w, h), 0, 0, cv::INTER_LINEAR);
    cv::copyMakeBorder(resized, padded, 0, (32 - h % 32) % 32, 0, (32 - w % 32) % 32,
                       cv::BORDER_CONSTANT, cv::Scalar(114, 114, 114));
    std::vector<float> input;
    packDetection(padded, input);
    int64_t shape[4] = {1, 3, padded.rows, padded.cols};
    std::vector<int64_t> outputShape;
    std::vector<float> output = e.run(e.det, input, shape, 4, outputShape);
    checkDeadline(deadline);
    require(outputShape.size() == 4 && outputShape[0] == 1 && outputShape[1] == 1
            && outputShape[2] == padded.rows && outputShape[3] == padded.cols,
            "Unexpected detector output dimensions");
    cv::Mat probabilities(int(outputShape[2]), int(outputShape[3]), CV_32FC1, output.data());
    require(cv::checkRange(probabilities, true, nullptr, -0.0001, 1.0001),
            "Invalid detector probabilities");
    cv::Mat binary;
    cv::compare(probabilities(cv::Rect(0, 0, w, h)), .3, binary, cv::CMP_GT);
    std::vector<std::vector<cv::Point>> contours;
    cv::findContours(binary, contours, cv::RETR_LIST, cv::CHAIN_APPROX_SIMPLE);
    require(contours.size() <= 4096, "Detector contour budget exceeded");
    std::vector<Candidate> candidates;
    for (const auto& contour : contours) {
        checkDeadline(deadline);
        if (contour.size() < 3) continue;
        cv::RotatedRect box = cv::minAreaRect(contour);
        if (std::min(box.size.width, box.size.height) < 3) continue;
        float score = contourScore(probabilities, contour);
        if (score < .6f) continue;
        double perimeter = cv::arcLength(contour, true);
        double area = std::abs(cv::contourArea(contour));
        if (perimeter <= 0 || area <= 0) continue;
        // DB unclip distance area * 1.5 / perimeter. Offset the min-area rectangle's
        // four sides by this distance; no third-party polygon-offset implementation.
        float offset = float(area * 1.5 / perimeter);
        box.size.width += 2 * offset;
        box.size.height += 2 * offset;
        Quad q = orderedQuad(box);
        for (auto& p : q) {
            p.x = std::clamp(p.x * rgba.cols / w, 0.f, float(rgba.cols));
            p.y = std::clamp(p.y * rgba.rows / h, 0.f, float(rgba.rows));
        }
        if (distance(q[0], q[1]) < 2 || distance(q[0], q[3]) < 2) continue;
        candidates.push_back({q, score});
        require(candidates.size() <= kMaxCandidates, "OCR line budget exceeded");
    }
    return candidates;
}
struct Symbol { std::string text; Quad corners; float confidence; };
struct Line { std::string text; Quad corners; float confidence; std::vector<Symbol> symbols; };
Quad mapSpan(const cv::Mat& inverse, float left, float right, int width) {
    std::vector<cv::Point2f> points = {{left * width, 0}, {right * width, 0},
        {right * width, float(kRecHeight)}, {left * width, float(kRecHeight)}};
    std::vector<cv::Point2f> mapped;
    cv::perspectiveTransform(points, mapped, inverse);
    return {mapped[0], mapped[1], mapped[2], mapped[3]};
}
Line recognizeLine(Engine& e, const cv::Mat& rgba, const Candidate& candidate, int64_t deadline) {
    checkDeadline(deadline);
    Quad q = candidate.corners;
    float width = std::max(distance(q[0], q[1]), distance(q[3], q[2]));
    float height = std::max(distance(q[0], q[3]), distance(q[1], q[2]));
    if (height > width * 1.5f) {
        // A clockwise vertical source becomes a horizontal recognition crop. The
        // inverse perspective matrix below includes this rotation for every glyph.
        std::rotate(q.begin(), q.begin() + 1, q.end());
        std::swap(width, height);
    }
    require(width > 0 && height > 0, "Degenerate OCR crop");
    // The recognizer takes a dynamic width; long lines are compressed to 320 and short lines
    // are padded up to the next 32-pixel bucket, matching PaddleOCR's RecResizeImg.
    int cropWidth = std::max(16, int(std::ceil(kRecHeight * width / height)));
    cropWidth = std::min(cropWidth, kMaxRecWidth);
    const int recWidth = std::min(kMaxRecWidth,
                                  ((cropWidth + kRecWidthStep - 1) / kRecWidthStep) * kRecWidthStep);
    Quad target = {cv::Point2f(0, 0), cv::Point2f(float(cropWidth), 0),
                   cv::Point2f(float(cropWidth), kRecHeight), cv::Point2f(0, kRecHeight)};
    cv::Mat forward = cv::getPerspectiveTransform(q.data(), target.data());
    cv::Mat inverse;
    require(cv::invert(forward, inverse) != 0, "Non-invertible OCR perspective transform");
    cv::Mat crop;
    cv::warpPerspective(rgba, crop, forward, cv::Size(cropWidth, kRecHeight), cv::INTER_LINEAR,
                        cv::BORDER_REPLICATE);
    cv::Mat padded;
    if (cropWidth < recWidth) {
        cv::copyMakeBorder(crop, padded, 0, 0, 0, recWidth - cropWidth,
                           cv::BORDER_CONSTANT, cv::Scalar(127, 127, 127));
    } else {
        padded = crop;
    }
    std::vector<float> input;
    packRecognition(padded, input);
    int64_t shape[4] = {1, 3, kRecHeight, recWidth};
    std::vector<int64_t> outputShape;
    std::vector<float> output = e.run(e.rec, input, shape, 4, outputShape);
    checkDeadline(deadline);
    const int steps = outputShape.size() == 3 ? int(outputShape[1]) : 0;
    const int classes = outputShape.size() == 3 ? int(outputShape[2]) : 0;
    require(outputShape.size() == 3 && outputShape[0] == 1 && classes == int(e.dict.size())
            && steps > 0 && steps <= 1024, "Recognizer output/dictionary mismatch");
    struct Run { int id, first, last; float probability; };
    std::vector<Run> runs;
    int previous = 0;
    for (int t = 0; t < steps; ++t) {
        const float* row = output.data() + size_t(t) * classes;
        int best = 0;
        float sum = 0;
        for (int id = 0; id < classes; ++id) {
            require(std::isfinite(row[id]) && row[id] >= -.01f && row[id] <= 1.01f,
                    "Invalid recognizer probabilities");
            sum += row[id];
            if (row[id] > row[best]) best = id;
        }
        // INT8 softmax rows are approximate and may sum below 1; decode by argmax and
        // normalise the confidence instead of rejecting the row.
        require(std::isfinite(sum) && sum > .1f, "Invalid recognizer probabilities");
        const float probability = std::min(1.f, row[best] / sum);
        if (best != 0) {
            if (best == previous) { runs.back().last = t; runs.back().probability = std::max(runs.back().probability, probability); }
            else runs.push_back({best, t, t, probability});
        }
        previous = best; // A blank resets the repeat guard, so e.g. 浜轰汉 survives CTC.
    }
    Line line{"", q, 0.f, {}};
    for (size_t i = 0; i < runs.size(); ++i) {
        const auto& run = runs[i];
        // Midpoints between activation runs account for CTC blank gaps and unequal glyph widths.
        float left = i == 0 ? 0.f : .5f * (runs[i - 1].last + 1 + run.first) / steps;
        float right = i + 1 == runs.size() ? 1.f : .5f * (run.last + 1 + runs[i + 1].first) / steps;
        line.symbols.push_back({e.dict[run.id], mapSpan(inverse, left, right, cropWidth), run.probability});
        line.text += e.dict[run.id];
        line.confidence += run.probability;
    }
    if (!runs.empty()) line.confidence /= float(runs.size());
    return line;
}
std::string quoted(const std::string& s) {
    std::string out = "\"";
    const char hex[] = "0123456789abcdef";
    for (unsigned char c : s) {
        if (c == '"' || c == '\\') { out += '\\'; out += char(c); }
        else if (c < 32) { out += "\\u00"; out += hex[c >> 4]; out += hex[c & 15]; }
        else out += char(c);
    }
    return out + '"';
}
void geometry(std::ostringstream& out, const Quad& q, int width, int height) {
    std::array<cv::Point, 4> bounded;
    int left = width, top = height, right = 0, bottom = 0;
    for (size_t i = 0; i < 4; ++i) {
        require(std::isfinite(q[i].x) && std::isfinite(q[i].y), "Non-finite OCR geometry");
        bounded[i] = {int(std::lround(std::clamp(q[i].x, 0.f, float(width)))),
                      int(std::lround(std::clamp(q[i].y, 0.f, float(height))))};
        left = std::min(left, bounded[i].x); top = std::min(top, bounded[i].y);
        right = std::max(right, bounded[i].x); bottom = std::max(bottom, bounded[i].y);
    }
    out << "\"rect\":[" << left << ',' << top << ',' << right << ',' << bottom << "],\"corners\":[";
    for (int i = 0; i < 4; ++i) {
        if (i) out << ',';
        out << '[' << bounded[i].x << ',' << bounded[i].y << ']';
    }
    out << ']';
}
void readingOrder(std::vector<Line>& lines) {
    // q[0] -> q[1] follows the rectified crop's recognition direction. Project
    // onto that direction and its clockwise normal before building rows: for a
    // clockwise 90-degree page this orders columns right-to-left, not by top y.
    cv::Point2f along(0, 0);
    for (const auto& line : lines) along += line.corners[1] - line.corners[0];
    float length = std::hypot(along.x, along.y);
    along = length > 0 ? along * (1.f / length) : cv::Point2f(1, 0);
    const cv::Point2f across(-along.y, along.x);
    auto minimum = [](const Quad& q, const cv::Point2f& axis) {
        float value = q[0].dot(axis);
        for (auto p : q) value = std::min(value, p.dot(axis));
        return value;
    };
    auto maximum = [](const Quad& q, const cv::Point2f& axis) {
        float value = q[0].dot(axis);
        for (auto p : q) value = std::max(value, p.dot(axis));
        return value;
    };
    // Build rows explicitly: a tolerance comparator inside std::sort is not transitive.
    std::stable_sort(lines.begin(), lines.end(), [&](const Line& a, const Line& b) {
        float ay = minimum(a.corners, across), by = minimum(b.corners, across);
        return ay != by ? ay < by : minimum(a.corners, along) < minimum(b.corners, along);
    });
    for (size_t start = 0; start < lines.size();) {
        size_t end = start + 1;
        float top = minimum(lines[start].corners, across), bottom = maximum(lines[start].corners, across);
        while (end < lines.size()) {
            float nt = minimum(lines[end].corners, across), nb = maximum(lines[end].corners, across);
            float overlap = std::min(bottom, nb) - std::max(top, nt);
            if (overlap < .5f * std::min(bottom - top, nb - nt)) break;
            ++end;
        }
        std::stable_sort(lines.begin() + start, lines.begin() + end, [&](const Line& a, const Line& b) {
            return minimum(a.corners, along) < minimum(b.corners, along);
        });
        start = end;
    }
}
std::string json(const std::vector<Line>& lines, int width, int height) {
    std::ostringstream out;
    out.imbue(std::locale::classic());
    out.precision(7);
    out << '[';
    for (size_t i = 0; i < lines.size(); ++i) {
        if (i) out << ',';
        const auto& line = lines[i];
        out << "{\"text\":" << quoted(line.text) << ',';
        geometry(out, line.corners, width, height);
        out << ",\"confidence\":" << line.confidence << ",\"elements\":[{\"text\":" << quoted(line.text) << ',';
        geometry(out, line.corners, width, height);
        out << ",\"confidence\":" << line.confidence << ",\"symbols\":[";
        for (size_t n = 0; n < line.symbols.size(); ++n) {
            if (n) out << ',';
            const auto& symbol = line.symbols[n];
            out << "{\"text\":" << quoted(symbol.text) << ',';
            geometry(out, symbol.corners, width, height);
            out << ",\"confidence\":" << symbol.confidence << ",\"geometrySource\":\"ctc_alignment\"}";
        }
        out << "]}]}";
    }
    out << ']';
    return out.str();
}
void throwIo(JNIEnv* env, const char* message) {
    if (env->ExceptionCheck()) return;
    jclass type = env->FindClass("java/io/IOException");
    if (type) { env->ThrowNew(type, message); env->DeleteLocalRef(type); }
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_oupao_wiz_ocrkit_NativeOcr_recognize(JNIEnv* env, jclass, jobject bitmap,
                                             jobject assetManager, jlong deadline) {
    try {
        std::unique_lock<std::mutex> lock(engineMutex, std::try_to_lock);
        require(lock.owns_lock(), "Native OCR is busy");
        checkDeadline(deadline);
        require(assetManager != nullptr, "Missing AssetManager");
        AAssetManager* assets = AAssetManager_fromJava(env, assetManager);
        require(assets != nullptr, "Invalid AssetManager");
        // The lock lives for the whole call; detection and recognition read the bitmap directly
        // instead of copying a full-frame RGB image.
        std::unique_ptr<Pixels> pixels;
        cv::Mat rgba = bitmapRgba(env, bitmap, pixels);
        if (!engine) engine = std::make_unique<Engine>(assets);
        checkDeadline(deadline);
        int64_t startedMs = nowMs();
        auto candidates = detect(*engine, rgba, deadline);
        int64_t detectedMs = nowMs();
        // Recognition dominates (about 20 ms per box); run independent boxes in parallel, each
        // extractor with a single ncnn worker. Results keep the detector's index order.
        std::vector<Line> recognized(candidates.size());
        std::vector<char> hasText(candidates.size(), 0);
        std::atomic<size_t> nextIndex{0};
        std::exception_ptr failure;
        std::mutex failureMutex;
        const int workers = std::min<int>(4, std::max<size_t>(1, candidates.size()));
        std::vector<std::thread> pool;
        for (int worker = 0; worker < workers; ++worker) {
            pool.emplace_back([&]() {
                try {
                    while (true) {
                        size_t index = nextIndex.fetch_add(1);
                        if (index >= candidates.size()) break;
                        checkDeadline(deadline);
                        auto line = recognizeLine(*engine, rgba, candidates[index], deadline);
                        if (isShortDigitText(line.text)) {
                            Candidate widened = candidates[index];
                            padQuadHorizontally(widened.corners, 14.f);
                            Line retry = recognizeLine(*engine, rgba, widened, deadline);
                            if (retry.text != line.text &&
                                retry.text.find(line.text) != std::string::npos)
                                line = std::move(retry);
                        }
                        if (!line.text.empty()) {
                            recognized[index] = std::move(line);
                            hasText[index] = 1;
                        }
                    }
                } catch (...) {
                    std::lock_guard<std::mutex> guard(failureMutex);
                    if (!failure) failure = std::current_exception();
                }
            });
        }
        for (auto& thread : pool) thread.join();
        if (failure) std::rethrow_exception(failure);
        std::vector<Line> lines;
        for (size_t index = 0; index < recognized.size(); ++index) {
            if (hasText[index]) lines.push_back(std::move(recognized[index]));
        }
        __android_log_print(ANDROID_LOG_INFO, "OupaoOcr",
                            "OCR stages det=%lldms rec=%lldms boxes=%lld workers=%d",
                            (long long)(detectedMs - startedMs),
                            (long long)(nowMs() - detectedMs),
                            (long long)candidates.size(), workers);
        readingOrder(lines);
        std::u16string result = utf16(json(lines, rgba.cols, rgba.rows));
        checkDeadline(deadline);
        require(result.size() <= size_t(std::numeric_limits<jsize>::max()), "OCR result exceeds JNI limit");
        return env->NewString(reinterpret_cast<const jchar*>(result.data()), jsize(result.size()));
    } catch (const std::bad_alloc&) {
        throwIo(env, "OCR memory allocation failed");
    } catch (const std::exception& error) {
        // All exception messages produced here are ASCII; result text never uses NewStringUTF.
        throwIo(env, error.what());
    } catch (...) {
        throwIo(env, "Unknown native OCR failure");
    }
    return nullptr;
}
