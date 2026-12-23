#include "FontPick.hpp"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <dirent.h>
#include <filesystem>
#include <mutex>
#include <string>

#include "stb_truetype.h"   // 仅取声明，实现体在 WorldMesh.cpp / WorldDraw.cpp

namespace musicmod {
namespace {

// 探针字：简繁都覆盖，字形结构差异大，缺字立刻暴露。
const unsigned int kProbe[] = {0x4E2D, 0x96E8, 0x611B, 0x694A, 0x4E1E, 0x7433,
                               0x4F60, 0x7684, 0x4E00, 0x662F, 0x4E0D, 0x4E86};
constexpr int kProbeN = 12;
// 12 命中 10 以上才算「能显示中文」。低于此值一律不用：
// 宁可不出字，也不拿 .notdef 画一屏方框（这是 v2.02 之前那类故障的根）。
constexpr int kMinScore = 10;
// 单个字体文件上限 64MB。玩家可能放任意文件进来，先按体积挡一次。
constexpr long kMaxBytes = 64L * 1024 * 1024;

// 内置字体候选（按优先级）。主字体为霞鹜文楷 LXGW WenKai Regular（OFL）。
// 旧 Noto/MiSans 仅在玩家目录残留或升级过渡时兜底，不再随包提供。
const char *kBuiltinNames[] = {"LXGWWenKai-Regular.ttf", "NotoSansSC-Regular.otf",
                               "MiSans-Regular.ttf"};

const char *kSystemCandidates[] = {
    "/system/fonts/NotoSansCJK-Regular.ttc",
    "/system/fonts/NotoSansCJKsc-Regular.otf",
    "/system/fonts/NotoSansSC-Regular.otf",
    "/system/fonts/NotoSansSC-Regular.ttf",
    "/system/fonts/NotoSansCJK-Regular.ttf",
    "/system/fonts/MiSans-Regular.ttf",             // 小米
    "/system/fonts/MiSansVF.ttf",
    "/system/fonts/HarmonyOS_Sans_SC_Regular.ttf",  // 华为
    "/system/fonts/OPPOSans-Regular.ttf",           // OPPO
    "/system/fonts/OPPOSans3.0-Regular.ttf",
    "/system/fonts/DroidSansFallback.ttf",          // 老设备真正的中文回退
    "/system/fonts/DroidSans.ttf",                  // 通常无中文
};

std::mutex gPrefMutex;
std::vector<std::string> gUserDirs;
FontMode gMode = FontMode::Builtin;
std::string gUserFile;

bool readFile(const std::string &path, std::vector<unsigned char> &out) {
  FILE *f = std::fopen(path.c_str(), "rb");
  if (f == nullptr) {
    return false;
  }
  std::fseek(f, 0, SEEK_END);
  const long size = std::ftell(f);
  std::fseek(f, 0, SEEK_SET);
  if (size <= 0 || size > kMaxBytes) {
    std::fclose(f);
    return false;
  }
  out.resize(static_cast<std::size_t>(size));
  const std::size_t got = std::fread(out.data(), 1, out.size(), f);
  std::fclose(f);
  return got == out.size();
}

// 对一个字体文件的所有 face 打分，返回最高分与对应 face 偏移。
int scoreData(const std::vector<unsigned char> &data, int &faceOffset) {
  int best = -1;
  int bestFace = -1;
  for (int idx = 0; idx < 16; ++idx) {
    const int off = stbtt_GetFontOffsetForIndex(data.data(), idx);
    if (off < 0) {
      break;
    }
    stbtt_fontinfo probe{};
    if (!stbtt_InitFont(&probe, data.data(), off)) {
      continue;
    }
    int hit = 0;
    for (int i = 0; i < kProbeN; ++i) {
      if (stbtt_FindGlyphIndex(&probe, static_cast<int>(kProbe[i])) != 0) {
        ++hit;
      }
    }
    if (hit > best) {
      best = hit;
      bestFace = off;
    }
    if (best == kProbeN) {
      break;
    }
  }
  faceOffset = bestFace;
  return best;
}

bool endsWith(const std::string &p, const char *e) {
  const std::size_t n = std::strlen(e);
  if (p.size() < n) {
    return false;
  }
  for (std::size_t i = 0; i < n; ++i) {
    char c = p[p.size() - n + i];
    if (c >= 'A' && c <= 'Z') {
      c = static_cast<char>(c - 'A' + 'a');
    }
    if (c != e[i]) {
      return false;
    }
  }
  return true;
}

bool isFontExt(const std::string &p) {
  return endsWith(p, ".ttf") || endsWith(p, ".otf") || endsWith(p, ".ttc");
}

void collectUserFonts(const std::vector<std::string> &dirs,
                      std::vector<std::string> &out) {
  for (const std::string &d : dirs) {
    std::error_code ec;
    if (!std::filesystem::is_directory(d, ec)) {
      continue;
    }
    std::vector<std::string> files;
    for (const auto &e : std::filesystem::directory_iterator(d, ec)) {
      if (ec) {
        break;
      }
      if (!e.is_regular_file(ec)) {
        continue;
      }
      const std::string p = e.path().string();
      if (isFontExt(p)) {
        files.push_back(p);
      }
    }
    // 排序：玩家放多个字体时取法必须确定，不能靠文件系统返回顺序。
    std::sort(files.begin(), files.end());
    for (const std::string &f : files) {
      out.push_back(f);
    }
  }
}

// 把 .../fonts/user 换成 .../fonts，再拼 user_active.txt。
std::string prefFilePath(const std::string &userDir) {
  std::string base = userDir;
  if (base.size() > 5 && base.compare(base.size() - 5, 5, "/user") == 0) {
    base.resize(base.size() - 5);
  }
  return base + "/user_active.txt";
}

}  // namespace

std::string gFontDataDir;

void setFontDataDir(const std::string &dir) {
  std::lock_guard<std::mutex> lk(gPrefMutex);
  gFontDataDir = dir;
}

const std::string &fontDataDir() { return gFontDataDir; }

void setUserFontDirs(const std::vector<std::string> &dirs) {
  std::lock_guard<std::mutex> lk(gPrefMutex);
  gUserDirs = dirs;
}

void setFontSelection(FontMode mode, const std::string &userFile) {
  std::lock_guard<std::mutex> lk(gPrefMutex);
  gMode = mode;
  gUserFile = userFile;
}

void reloadFontMode() {
  std::string line;
  {
    std::lock_guard<std::mutex> lk(gPrefMutex);
    for (const std::string &d : gUserDirs) {
      FILE *f = std::fopen(prefFilePath(d).c_str(), "rb");
      if (f == nullptr) {
        continue;
      }
      char buf[256] = {0};
      const std::size_t n = std::fread(buf, 1, sizeof(buf) - 1, f);
      std::fclose(f);
      if (n == 0) {
        continue;
      }
      line.assign(buf, n);
      break;
    }
  }
  const std::size_t nl = line.find_first_of("\r\n");
  if (nl != std::string::npos) {
    line.resize(nl);
  }
  // 去掉首尾空白，避免玩家用编辑器保存时带进来的空格/CRLF 破坏判断。
  const std::size_t b = line.find_first_not_of(" \t");
  const std::size_t e = line.find_last_not_of(" \t");
  line = (b == std::string::npos) ? std::string() : line.substr(b, e - b + 1);

  std::string lower = line;
  for (char &c : lower) {
    if (c >= 'A' && c <= 'Z') {
      c = static_cast<char>(c - 'A' + 'a');
    }
  }
  FontMode mode = FontMode::Auto;
  std::string userFile;
  if (lower == "builtin") {
    mode = FontMode::Builtin;
  } else if (lower == "system") {
    mode = FontMode::System;
  } else if (!lower.empty() && lower != "auto") {
    mode = FontMode::User;
    userFile = line;
  }
  std::lock_guard<std::mutex> lk(gPrefMutex);
  gMode = mode;
  gUserFile = userFile;
}

FontMode currentFontMode(std::string &userFileOut) {
  std::lock_guard<std::mutex> lk(gPrefMutex);
  userFileOut = gUserFile;
  return gMode;
}

bool pickCjkFontPath(const std::string &dataDir, FontMode mode,
                     const std::string &userFile, std::string &pathOut,
                     int &faceOut, int &scoreOut) {
  std::vector<std::string> cands;
  std::vector<std::string> userDirs;
  {
    std::lock_guard<std::mutex> lk(gPrefMutex);
    userDirs = gUserDirs;
  }
  const std::string fontsDir =
      dataDir.empty() ? std::string() : dataDir + "/fonts";

  std::vector<std::string> userFonts;
  collectUserFonts(userDirs, userFonts);

  auto pushBuiltin = [&]() {
    if (fontsDir.empty()) {
      return;
    }
    for (const char *n : kBuiltinNames) {
      cands.push_back(fontsDir + "/" + n);
    }
    // 兼容旧版把 data 目录传进来的调用：真实字体可能在上一级的 fonts/。
    // 正常（传入模组根目录）时这里只会多一组父目录候选，排在内置字体之后。
    const std::filesystem::path parent =
        std::filesystem::path(dataDir).parent_path() / "fonts";
    if (parent.string() != fontsDir) {
      for (const char *n : kBuiltinNames) {
        cands.push_back(parent.string() + "/" + n);
      }
    }
  };
  auto pushSystem = [&]() {
    for (const char *p : kSystemCandidates) {
      cands.push_back(p);
    }
  };

  if (mode == FontMode::User) {
    // 指定了文件名就优先试它；找不到就照常回退，
    // 绝不让玩家把自己锁在黑屏里。
    if (!userFile.empty()) {
      for (const std::string &f : userFonts) {
        const std::size_t slash = f.find_last_of('/');
        if (slash != std::string::npos && f.substr(slash + 1) == userFile) {
          cands.push_back(f);
        }
      }
    }
    for (const std::string &f : userFonts) {
      cands.push_back(f);
    }
    pushBuiltin();
    pushSystem();
  } else if (mode == FontMode::Builtin) {
    pushBuiltin();
    pushSystem();
  } else if (mode == FontMode::System) {
    pushSystem();
    pushBuiltin();
  } else {
    for (const std::string &f : userFonts) {
      cands.push_back(f);
    }
    pushBuiltin();
    pushSystem();
  }

  std::string bestPath;
  int bestScore = -1;
  int bestFace = -1;
  std::vector<unsigned char> data;
  for (const std::string &p : cands) {
    if (!readFile(p, data)) {
      continue;
    }
    int face = -1;
    const int sc = scoreData(data, face);
    if (sc > bestScore) {
      bestScore = sc;
      bestFace = face;
      bestPath = p;
    }
    // 第一个达标的立刻采用，不再往后比。
    // 这条是「零回归」的关键：正常设备永远停在第一个系统字体上，
    // 不会被后面满分的自带字体顶掉。
    if (sc >= kMinScore) {
      break;
    }
  }
  // 上游 v5.0.3：固定候选全部不达标时，动态扫描 /system/fonts。
  // 只在这一步做，正常设备已在固定候选里命中，不会引入目录扫描成本。
  if (bestScore < kMinScore) {
    DIR *dir = opendir("/system/fonts");
    if (dir != nullptr) {
      struct dirent *ent = nullptr;
      while ((ent = readdir(dir)) != nullptr) {
        const std::string name(ent->d_name);
        if (!isFontExt(name)) {
          continue;
        }
        const std::string p = "/system/fonts/" + name;
        if (!readFile(p, data)) {
          continue;
        }
        int face = -1;
        const int sc = scoreData(data, face);
        if (sc > bestScore) {
          bestScore = sc;
          bestFace = face;
          bestPath = p;
        }
        if (sc >= kMinScore) {
          break;
        }
      }
      closedir(dir);
    }
  }
  if (bestScore < kMinScore) {
    pathOut.clear();
    faceOut = -1;
    scoreOut = (bestScore < 0) ? 0 : bestScore;
    return false;
  }
  pathOut = bestPath;
  faceOut = bestFace;
  scoreOut = bestScore;
  return true;
}

bool pickCjkFont(const std::string &dataDir, FontMode mode,
                 const std::string &userFile, PickedFont &out) {
  std::string path;
  int face = -1;
  int score = 0;
  if (!pickCjkFontPath(dataDir, mode, userFile, path, face, score)) {
    return false;
  }
  std::vector<unsigned char> data;
  if (!readFile(path, data)) {
    return false;
  }
  stbtt_fontinfo check{};
  if (!stbtt_InitFont(&check, data.data(), face)) {
    return false;
  }
  out.data.swap(data);
  out.faceOffset = face;
  out.score = score;
  out.path = path;
  return true;
}

}  // namespace musicmod