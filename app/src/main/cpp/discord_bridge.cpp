#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

#include <jni.h>
#include <android/log.h>
#include <memory>
#include <mutex>
#include <string>

#define LOG_TAG "NowPlayingDiscord"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
std::mutex g_statusMutex;
std::shared_ptr<discordpp::Client> g_client;
uint64_t g_appId = 0;
std::string g_lastStatus = "Not initialized";

void setLastStatus(const std::string& s) {
    std::lock_guard<std::mutex> lock(g_statusMutex);
    g_lastStatus = s;
}

std::string jstringToStd(JNIEnv* env, jstring jstr) {
    if (!jstr) return "";
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

discordpp::ActivityTypes mapActivityType(jint typeCode) {
    switch (typeCode) {
        case 2: return discordpp::ActivityTypes::Listening;
        case 3: return discordpp::ActivityTypes::Watching;
        case 5: return discordpp::ActivityTypes::Competing;
        default: return discordpp::ActivityTypes::Playing;
    }
}
} // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_delusional_nowplaying_discord_DiscordBridge_nativeInit(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong appId
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    uint64_t uid = static_cast<uint64_t>(appId);
    if (g_client && g_appId == uid) {
        return;
    }
    g_appId = uid;
    if (!g_client) {
        g_client = std::make_shared<discordpp::Client>();
        g_client->AddLogCallback(
            [](std::string message, discordpp::LoggingSeverity severity) {
                if (severity >= discordpp::LoggingSeverity::Warning) {
                    LOGI("[SDK %d] %s", static_cast<int>(severity), message.c_str());
                }
            },
            discordpp::LoggingSeverity::Warning
        );
    }
    g_client->SetApplicationId(uid);
    setLastStatus("SDK ready (App ID " + std::to_string(uid) + ")");
    LOGI("Discord Social SDK using App ID %llu", static_cast<unsigned long long>(uid));
}

extern "C" JNIEXPORT void JNICALL
Java_com_delusional_nowplaying_discord_DiscordBridge_nativeUpdatePresence(
    JNIEnv* env,
    jobject /*thiz*/,
    jint activityType,
    jstring jName,
    jstring jDetails,
    jstring jState,
    jlong startTimeMs,
    jstring jLargeImage,
    jstring jLargeText
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_client) {
        setLastStatus("SDK not initialized");
        return;
    }

    std::string name = jstringToStd(env, jName);
    std::string details = jstringToStd(env, jDetails);
    std::string state = jstringToStd(env, jState);
    std::string largeImage = jstringToStd(env, jLargeImage);
    std::string largeText = jstringToStd(env, jLargeText);

    discordpp::Activity activity;
    activity.SetType(mapActivityType(activityType));
    if (!name.empty()) {
        activity.SetName(name);
    }
    if (!details.empty()) {
        activity.SetDetails(details);
    }
    if (!state.empty()) {
        activity.SetState(state);
    }
    if (startTimeMs > 0) {
        discordpp::ActivityTimestamps timestamps;
        timestamps.SetStart(static_cast<uint64_t>(startTimeMs));
        activity.SetTimestamps(timestamps);
    }
    if (!largeImage.empty() || !largeText.empty()) {
        discordpp::ActivityAssets assets;
        if (!largeImage.empty()) assets.SetLargeImage(largeImage);
        if (!largeText.empty()) assets.SetLargeText(largeText);
        activity.SetAssets(assets);
    }

    g_client->UpdateRichPresence(std::move(activity), [name](discordpp::ClientResult result) {
        if (result.Successful()) {
            setLastStatus("Live on Discord: " + name);
            LOGI("Rich Presence updated: %s", name.c_str());
        } else {
            setLastStatus("Discord RPC error: " + result.Error());
            LOGE("Rich Presence failed: %s", result.Error().c_str());
        }
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_delusional_nowplaying_discord_DiscordBridge_nativeClearPresence(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_client) return;
    g_client->ClearRichPresence();
    setLastStatus("Presence cleared");
    LOGI("Rich Presence cleared");
}

extern "C" JNIEXPORT void JNICALL
Java_com_delusional_nowplaying_discord_DiscordBridge_nativeRunCallbacks(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    bool ready = false;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        ready = (g_client != nullptr);
    }
    if (!ready) return;
    discordpp::RunCallbacks();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_delusional_nowplaying_discord_DiscordBridge_nativeGetLastStatus(
    JNIEnv* env,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_statusMutex);
    return env->NewStringUTF(g_lastStatus.c_str());
}
