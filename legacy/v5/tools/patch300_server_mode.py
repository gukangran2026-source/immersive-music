# -*- coding: utf-8 -*-
"""patch300：修「服务器内没有菜单」—— worldLoaded() 加服务器兜底判据。

根因链（代码层）：
  main.cpp:170  worldLoaded() 扫 /proc/self/fd，只认 minecraftWorlds/ 下的
                文件句柄（单人 LevelDB 的 db/.ldb/MANIFEST/CURRENT，或联机
                缓存世界的普通文件）。
                但纯远程服务器（Realms / 第三方 / BDS）的世界数据在服务端，
                客户端根本不会在本地打开 minecraftWorlds/ 下的任何文件，
                两条判据全部落空 → 恒返回 false。
  main.cpp:2852 采样 10 拍确认后 mUi.setWorldActive(false)
  HudUi.cpp:4349 handleTouch 第一句 if (!mWorldActive) return false
  HudUi.cpp:6844 draw 第一段  if (!mWorldActive) 清空提交后 return true
  ⇒ 整层 UI 在服务器里既不画也不响应，表现就是「服务器内没有这个菜单」。

修法：
  新增 hostMenuState()，用宿主 PreloaderInput.isShowingMenu() 反推：
    1 = 主菜单显示
    0 = 主菜单未显示（在游戏内，含服务器）
   -1 = 接口不可用（类/方法拿不到、JNI 失败、异常）
  worldLoaded() 在原有判据全部落空时，只在 hostMenuState() == 0 才兜底返回
  true；接口不可用（-1）时不兜底，保持原行为，避免 JNI 失败把主菜单
  误判成游戏内。

  暂停菜单走的是另一个接口（IsPauseMenuOpen），不受本改动影响。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/src/main.cpp'
s = io.open(P, encoding='utf-8').read()

ok = True


def sub(old, new, note):
    global ok, s
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需 1）' % (note, n))
        ok = False
        return
    s = s.replace(old, new, 1)
    print('[OK] %s' % note)


# ---------- 1. 新增 hostMenuState() ----------
sub(
    """std::atomic<int> sWorldGate{0};
bool worldLoaded() {""",
    """std::atomic<int> sWorldGate{0};

// 宿主主菜单状态。返回 1=主菜单显示 0=没显示 -1=接口不可用。
//
// 为什么要单独实现一份：worldLoaded() 是自由函数，拿不到 main 里的 mUi，
// 而 mUi 的 menuChecker 是私有成员。这里用全局 gTickJvm 直接调同一个
// Java 接口（org.levimc.launcher.preloader.PreloaderInput.isShowingMenu）。
//
// 返回 -1 而不是 false 是为了区分「接口说没显示菜单」和「接口根本拿不到」：
// 前者可以当作「在游戏内」的证据，后者不能，否则主菜单会误显示整个模组。
int hostMenuState() {
  if (gTickJvm == nullptr) {
    return -1;
  }
  JNIEnv *env = nullptr;
  bool attached = false;
  if (gTickJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) !=
      JNI_OK) {
    if (gTickJvm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      return -1;
    }
    attached = true;
  }
  int state = -1;
  jclass cls = env->FindClass("org/levimc/launcher/preloader/PreloaderInput");
  if (cls != nullptr) {
    jmethodID method = env->GetStaticMethodID(cls, "isShowingMenu", "()Z");
    if (method != nullptr) {
      state = (env->CallStaticBooleanMethod(cls, method) == JNI_TRUE) ? 1 : 0;
    }
    env->DeleteLocalRef(cls);
  }
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
  }
  if (attached) {
    gTickJvm->DetachCurrentThread();
  }
  return state;
}

bool worldLoaded() {""",
    '1-新增 hostMenuState')

# ---------- 2. worldLoaded 末尾加服务器兜底 ----------
sub(
    """      __android_log_print(ANDROID_LOG_INFO, kTag, "世界门控命中 判据=%d", g);
    }
  }
  return found;
}""",
    """      __android_log_print(ANDROID_LOG_INFO, kTag, "世界门控命中 判据=%d", g);
    }
  }
  if (found) {
    return true;
  }
  // ── 服务器兜底（4.2.3）──
  //
  // 纯远程服务器（Realms / 第三方 / BDS）的世界数据在服务端，客户端不会在
  // 本地打开 minecraftWorlds/ 下的任何文件，上面两条判据全部落空，
  // worldLoaded() 恒为 false。
  //
  // 而 HudUi 的绘制（HudUi.cpp:6844）与触摸（HudUi.cpp:4349）都在最前面
  // 判 if (!mWorldActive) return，于是整个模组在服务器里既不画也不响应，
  // 表现就是「服务器内没有这个菜单」。
  //
  // 兜底：用宿主主菜单状态反推。isShowingMenu() 由启动器提供，
  // 单人 / 服务器 / Realms 通用；返回 0（没显示主菜单）说明已在游戏内。
  // 暂停菜单走的是 IsPauseMenuOpen，另一个接口，所以暂停时不受影响。
  // hostMenuState() == -1 表示接口拿不到，此时不兜底，保持原行为，
  // 避免 JNI 异常把主菜单误判成游戏内、导致模组出现在主菜单上。
  if (hostMenuState() == 0) {
    sWorldGate.store(3, std::memory_order_relaxed);
    return true;
  }
  return false;
}""",
    '2-服务器兜底')

if not ok:
    print('未写入')
    sys.exit(1)

io.open(P, 'w', encoding='utf-8').write(s)
print('[DONE] main.cpp 已写入')

mp = '/storage/emulated/0/沉静式音乐模组开发/musicmod/mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.2.2"' in m:
    m = m.replace('"version": "4.2.2"', '"version": "4.2.3"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.2.2 -> 4.2.3')
else:
    print('[WARN] manifest 锚点未命中')