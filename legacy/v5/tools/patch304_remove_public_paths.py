# -*- coding: utf-8 -*-
"""patch304：清掉三处硬编码公共目录写入（含一处凭据泄露）。

扫描发现：
1) src/QqProvider.cpp:857-869
     把 uin / gtk / p_skey / pt4 / ck_link 明文写进 /sdcard/Download/qq_debug.txt
   这是 QQ 登录凭据，任何有存储权限的应用都能读。必须删。

2) src/AudioPlayer.cpp:31-40
     dumpPlayUrl() 把完整播放 URL 追加写进
     /storage/emulated/0/Download/musicmod_playurl.log
   别人设备上会污染下载目录，且无权限时静默失败。

3) src/QqProvider.cpp:358
     qrPath = "/storage/emulated/0/Download/qq_qr.png"
   同样的问题。而且写失败会直接 return false 阻断登录流程。
   注：QQ 音源在 UI 上无入口，bootSrc 里 "qq" 会被映射成 "kugoucon"，
   这条路径实际不会走到；这里按「不再往公共目录写」处理，避免以后接活时踩坑。

版本 4.3.1 -> 4.3.2
"""
import io
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'
ok = True


def sub(path, old, new, note):
    global ok
    p = R + path
    s = io.open(p, encoding='utf-8').read()
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需 1）' % (note, n))
        ok = False
        return
    s = s.replace(old, new, 1)
    io.open(p, 'w', encoding='utf-8').write(s)
    print('[OK] %s' % note)


# ========== 1. 删除 QQ 凭据落盘 ==========
sub('src/QqProvider.cpp',
    """  // 把调试信息落盘：logcat 长行会被截断，365 字节的 body 必须看全文。
  {
    std::lock_guard<std::mutex> lock(mMutex);
    // 数据目录由上层设置；这里只写固定路径，玩家目录可能不可写。
    FILE *fp = std::fopen("/sdcard/Download/qq_debug.txt", "wb");
    if (fp != nullptr) {
      const std::string head = "uin=" + uinNum + "\\ncode=" + code +
                               "\\ngtk=" + std::to_string(gtk) +
                               "\\np_skey=" + pSkey + "\\npt4=" + pt4 +
                               "\\nck_link=" + ckAcc + "\\n\\n";
      std::fwrite(head.data(), 1, head.size(), fp);
      std::fwrite(dbg.data(), 1, dbg.size(), fp);
      std::fclose(fp);
    }
  }
""",
    """  // 原来这里把 uin / gtk / p_skey / pt4 / ck_link 明文写进
  // /sdcard/Download/qq_debug.txt —— 那是登录凭据，落公共目录等于泄露给
  // 任何有存储权限的应用。已删除，仅保留长度与是否取到 code 的诊断。
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "QQ 回调解析: body=%zu 字节 code=%s 有token=%d",
                      dbg.size(), code.empty() ? "(空)" : "(有)",
                      tok.empty() ? 0 : 1);
""",
    '1-删除 QQ 凭据落盘')

# ========== 2. dumpPlayUrl 不再写公共目录 ==========
sub('src/AudioPlayer.cpp',
    """// 完整播放地址追加到独立文件：logcat 单条会截断长 URL，排查时看这个。
void dumpPlayUrl(const std::string &uri) {
  std::FILE *fp =
      std::fopen("/storage/emulated/0/Download/musicmod_playurl.log", "a");
  if (fp == nullptr) {
    return;
  }
  std::fprintf(fp, "%s\\n", uri.c_str());
  std::fclose(fp);
}""",
    """// 播放地址诊断：只走 logcat 前 180 字符。
// 原来写 /storage/emulated/0/Download/musicmod_playurl.log：
// 别人设备上会污染下载目录，且 app 无公共目录写权限时必然静默失败。
// 完整 URL 在 audio.log（data 目录内）里已有记录，这里不再重复落盘。
void dumpPlayUrl(const std::string &uri) {
  if (uri.size() <= 180) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "播放地址 %s", uri.c_str());
  } else {
    __android_log_print(ANDROID_LOG_INFO, kTag, "播放地址 %.180s...(len=%zu)",
                        uri.c_str(), uri.size());
  }
}""",
    '2-dumpPlayUrl 不写公共目录')

# ========== 3. QQ 二维码不再写公共目录，写失败不阻断 ==========
sub('src/QqProvider.cpp',
    """  qrPath = "/storage/emulated/0/Download/qq_qr.png";
  FILE *fp = std::fopen(qrPath.c_str(), "wb");
  if (fp == nullptr) {
    err = "二维码写盘失败";
    return false;
  }
  std::fwrite(r.body.data(), 1, r.body.size(), fp);
  std::fclose(fp);""",
    """  // 原来写 /storage/emulated/0/Download/qq_qr.png：公共目录，
  // 新设备上大概率无写权限，而且写失败会直接 return false 阻断整个登录。
  // 现在二维码只保留在内存里（r.body），落盘改为可选，失败不再阻断。
  qrPath.clear();
  {
    FILE *fp = std::fopen("/data/local/tmp/musicmod_qq_qr.png", "wb");
    if (fp != nullptr) {
      std::fwrite(r.body.data(), 1, r.body.size(), fp);
      std::fclose(fp);
      qrPath = "/data/local/tmp/musicmod_qq_qr.png";
    }
  }""",
    '3-QQ 二维码不写公共目录')

if not ok:
    print('有失败项')
    sys.exit(1)

# 版本
import json
mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))
m['version'] = '4.3.2'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[DONE] 版本 -> 4.3.2')