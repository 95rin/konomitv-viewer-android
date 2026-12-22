#include <jni.h>
#include <android/log.h>
#include <aribcaption/aribcaption.hpp>
#include <memory>
#include <vector>

using namespace aribcaption;

namespace {
struct CaptionPlane {
    Context context;
    Decoder decoder{context};
    Renderer renderer{context};

    bool Initialize(CaptionType type) {
        return decoder.Initialize(EncodingScheme::kAuto, type) &&
            renderer.Initialize(type) && renderer.SetFrameSize(960, 540);
    }
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_jp_qko_konomitvviewer_NativeCaption_create(JNIEnv*, jobject, jboolean superimpose) {
    auto plane = std::make_unique<CaptionPlane>();
    auto type = superimpose ? CaptionType::kSuperimpose : CaptionType::kCaption;
    if (!plane->Initialize(type)) {
        __android_log_print(ANDROID_LOG_WARN, "AribCaption", "Renderer initialization failed");
        return 0;
    }
    return reinterpret_cast<jlong>(plane.release());
}

extern "C" JNIEXPORT void JNICALL
Java_jp_qko_konomitvviewer_NativeCaption_destroy(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<CaptionPlane*>(handle);
}

extern "C" JNIEXPORT void JNICALL
Java_jp_qko_konomitvviewer_NativeCaption_append(JNIEnv* env, jobject, jlong handle,
                                              jbyteArray bytes, jlong pts) {
    auto& plane = *reinterpret_cast<CaptionPlane*>(handle);
    std::vector<uint8_t> data(env->GetArrayLength(bytes));
    env->GetByteArrayRegion(bytes, 0, data.size(), reinterpret_cast<jbyte*>(data.data()));
    DecodeResult result;
    if (plane.decoder.Decode(data.data(), data.size(), pts, result) == DecodeStatus::kGotCaption) {
        // Kotlin feeds only samples due at the current position. Only the latest
        // decoded statement (including an explicit clear) can still be visible.
        plane.renderer.Flush();
        plane.renderer.AppendCaption(std::move(*result.caption));
    }
}

extern "C" JNIEXPORT jobject JNICALL
Java_jp_qko_konomitvviewer_NativeCaption_render(JNIEnv* env, jobject, jlong handle, jlong pts) {
    auto& renderer = reinterpret_cast<CaptionPlane*>(handle)->renderer;
    RenderResult result;
    renderer.Render(pts, result);
    jclass imageClass = env->FindClass("jp/qko/konomitvviewer/CaptionImage");
    jmethodID imageConstructor = env->GetMethodID(imageClass, "<init>", "(IIII[I)V");
    jobjectArray images = env->NewObjectArray(result.images.size(), imageClass, nullptr);
    if (!images) return nullptr;
    for (size_t i = 0; i < result.images.size(); ++i) {
        const auto& image = result.images[i];
        std::vector<jint> argb(image.width * image.height);
        for (int y = 0; y < image.height; ++y) {
            for (int x = 0; x < image.width; ++x) {
                const auto* rgba = image.bitmap.data() + y * image.stride + x * 4;
                argb[y * image.width + x] = static_cast<jint>(
                    (uint32_t(rgba[3]) << 24) | (uint32_t(rgba[0]) << 16) |
                    (uint32_t(rgba[1]) << 8) | rgba[2]);
            }
        }
        jintArray pixels = env->NewIntArray(argb.size());
        if (!pixels) return nullptr;
        env->SetIntArrayRegion(pixels, 0, argb.size(), argb.data());
        jobject region = env->NewObject(imageClass, imageConstructor, image.dst_x, image.dst_y,
                                        image.width, image.height, pixels);
        env->SetObjectArrayElement(images, i, region);
        env->DeleteLocalRef(region);
        env->DeleteLocalRef(pixels);
    }
    jclass frameClass = env->FindClass("jp/qko/konomitvviewer/CaptionFrame");
    jmethodID frameConstructor = env->GetMethodID(
        frameClass, "<init>", "(JJ[Ljp/qko/konomitvviewer/CaptionImage;)V");
    return env->NewObject(frameClass, frameConstructor, result.pts, result.duration, images);
}
