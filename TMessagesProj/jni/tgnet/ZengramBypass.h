#ifndef ZENGRAMBYPASS_H
#define ZENGRAMBYPASS_H

#include <jni.h>
#include <cstdint>
#include <string>

// Going around blocks of Telegram: the engine connects to a port on the phone, and Java
// (org.telegram.zengram.bypass.ZBypass) carries the connection to the datacenter by the fastest way. The engine's own
// WebSocket isn't used: it waits for a silent TCP before every connection.
namespace ZengramBypass {

bool registerNatives(JavaVM *vm, JNIEnv *env);
// `changed` is called for every account that has sessions when the bypass is turned on or off.
void engineCreated(void (*changed)(int32_t instanceNum));
void sessionCreated(int32_t instanceNum);
// The port that carries connections to this address of the datacenter, 0 when it should be connected to directly.
int32_t localPort(int32_t datacenterId, bool media, const std::string &address, int32_t port);

}

#endif
