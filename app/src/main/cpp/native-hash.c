// JNI bridge between com.mist.launcher.data.NativeHash and rcheevos' rc_hash_generate_from_file.
//
// rcheevos does its own file I/O through a swappable rc_hash_filereader_t (open/seek/tell/read/close,
// stdio-shaped) rather than taking a buffer: that's what lets a single rc_hash_generate_from_file call
// hash a multi-gigabyte disc image by reading only the handful of sectors its platform's algorithm
// actually needs. Android ROMs live behind content:// URIs (SAF), not real paths fopen() can open, so
// this file implements that reader by calling back into NativeHash, which does the real
// ContentResolver-based positioned read — the same approach the panel's own Kotlin code used for its
// one hand-ported algorithm (Nintendo DS) before this, just generalized to every platform at once.
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "rc_hash.h"

static JavaVM* g_vm = NULL;
static jobject g_bridge = NULL;
static jmethodID g_openMethod;
static jmethodID g_sizeMethod;
static jmethodID g_readMethod;
static jmethodID g_closeMethod;

typedef struct {
  jlong handle;
  int64_t position;
  int64_t size;
} file_ctx_t;

static JNIEnv* current_env(void) {
  JNIEnv* env = NULL;
  (*g_vm)->GetEnv(g_vm, (void**)&env, JNI_VERSION_1_6);
  return env;
}

static void* bridge_open(const char* path) {
  JNIEnv* env = current_env();
  jstring jpath = (*env)->NewStringUTF(env, path);
  jlong handle = (*env)->CallLongMethod(env, g_bridge, g_openMethod, jpath);
  (*env)->DeleteLocalRef(env, jpath);
  if (handle < 0) return NULL;

  file_ctx_t* ctx = (file_ctx_t*)malloc(sizeof(file_ctx_t));
  ctx->handle = handle;
  ctx->position = 0;
  ctx->size = (*env)->CallLongMethod(env, g_bridge, g_sizeMethod, handle);
  return ctx;
}

static void bridge_seek(void* file_handle, int64_t offset, int origin) {
  file_ctx_t* ctx = (file_ctx_t*)file_handle;
  switch (origin) {
    case SEEK_SET: ctx->position = offset; break;
    case SEEK_CUR: ctx->position += offset; break;
    case SEEK_END: ctx->position = ctx->size + offset; break;
  }
}

static int64_t bridge_tell(void* file_handle) {
  return ((file_ctx_t*)file_handle)->position;
}

static size_t bridge_read(void* file_handle, void* buffer, size_t requested_bytes) {
  file_ctx_t* ctx = (file_ctx_t*)file_handle;
  JNIEnv* env = current_env();
  jbyteArray array = (*env)->NewByteArray(env, (jsize)requested_bytes);
  jint got = (*env)->CallIntMethod(env, g_bridge, g_readMethod, ctx->handle, ctx->position, array, (jint)requested_bytes);
  if (got > 0) {
    (*env)->GetByteArrayRegion(env, array, 0, got, (jbyte*)buffer);
    ctx->position += got;
  }
  (*env)->DeleteLocalRef(env, array);
  return got > 0 ? (size_t)got : 0;
}

static void bridge_close(void* file_handle) {
  file_ctx_t* ctx = (file_ctx_t*)file_handle;
  JNIEnv* env = current_env();
  (*env)->CallVoidMethod(env, g_bridge, g_closeMethod, ctx->handle);
  free(ctx);
}

JNIEXPORT void JNICALL
Java_com_mist_launcher_data_NativeHash_nativeInit(JNIEnv* env, jobject thiz, jobject bridge) {
  (void)thiz;
  (*env)->GetJavaVM(env, &g_vm);
  g_bridge = (*env)->NewGlobalRef(env, bridge);

  jclass cls = (*env)->GetObjectClass(env, g_bridge);
  g_openMethod = (*env)->GetMethodID(env, cls, "openFile", "(Ljava/lang/String;)J");
  g_sizeMethod = (*env)->GetMethodID(env, cls, "sizeOf", "(J)J");
  g_readMethod = (*env)->GetMethodID(env, cls, "readAt", "(JJ[BI)I");
  g_closeMethod = (*env)->GetMethodID(env, cls, "closeFile", "(J)V");
  (*env)->DeleteLocalRef(env, cls);

  static rc_hash_filereader_t reader;
  reader.open = bridge_open;
  reader.seek = bridge_seek;
  reader.tell = bridge_tell;
  reader.read = bridge_read;
  reader.close = bridge_close;
  rc_hash_init_custom_filereader(&reader);
}

JNIEXPORT jstring JNICALL
Java_com_mist_launcher_data_NativeHash_nativeHash(JNIEnv* env, jobject thiz, jint console_id, jstring path) {
  (void)thiz;
  const char* path_utf8 = (*env)->GetStringUTFChars(env, path, NULL);

  char hash[33];
  int ok = rc_hash_generate_from_file(hash, (uint32_t)console_id, path_utf8);

  (*env)->ReleaseStringUTFChars(env, path, path_utf8);
  if (!ok) return NULL;
  return (*env)->NewStringUTF(env, hash);
}
