#pragma once
#include <string>
#include <vector>

namespace musicmod {

// 选中的字体。score = 12 个探针字里命中的个数。
struct PickedFont {
  std::vector<unsigned char> data;
  int faceOffset = 0;   // TTC 子字体偏移
  int score = 0;        // 0..12
  std::string path;
};

enum class FontMode : int {
  Auto = 0,     // 玩家字体 → 内置 → 系统
  Builtin = 1,  // 只用内置
  System = 2,   // 只用系统
  User = 3,     // 只用玩家指定
};

// 玩家字体的搜索目录，按顺序。由 main.cpp 传入（共享目录在前）。
void setUserFontDirs(const std::vector<std::string> &dirs);

// 内置字体所在的数据目录（<模组目录>/data）。必须在加载字体之前设置。
// 放在这里而不是 WorldMesh.cpp：那个文件里的 loadFont 在匿名命名空间内，
// 在它旁边定义的函数会变成内部链接，外部引用会留下 UND 符号，
// dlopen(RTLD_NOW) 直接失败 —— v2.03 就是这么挂的。
void setFontDataDir(const std::string &dir);
const std::string &fontDataDir();

// 读 <dir>/../user_active.txt 决定模式。保留给旧配置/诊断；宿主默认不再自动读它。
void reloadFontMode();
// 3D 字体由 UI 设置显式选择：默认 Builtin，不自动加载玩家字体文件。
void setFontSelection(FontMode mode, const std::string &userFile);
FontMode currentFontMode(std::string &userFileOut);

// dataDir 传 <模组目录>/data，内置字体为 dataDir/fonts/LXGWWenKai-Regular.ttf
bool pickCjkFont(const std::string &dataDir, FontMode mode,
                 const std::string &userFile, PickedFont &out);
bool pickCjkFontPath(const std::string &dataDir, FontMode mode,
                     const std::string &userFile, std::string &pathOut,
                     int &faceOut, int &scoreOut);

}  // namespace musicmod
