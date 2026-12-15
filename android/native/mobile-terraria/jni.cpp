#include <jni.h>
#include <lz4.h>

extern "C" {
typedef int (*RsProgressFn)(const char *stage, int current, int total, void *userdata);
int rs_terraria_convert(
    const char *workspace,
    const char *output,
    int mode,
    RsProgressFn progress_cb,
    void *userdata,
    char **out_report,
    char **out_error);
void rs_terraria_free_string(char *ptr);
}

namespace {
struct JniProgressCtx {
    JNIEnv *env;
    jobject callback;
    jmethodID update;
};

int jni_progress_cb(const char *stage, int current, int total, void *userdata)
{
    auto *ctx = static_cast<JniProgressCtx *>(userdata);
    jstring label = ctx->env->NewStringUTF(stage);
    if (label == nullptr) {
        return -1;
    }
    const jboolean active = ctx->env->CallBooleanMethod(ctx->callback, ctx->update, label, current, total);
    ctx->env->DeleteLocalRef(label);
    if (ctx->env->ExceptionCheck()) {
        return -1;
    }
    return active != JNI_FALSE ? 1 : 0;
}

void throw_io_exception(JNIEnv *env, const char *message)
{
    if (!env->ExceptionCheck()) {
        jclass cls = env->FindClass("java/io/IOException");
        if (cls != nullptr) {
            env->ThrowNew(cls, message ? message : "Mobile Terraria conversion failed");
            env->DeleteLocalRef(cls);
        }
    }
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_app_com_tmlpocket_feature_installation_MobileTerrariaConverter_convertNative(
    JNIEnv *env, jobject, jstring workspace, jstring output, jobject callback, jint mode)
{
    if (workspace == nullptr || output == nullptr || callback == nullptr) {
        throw_io_exception(env, "Unable to read converter path");
        return nullptr;
    }
    jclass type = env->GetObjectClass(callback);
    if (type == nullptr) {
        throw_io_exception(env, "Mobile conversion progress method is missing");
        return nullptr;
    }
    jmethodID update = env->GetMethodID(type, "update", "(Ljava/lang/String;II)Z");
    env->DeleteLocalRef(type);
    if (update == nullptr) {
        throw_io_exception(env, "Mobile conversion progress method is missing");
        return nullptr;
    }

    const char *ws_chars = env->GetStringUTFChars(workspace, nullptr);
    if (ws_chars == nullptr) {
        throw_io_exception(env, "Unable to read converter path");
        return nullptr;
    }
    const char *out_chars = env->GetStringUTFChars(output, nullptr);
    if (out_chars == nullptr) {
        env->ReleaseStringUTFChars(workspace, ws_chars);
        throw_io_exception(env, "Unable to read converter path");
        return nullptr;
    }

    JniProgressCtx ctx{env, callback, update};
    char *report = nullptr;
    char *error = nullptr;
    const int rc = rs_terraria_convert(ws_chars, out_chars, mode, jni_progress_cb, &ctx, &report, &error);

    env->ReleaseStringUTFChars(output, out_chars);
    env->ReleaseStringUTFChars(workspace, ws_chars);

    if (rc != 0) {
        throw_io_exception(env, error);
        rs_terraria_free_string(error);
        rs_terraria_free_string(report);
        return nullptr;
    }

    jstring result = env->NewStringUTF(report ? report : "");
    rs_terraria_free_string(report);
    rs_terraria_free_string(error);
    return result;
}

extern "C" JNIEXPORT int tml_pe_decode_lz4(const void *source, int sourceLength, void *output, int outputLength)
{
    if (!source || !output || sourceLength <= 0 || outputLength <= 0) return -1;
    return LZ4_decompress_safe(static_cast<const char *>(source), static_cast<char *>(output),
        sourceLength, outputLength);
}
