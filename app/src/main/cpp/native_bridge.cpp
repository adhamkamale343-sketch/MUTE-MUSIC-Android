#include "df3.h"
#include <jni.h>
#include <android/log.h>
#define TAG "MuteMusicNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
extern "C" JNIEXPORT jlong JNICALL Java_com_mutemusic_app_DeepFilterNet3_nativeCreate(JNIEnv *env,jobject,jbyteArray weights){
 if(!weights)return 0; jsize size=env->GetArrayLength(weights); jbyte* bytes=env->GetByteArrayElements(weights,nullptr); if(!bytes)return 0;
 Df3* model=df3_create(bytes,static_cast<size_t>(size)); env->ReleaseByteArrayElements(weights,bytes,JNI_ABORT); if(!model)LOGE("df3 weights failed validation"); return reinterpret_cast<jlong>(model);
}
extern "C" JNIEXPORT void JNICALL Java_com_mutemusic_app_DeepFilterNet3_nativeProcess(JNIEnv* env,jobject,jlong handle,jfloatArray input,jfloatArray output){
 if(handle==0||!input||!output||env->GetArrayLength(input)!=512||env->GetArrayLength(output)!=512)return;
 float in[512],out[512]; env->GetFloatArrayRegion(input,0,512,in); if(env->ExceptionCheck())return; df3_run(reinterpret_cast<Df3*>(handle),in,out); env->SetFloatArrayRegion(output,0,512,out);
}
extern "C" JNIEXPORT void JNICALL Java_com_mutemusic_app_DeepFilterNet3_nativeDestroy(JNIEnv*,jobject,jlong handle){if(handle)df3_destroy(reinterpret_cast<Df3*>(handle));}
