#pragma once

#include <jni.h>

#include <string>

namespace musicmod {

// 设置 JavaVM。与 HttpClient 一样，模组初始化时调一次即可。
void setCryptoJavaVm(JavaVM *vm);

// AES-128-CBC / PKCS5Padding 加密，结果做 Base64（NO_WRAP，不带换行）。
// key 与 iv 必须各 16 字节，否则直接返回空串。
// 走 Android 自带的 javax.crypto：手写 AES 容易在密钥扩展或填充上出错，
// 而这里每一步都有系统实现兜底。
std::string aesCbcBase64(const std::string &plain, const std::string &key,
                         const std::string &iv);

// RSA / ECB / PKCS1Padding 公钥加密，输出大写十六进制。
// modulusHex、expHex 是十六进制大数（可带前导 0）。
// 明文长度上限 = 密钥字节数 - 11，超了返回空串。
std::string rsaEncryptHex(const std::string &plain,
                          const std::string &modulusHex,
                          const std::string &expHex);

} // namespace musicmod
