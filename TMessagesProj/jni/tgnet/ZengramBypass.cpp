#include "ZengramBypass.h"

#include <atomic>
#include <mutex>
#include <set>

namespace ZengramBypass {
namespace {

const char *CLASS_NAME = "org/telegram/zengram/bypass/ZBypass";

JavaVM *javaVm = nullptr;
jclass javaClass = nullptr;
jmethodID methodLocalPort = nullptr;

std::atomic<bool> enabled{false};
std::mutex mutex;
std::set<int32_t> instances;
void (*onChanged)(int32_t instanceNum) = nullptr;

// The threads that ask live as long as the process, they stay attached until they end.
struct Attached {
    JNIEnv *env = nullptr;
    bool detach = false;

    Attached() {
        if (javaVm->GetEnv((void **) &env, JNI_VERSION_1_6) != JNI_OK) {
            detach = javaVm->AttachCurrentThread(&env, nullptr) == JNI_OK;
            if (!detach) {
                env = nullptr;
            }
        }
    }

    ~Attached() {
        if (detach) {
            javaVm->DetachCurrentThread();
        }
    }
};

JNIEnv *currentEnv() {
    static thread_local Attached attached;
    return attached.env;
}

void setEnabled(JNIEnv *, jclass, jboolean value) {
    bool now = value == JNI_TRUE;
    if (enabled.exchange(now) == now) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex);
    if (onChanged != nullptr) {
        for (int32_t instanceNum : instances) {
            onChanged(instanceNum);
        }
    }
}

} // namespace

bool registerNatives(JavaVM *vm, JNIEnv *env) {
    static JNINativeMethod methods[] = {
            {"native_setEnabled", "(Z)V", (void *) setEnabled},
    };
    javaVm = vm;
    jclass found = env->FindClass(CLASS_NAME);
    if (found == nullptr || env->RegisterNatives(found, methods, sizeof(methods) / sizeof(methods[0])) < 0) {
        return false;
    }
    javaClass = (jclass) env->NewGlobalRef(found);
    methodLocalPort = env->GetStaticMethodID(javaClass, "localPort", "(IZLjava/lang/String;I)I");
    return methodLocalPort != nullptr;
}

void engineCreated(void (*changed)(int32_t instanceNum)) {
    std::lock_guard<std::mutex> lock(mutex);
    onChanged = changed;
}

void sessionCreated(int32_t instanceNum) {
    std::lock_guard<std::mutex> lock(mutex);
    instances.insert(instanceNum);
}

int32_t localPort(int32_t datacenterId, bool media, const std::string &address, int32_t port) {
    bool known = (datacenterId >= 1 && datacenterId <= 5) || datacenterId == 203;
    JNIEnv *env = enabled && known ? currentEnv() : nullptr;
    if (env == nullptr) {
        return 0;
    }
    jstring host = env->NewStringUTF(address.c_str());
    jint result = env->CallStaticIntMethod(javaClass, methodLocalPort, (jint) datacenterId, (jboolean) media, host, (jint) port);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        result = 0;
    }
    if (host != nullptr) {
        env->DeleteLocalRef(host);
    }
    return result;
}

} // namespace ZengramBypass
