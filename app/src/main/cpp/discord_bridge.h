#pragma once

#include <jni.h>
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>

#include "discordpp.h"

/**
 * Wraps a single discordpp::Client and exposes it to Kotlin over JNI. One process-wide instance
 * (g_discordBridge), matching DiscordRpcManager's single-account design.
 *
 * Authorization (OAuth2 PKCE) is done on the Kotlin side; the bridge only receives the resulting
 * access token, connects, and publishes Rich Presence and the online status.
 */
class DiscordBridge {
public:
    DiscordBridge();
    ~DiscordBridge();

    /**
     * Replaces the client. Takes ownership of [managerClass] (a global ref) only when it returns
     * true; the caller releases it otherwise. [env] releases the previous class ref.
     */
    bool Init(JNIEnv* env, int64_t appId, JavaVM* vm, jclass managerClass, jmethodID statusMethod);
    void SetTokenAndConnect(const char* token);
    void SetActivity(
        int activityType,
        const char* name, const char* state, const char* details,
        int64_t startSecs, int64_t endSecs,
        const char* largeImage, const char* largeText,
        const char* smallImage, const char* smallText,
        const char* button1Label, const char* button1Url,
        const char* button2Label, const char* button2Url
    );
    void SetOnlineStatus(int statusType);
    int GetOnlineStatus();
    void Clear();
    void Disconnect();
    void Destroy();
    void RunCallbacks();

private:
    void FireStatusChanged(int statusCode, bool ready, bool authorized, uint64_t generation);
    /** The client when it is connected and ready, else null. Never call into it under mutex_. */
    std::shared_ptr<discordpp::Client> ReadyClient();

    // Lock order: mutex_ is a leaf. No SDK call and no call into Kotlin is made while holding it.
    // The client is shared so a call that already copied it stays valid across Destroy()/Init(), and
    // generation_ lets a callback of an older client see that it is stale and do nothing.
    std::mutex mutex_;
    std::shared_ptr<discordpp::Client> client_;
    std::atomic<uint64_t> nextGeneration_{0};
    uint64_t generation_ = 0;
    bool ready_;
    bool authorized_;
    JavaVM* javaVm_;
    jclass managerClass_;
    jmethodID statusMethod_;
};

extern DiscordBridge g_discordBridge;
