#ifndef ZENGRAMBYPASS_H
#define ZENGRAMBYPASS_H

#include <jni.h>
#include <cstdint>
#include "mtproto_engine/mtproto_engine.h"

// Going around blocks of Telegram: lets the engine leave a silent TCP for a WebSocket and gives it streams made in
// Java (org.telegram.zengram.bypass.ZBypass). Its own web endpoints are not used: they have one address each, and
// those are blocked in many networks.
namespace ZengramBypass {

bool registerNatives(JavaVM *vm, JNIEnv *env);
// Right after the engine is made, before any session.
void engineCreated(MTEngine *engine);
void sessionCreated(uint64_t session, int32_t datacenterId, int32_t obfuscationDcId, bool proxyCheck);
void sessionDestroyed(uint64_t session);
void routeMemoryChanged(const uint8_t *data, size_t length);

}

#endif
