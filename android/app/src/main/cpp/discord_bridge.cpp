#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"
#include <jni.h>
#include <memory>
#include <string>

// Toutes les fonctions sont appelées depuis le thread principal.
static std::shared_ptr<discordpp::Client> client;
static std::string status = "En attente d'un titre";
static uint64_t appId = 0;

// Les textes arrivent en UTF-8 standard (les emojis restent valides).
static std::string text(JNIEnv *env, jbyteArray bytes) {
    std::string out(env->GetArrayLength(bytes), '\0');
    if (!out.empty())
        env->GetByteArrayRegion(bytes, 0, out.size(), reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_app_localtune_DiscordPresence_##name

JNI(void, nativeInit)(JNIEnv *, jobject, jlong id) {
    if (client) return;
    appId = static_cast<uint64_t>(id);
    client = std::make_shared<discordpp::Client>();
    client->SetApplicationId(appId);
}

JNI(void, nativeUpdate)(JNIEnv *env, jobject, jbyteArray title, jbyteArray artist,
                        jbyteArray image, jlong start, jlong end) {
    if (!client) return;
    discordpp::Activity activity;
    activity.SetName("Sillon");
    activity.SetType(discordpp::ActivityTypes::Listening);
    activity.SetDetails(text(env, title));
    activity.SetState(text(env, artist));
    std::string url = text(env, image);
    if (!url.empty()) {
        discordpp::ActivityAssets assets;
        assets.SetLargeImage(url);
        activity.SetAssets(assets);
    }
    discordpp::ActivityTimestamps time;
    time.SetStart(static_cast<uint64_t>(start));
    time.SetEnd(static_cast<uint64_t>(end));
    activity.SetTimestamps(time);
    client->UpdateRichPresence(std::move(activity), [](discordpp::ClientResult result) {
        status = result.Successful() ? "Activité envoyée" : "Erreur : " + result.Error();
    });
}

JNI(void, nativeClear)(JNIEnv *, jobject) {
    if (client) client->ClearRichPresence();
}

JNI(jbyteArray, nativePoll)(JNIEnv *env, jobject) {
    discordpp::RunCallbacks();
    jbyteArray out = env->NewByteArray(status.size());
    env->SetByteArrayRegion(out, 0, status.size(), reinterpret_cast<const jbyte *>(status.data()));
    return out;
}
