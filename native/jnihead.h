#pragma once
#include <jni.h>
#include <cstdio>
#include <cstdint>
#include <algorithm>
#include <string>
#include <vector>
#include <memory>
#include <atomic>
#include <cmath>
#include <stdexcept>

static std::string str(JNIEnv *e, jbyteArray input) {
    if (!input) return {};
    std::string out(e->GetArrayLength(input), '\0');
    e->GetByteArrayRegion(input,0,static_cast<jsize>(out.size()),reinterpret_cast<jbyte*>(out.data()));
    return out;
}
static jbyteArray bytes(JNIEnv *e,const std::string &s) {
    auto out=e->NewByteArray(static_cast<jsize>(s.size()));
    if (out && !s.empty()) e->SetByteArrayRegion(out,0,static_cast<jsize>(s.size()),reinterpret_cast<const jbyte*>(s.data()));
    return out;
}
static void error(JNIEnv *e,const char *message) {
    if (!e->ExceptionCheck()) e->ThrowNew(e->FindClass("java/lang/IllegalStateException"),message);
}
using File=std::unique_ptr<FILE,decltype(&fclose)>;
static File openAt(const std::string &path, int64_t off) {
    File f(fopen(path.c_str(),"rb"),fclose);
    if (!f || off<0) throw std::runtime_error("Cannot open model");
#if defined(_WIN32)
    int result=_fseeki64(f.get(),off,SEEK_SET);
#else
    int result=fseeko(f.get(),off,SEEK_SET);
#endif
    if (result!=0) throw std::runtime_error("Cannot position model");
    return f;
}
