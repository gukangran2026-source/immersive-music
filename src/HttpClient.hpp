#pragma once

#include <jni.h>

#include <string>
#include <utility>
#include <vector>

namespace musicmod {

struct HttpResult {
  bool ok{false};
  int status{0};
  std::string body;
  // 响应头里的 Set-Cookie，已拼成 "a=1; b=2" 形式（去掉 Path/Expires 等属性）。
  // 网易云扫码 803 的登录凭证有时只在这里，body 的 cookie 字段为空。
  std::string setCookie;
  // 3xx 的 Location 头。关掉自动跟随重定向时，靠它手动跟链。
  // QQ 扫码的 p_skey 只在 302 中间站下发，不跟链就拿不到。
  std::string location;
  // 原始 Set-Cookie 头，保留 Domain/Path/Expires 等属性。
  // setCookie 只存 name=value，判断 cookie 属于哪个域时不够用。
  std::string rawSetCookie;
};

// 只访问本机回环上的服务，够用就行，不引入额外依赖。
HttpResult httpGet(int port, const std::string &path, int timeoutMs = 8000);

// 表单 POST，body 形如 a=1&b=2。
HttpResult httpPost(int port, const std::string &path, const std::string &body,
                    int timeoutMs = 8000);

// 对关键词做百分号编码，中文直接按 UTF-8 字节处理。
std::string urlEncode(const std::string &value);

// 外网 HTTPS GET，走 Android 自带的 HttpsURLConnection。
// 需要在模组初始化时把 JavaVM 传进来。
void setHttpJavaVm(JavaVM *vm);
// followRedirects 传 false 时不自动跟随 3xx，改为把 Location 放进
// HttpResult::location，由调用方逐跳自己跟。
HttpResult httpGetUrl(const std::string &url,
                      const std::vector<std::pair<std::string, std::string>> &headers,
                      int timeoutMs = 10000, bool followRedirects = true);

// 外网 HTTPS POST。接网易云 weapi、QQ 互联都要用它。
// body 原样发送，contentType 例如 "application/x-www-form-urlencoded"。
HttpResult httpPostUrl(
    const std::string &url,
    const std::vector<std::pair<std::string, std::string>> &headers,
    const std::string &body, const std::string &contentType,
    int timeoutMs = 10000);

// 小写十六进制 MD5。
std::string md5Hex(const std::string &text);
} // namespace musicmod
