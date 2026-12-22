#include "CryptoBridge.hpp"

#include <android/log.h>

#include <cstdio>
#include <string>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod";

JavaVM *gCryptoVm = nullptr;

// 简易 RAII：确保线程附着与释放成对出现。
struct EnvGuard {
  JNIEnv *env{nullptr};
  bool attached{false};
  explicit EnvGuard(JavaVM *vm) {
    if (vm != nullptr &&
        vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
      if (vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
        attached = true;
      } else {
        env = nullptr;
      }
    }
  }
  ~EnvGuard() {
    if (attached && gCryptoVm != nullptr) {
      gCryptoVm->DetachCurrentThread();
    }
  }
  bool ok() const { return env != nullptr; }
};

// 每次调用在栈上清理一定数量的局部引用，避免 512 上限。
class LocalFrame {
public:
  LocalFrame(JNIEnv *env, int capacity) : env_(env) {
    if (env_ != nullptr && env_->PushLocalFrame(capacity) != 0) {
      ok_ = false;
      env_->ExceptionClear();
    }
  }
  ~LocalFrame() {
    if (env_ != nullptr && ok_) {
      env_->PopLocalFrame(nullptr);
    }
  }
  bool ok() const { return ok_; }

private:
  JNIEnv *env_{nullptr};
  bool ok_{true};
};

jbyteArray toByteArray(JNIEnv *env, const std::string &s) {
  jbyteArray arr = env->NewByteArray(static_cast<jsize>(s.size()));
  if (arr == nullptr) {
    return nullptr;
  }
  if (!s.empty()) {
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(s.size()),
                            reinterpret_cast<const jbyte *>(s.data()));
  }
  return arr;
}

std::string toStdString(JNIEnv *env, jbyteArray arr) {
  if (arr == nullptr) {
    return {};
  }
  const jsize len = env->GetArrayLength(arr);
  std::string out(static_cast<std::size_t>(len), '\0');
  if (len > 0) {
    env->GetByteArrayRegion(arr, 0, len,
                            reinterpret_cast<jbyte *>(&out[0]));
  }
  return out;
}

std::string jstringToStd(JNIEnv *env, jstring s) {
  if (s == nullptr) {
    return {};
  }
  const char *chars = env->GetStringUTFChars(s, nullptr);
  std::string out = (chars != nullptr) ? chars : "";
  if (chars != nullptr) {
    env->ReleaseStringUTFChars(s, chars);
  }
  return out;
}

std::string toUpperHex(const std::string &raw) {
  static const char *kHex = "0123456789ABCDEF";
  std::string out;
  out.reserve(raw.size() * 2);
  for (unsigned char ch : raw) {
    out.push_back(kHex[(ch >> 4) & 0x0F]);
    out.push_back(kHex[ch & 0x0F]);
  }
  return out;
}

} // namespace

void setCryptoJavaVm(JavaVM *vm) { gCryptoVm = vm; }

std::string aesCbcBase64(const std::string &plain, const std::string &key,
                         const std::string &iv) {
  if (gCryptoVm == nullptr || key.size() != 16 || iv.size() != 16) {
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "AES 拒绝: vm=%d keyLen=%zu ivLen=%zu",
                        gCryptoVm != nullptr ? 1 : 0, key.size(), iv.size());
    return {};
  }
  EnvGuard guard(gCryptoVm);
  if (!guard.ok()) {
    return {};
  }
  JNIEnv *env = guard.env;
  LocalFrame frame(env, 32);
  if (!frame.ok()) {
    return {};
  }

  jclass cipherCls = env->FindClass("javax/crypto/Cipher");
  jclass sksCls = env->FindClass("javax/crypto/spec/SecretKeySpec");
  jclass ivCls = env->FindClass("javax/crypto/spec/IvParameterSpec");
  jclass b64Cls = env->FindClass("android/util/Base64");
  if (cipherCls == nullptr || sksCls == nullptr || ivCls == nullptr ||
      b64Cls == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "AES: 类查找失败");
    return {};
  }

  jmethodID getInstance = env->GetStaticMethodID(
      cipherCls, "getInstance",
      "(Ljava/lang/String;)Ljavax/crypto/Cipher;");
  jmethodID cipherInit = env->GetMethodID(
      cipherCls, "init",
      "(ILjava/security/Key;Ljava/security/spec/AlgorithmParameterSpec;)V");
  jmethodID doFinal =
      env->GetMethodID(cipherCls, "doFinal", "([B)[B");
  jmethodID sksCtor =
      env->GetMethodID(sksCls, "<init>", "([BLjava/lang/String;)V");
  jmethodID ivCtor = env->GetMethodID(ivCls, "<init>", "([B)V");
  jmethodID b64Encode = env->GetStaticMethodID(
      b64Cls, "encodeToString", "([BI)Ljava/lang/String;");
  if (getInstance == nullptr || cipherInit == nullptr || doFinal == nullptr ||
      sksCtor == nullptr || ivCtor == nullptr || b64Encode == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "AES: 方法查找失败");
    return {};
  }

  jstring transform = env->NewStringUTF("AES/CBC/PKCS5Padding");
  jobject cipher =
      env->CallStaticObjectMethod(cipherCls, getInstance, transform);
  if (env->ExceptionCheck() || cipher == nullptr) {
    env->ExceptionClear();
    return {};
  }

  jbyteArray keyArr = toByteArray(env, key);
  jstring algName = env->NewStringUTF("AES");
  jobject keySpec = env->NewObject(sksCls, sksCtor, keyArr, algName);
  jbyteArray ivArr = toByteArray(env, iv);
  jobject ivSpec = env->NewObject(ivCls, ivCtor, ivArr);
  if (keySpec == nullptr || ivSpec == nullptr) {
    env->ExceptionClear();
    return {};
  }

  // 1 = Cipher.ENCRYPT_MODE
  env->CallVoidMethod(cipher, cipherInit, 1, keySpec, ivSpec);
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "AES: init 异常");
    return {};
  }

  jbyteArray plainArr = toByteArray(env, plain);
  auto cipherBytes = static_cast<jbyteArray>(
      env->CallObjectMethod(cipher, doFinal, plainArr));
  if (env->ExceptionCheck() || cipherBytes == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "AES: doFinal 失败");
    return {};
  }

  // 2 = Base64.NO_WRAP
  auto encoded = static_cast<jstring>(
      env->CallStaticObjectMethod(b64Cls, b64Encode, cipherBytes, 2));
  if (env->ExceptionCheck() || encoded == nullptr) {
    env->ExceptionClear();
    return {};
  }
  return jstringToStd(env, encoded);
}

std::string rsaEncryptHex(const std::string &plain,
                          const std::string &modulusHex,
                          const std::string &expHex) {
  if (gCryptoVm == nullptr || modulusHex.empty() || expHex.empty() ||
      plain.empty()) {
    return {};
  }
  EnvGuard guard(gCryptoVm);
  if (!guard.ok()) {
    return {};
  }
  JNIEnv *env = guard.env;
  LocalFrame frame(env, 32);
  if (!frame.ok()) {
    return {};
  }

  jclass biCls = env->FindClass("java/math/BigInteger");
  jclass specCls = env->FindClass("java/security/spec/RSAPublicKeySpec");
  jclass kfCls = env->FindClass("java/security/KeyFactory");
  jclass cipherCls = env->FindClass("javax/crypto/Cipher");
  if (biCls == nullptr || specCls == nullptr || kfCls == nullptr ||
      cipherCls == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "RSA: 类查找失败");
    return {};
  }

  jmethodID biCtor =
      env->GetMethodID(biCls, "<init>", "(Ljava/lang/String;I)V");
  jmethodID specCtor = env->GetMethodID(
      specCls, "<init>",
      "(Ljava/math/BigInteger;Ljava/math/BigInteger;)V");
  jmethodID kfGetInstance = env->GetStaticMethodID(
      kfCls, "getInstance", "(Ljava/lang/String;)Ljava/security/KeyFactory;");
  jmethodID generatePublic = env->GetMethodID(
      kfCls, "generatePublic",
      "(Ljava/security/spec/KeySpec;)Ljava/security/PublicKey;");
  jmethodID cipherGetInstance = env->GetStaticMethodID(
      cipherCls, "getInstance",
      "(Ljava/lang/String;)Ljavax/crypto/Cipher;");
  jmethodID cipherInit = env->GetMethodID(
      cipherCls, "init", "(ILjava/security/Key;)V");
  jmethodID doFinal =
      env->GetMethodID(cipherCls, "doFinal", "([B)[B");
  if (biCtor == nullptr || specCtor == nullptr || kfGetInstance == nullptr ||
      generatePublic == nullptr || cipherGetInstance == nullptr ||
      cipherInit == nullptr || doFinal == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "RSA: 方法查找失败");
    return {};
  }

  jstring modStr = env->NewStringUTF(modulusHex.c_str());
  jstring expStr = env->NewStringUTF(expHex.c_str());
  jobject modBi = env->NewObject(biCls, biCtor, modStr, 16);
  jobject expBi = env->NewObject(biCls, biCtor, expStr, 16);
  if (env->ExceptionCheck() || modBi == nullptr || expBi == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "RSA: BigInteger 失败");
    return {};
  }

  jobject spec = env->NewObject(specCls, specCtor, modBi, expBi);
  jstring rsaName = env->NewStringUTF("RSA");
  jobject keyFactory =
      env->CallStaticObjectMethod(kfCls, kfGetInstance, rsaName);
  if (env->ExceptionCheck() || spec == nullptr || keyFactory == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "RSA: KeyFactory 失败");
    return {};
  }
  jobject publicKey =
      env->CallObjectMethod(keyFactory, generatePublic, spec);
  if (env->ExceptionCheck() || publicKey == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "RSA: 生成公钥失败");
    return {};
  }

  jstring transform = env->NewStringUTF("RSA/ECB/PKCS1Padding");
  jobject cipher =
      env->CallStaticObjectMethod(cipherCls, cipherGetInstance, transform);
  if (env->ExceptionCheck() || cipher == nullptr) {
    env->ExceptionClear();
    return {};
  }
  // 1 = Cipher.ENCRYPT_MODE
  env->CallVoidMethod(cipher, cipherInit, 1, publicKey);
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "RSA: init 异常");
    return {};
  }

  jbyteArray plainArr = toByteArray(env, plain);
  auto bytes =
      static_cast<jbyteArray>(env->CallObjectMethod(cipher, doFinal, plainArr));
  if (env->ExceptionCheck() || bytes == nullptr) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_ERROR, kTag,
                        "RSA: doFinal 失败（明文 %zu 字节，可能超过密钥上限）",
                        plain.size());
    return {};
  }
  return toUpperHex(toStdString(env, bytes));
}

} // namespace musicmod