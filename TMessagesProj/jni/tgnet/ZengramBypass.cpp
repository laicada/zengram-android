#include "ZengramBypass.h"

#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace ZengramBypass {
namespace {

const char *CLASS_NAME = "org/telegram/zengram/bypass/ZBypass";
const uint16_t HTTP_PORT = 80;

struct Session {
    int32_t datacenterId = 0;
    bool media = false;
};

JavaVM *javaVm = nullptr;
jclass javaClass = nullptr;
jmethodID methodOpen = nullptr;
jmethodID methodWrite = nullptr;
jmethodID methodClose = nullptr;
jmethodID methodResume = nullptr;
jmethodID methodRouteMemory = nullptr;

std::mutex mutex;
MTEngine *engine = nullptr;
bool enabled = false;
std::string networkKey;
std::string routeMemory;
std::unordered_map<uint64_t, Session> sessions;

// The engine's threads live as long as the process, they stay attached until they end.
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

void clearException(JNIEnv *env) {
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}

jbyteArray toJava(JNIEnv *env, const uint8_t *data, size_t length) {
    jbyteArray array = env->NewByteArray((jsize) length);
    if (array != nullptr && length != 0) {
        env->SetByteArrayRegion(array, 0, (jsize) length, (const jbyte *) data);
    }
    return array;
}

std::string fromJava(JNIEnv *env, jbyteArray array) {
    std::string result;
    if (array != nullptr) {
        result.resize((size_t) env->GetArrayLength(array));
        if (!result.empty()) {
            env->GetByteArrayRegion(array, 0, (jsize) result.size(), (jbyte *) &result[0]);
        }
    }
    return result;
}

// The host's name is "dc4" or "dc4m", see apply().
void onOpen(void *, uint64_t stream, const MTStreamTarget *target) {
    JNIEnv *env = currentEnv();
    if (env == nullptr) {
        return;
    }
    std::string host(target->host.data, target->host.length);
    bool media = !host.empty() && host.back() == 'm';
    int dc = host.size() > 2 ? atoi(host.c_str() + 2) : 0;
    env->CallStaticVoidMethod(javaClass, methodOpen, (jlong) stream, (jint) dc, (jboolean) media);
    clearException(env);
}

void onWrite(void *, uint64_t stream, MTBytes bytes) {
    JNIEnv *env = currentEnv();
    jbyteArray array = env != nullptr ? toJava(env, bytes.data, bytes.length) : nullptr;
    if (array != nullptr) {
        env->CallStaticVoidMethod(javaClass, methodWrite, (jlong) stream, array);
        clearException(env);
        env->DeleteLocalRef(array);
    }
}

void callWithStream(jmethodID method, uint64_t stream) {
    JNIEnv *env = currentEnv();
    if (env != nullptr) {
        env->CallStaticVoidMethod(javaClass, method, (jlong) stream);
        clearException(env);
    }
}

void onClose(void *, uint64_t stream) {
    callWithStream(methodClose, stream);
}

void onResume(void *, uint64_t stream) {
    callWithStream(methodResume, stream);
}

// The mutex is locked.
void apply(uint64_t handle, const Session &session) {
    if (!enabled) {
        mt_session_set_transport(engine, handle, MTTransportTcp, 0);
        mt_session_set_web_endpoint(engine, handle, nullptr);
        return;
    }
    std::string host = "dc" + std::to_string(session.datacenterId) + (session.media ? "m" : "");
    MTWebEndpoint endpoint{};
    endpoint.host = MTString{host.data(), host.size()};
    endpoint.port = 443;
    endpoint.path = MTString{"/apiw1", 6};
    endpoint.ws_path = MTString{"/apiws", 6};
    mt_session_set_web_endpoint(engine, handle, &endpoint);
    mt_session_set_transport(engine, handle, MTTransportAuto, HTTP_PORT);
}

void setEnabled(JNIEnv *, jclass, jboolean value) {
    std::lock_guard<std::mutex> lock(mutex);
    if (enabled == (value == JNI_TRUE)) {
        return;
    }
    enabled = value == JNI_TRUE;
    if (engine != nullptr) {
        for (auto &item : sessions) {
            apply(item.first, item.second);
        }
    }
}

void setNetwork(JNIEnv *env, jclass, jbyteArray key) {
    std::string value = fromJava(env, key);
    std::lock_guard<std::mutex> lock(mutex);
    if (networkKey == value) {
        return;
    }
    networkKey = value;
    if (engine != nullptr) {
        mt_engine_set_network(engine, MTBytes{(const uint8_t *) networkKey.data(), networkKey.size()});
    }
}

void setRouteMemory(JNIEnv *env, jclass, jbyteArray data) {
    std::string value = fromJava(env, data);
    std::lock_guard<std::mutex> lock(mutex);
    routeMemory = value;
}

void opened(JNIEnv *, jclass, jlong stream) {
    mt_stream_opened(engine, (uint64_t) stream);
}

jboolean received(JNIEnv *env, jclass, jlong stream, jbyteArray data, jint length) {
    std::vector<uint8_t> bytes((size_t) length);
    env->GetByteArrayRegion(data, 0, length, (jbyte *) bytes.data());
    return (jboolean) (mt_stream_received(engine, (uint64_t) stream, MTBytes{bytes.data(), bytes.size()}) != 0);
}

void sent(JNIEnv *, jclass, jlong stream, jint count) {
    mt_stream_sent(engine, (uint64_t) stream, (size_t) count);
}

void closed(JNIEnv *env, jclass, jlong stream, jstring error) {
    const char *text = error != nullptr ? env->GetStringUTFChars(error, nullptr) : nullptr;
    mt_stream_closed(engine, (uint64_t) stream, MTString{text != nullptr ? text : "", text != nullptr ? strlen(text) : 0});
    if (text != nullptr) {
        env->ReleaseStringUTFChars(error, text);
    }
}

} // namespace

bool registerNatives(JavaVM *vm, JNIEnv *env) {
    static JNINativeMethod methods[] = {
            {"native_setEnabled", "(Z)V", (void *) setEnabled},
            {"native_setNetwork", "([B)V", (void *) setNetwork},
            {"native_setRouteMemory", "([B)V", (void *) setRouteMemory},
            {"native_opened", "(J)V", (void *) opened},
            {"native_received", "(J[BI)Z", (void *) received},
            {"native_sent", "(JI)V", (void *) sent},
            {"native_closed", "(JLjava/lang/String;)V", (void *) closed},
    };
    javaVm = vm;
    jclass found = env->FindClass(CLASS_NAME);
    if (found == nullptr || env->RegisterNatives(found, methods, sizeof(methods) / sizeof(methods[0])) < 0) {
        return false;
    }
    javaClass = (jclass) env->NewGlobalRef(found);
    methodOpen = env->GetStaticMethodID(javaClass, "onOpen", "(JIZ)V");
    methodWrite = env->GetStaticMethodID(javaClass, "onWrite", "(J[B)V");
    methodClose = env->GetStaticMethodID(javaClass, "onClose", "(J)V");
    methodResume = env->GetStaticMethodID(javaClass, "onResume", "(J)V");
    methodRouteMemory = env->GetStaticMethodID(javaClass, "onRouteMemory", "([B)V");
    return methodOpen != nullptr && methodWrite != nullptr && methodClose != nullptr && methodResume != nullptr && methodRouteMemory != nullptr;
}

void engineCreated(MTEngine *created) {
    std::lock_guard<std::mutex> lock(mutex);
    engine = created;
    static const MTStreamHost host = {onOpen, onWrite, onClose, onResume};
    mt_engine_set_stream_host(engine, &host);
    if (!routeMemory.empty()) {
        mt_engine_set_route_memory(engine, MTBytes{(const uint8_t *) routeMemory.data(), routeMemory.size()});
    }
    if (!networkKey.empty()) {
        mt_engine_set_network(engine, MTBytes{(const uint8_t *) networkKey.data(), networkKey.size()});
    }
}

void sessionCreated(uint64_t handle, int32_t datacenterId, int32_t obfuscationDcId, bool proxyCheck) {
    bool testServer = obfuscationDcId > 10000 || obfuscationDcId < -10000;
    bool known = (datacenterId >= 1 && datacenterId <= 5) || datacenterId == 203;
    if (handle == 0 || proxyCheck || testServer || !known) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex);
    Session &session = sessions[handle];
    session.datacenterId = datacenterId;
    session.media = obfuscationDcId < 0;
    if (enabled) {
        apply(handle, session);
    }
}

void sessionDestroyed(uint64_t handle) {
    std::lock_guard<std::mutex> lock(mutex);
    sessions.erase(handle);
}

void routeMemoryChanged(const uint8_t *data, size_t length) {
    JNIEnv *env = currentEnv();
    jbyteArray array = env != nullptr && data != nullptr ? toJava(env, data, length) : nullptr;
    if (array != nullptr) {
        env->CallStaticVoidMethod(javaClass, methodRouteMemory, array);
        clearException(env);
        env->DeleteLocalRef(array);
    }
}

} // namespace ZengramBypass
