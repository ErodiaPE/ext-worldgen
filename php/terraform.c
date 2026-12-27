/* Optional Java 21 engine. PHP workers attach to a single in-process JVM. */
#include <php.h>
#include <Zend/zend_exceptions.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#ifdef PHP_WIN32
# include <windows.h>
static SRWLOCK lock = SRWLOCK_INIT;
# define LOCK() AcquireSRWLockExclusive(&lock)
# define UNLOCK() ReleaseSRWLockExclusive(&lock)
# define JVM_SUFFIX "/bin/server/jvm.dll"
#else
# include <dlfcn.h>
# include <pthread.h>
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
# define LOCK() pthread_mutex_lock(&lock)
# define UNLOCK() pthread_mutex_unlock(&lock)
# define JVM_SUFFIX "/lib/server/libjvm.so"
#endif

typedef jint (JNICALL *create_vm_fn)(JavaVM **, void **, void *);
static JavaVM *vm;
static jclass engine;
static jmethodID generate;
static char startup_failure[1024];

static create_vm_fn load_vm(const char *home)
{
    char path[MAXPATHLEN];
    if (!home || !*home) home = getenv("JAVA_HOME");
    if (!home || !*home || strlen(home) + sizeof(JVM_SUFFIX) > sizeof(path)) return NULL;
    snprintf(path, sizeof(path), "%s%s", home, JVM_SUFFIX);
#ifdef PHP_WIN32
    HMODULE library = LoadLibraryExA(path, NULL, LOAD_WITH_ALTERED_SEARCH_PATH);
    return library ? (create_vm_fn)GetProcAddress(library, "JNI_CreateJavaVM") : NULL;
#else
    void *library = dlopen(path, RTLD_NOW | RTLD_GLOBAL);
    return library ? (create_vm_fn)dlsym(library, "JNI_CreateJavaVM") : NULL;
#endif
}

/* Clear the pending exception before using JNI again. */
static void describe_failure(JNIEnv *env, char *error, size_t size, const char *fallback)
{
    snprintf(error, size, "%s", fallback);
    jthrowable thrown = (*env)->ExceptionOccurred(env);
    if (!thrown) return;
    (*env)->ExceptionClear(env);
    jclass type = (*env)->GetObjectClass(env, thrown);
    jmethodID describe = type ? (*env)->GetMethodID(env, type, "toString", "()Ljava/lang/String;") : NULL;
    jstring message = describe ? (jstring)(*env)->CallObjectMethod(env, thrown, describe) : NULL;
    if (message && !(*env)->ExceptionCheck(env)) {
        const char *text = (*env)->GetStringUTFChars(env, message, NULL);
        if (text) {
            snprintf(error, size, "%s: %s", fallback, text);
            (*env)->ReleaseStringUTFChars(env, message, text);
        }
    }
    (*env)->ExceptionClear(env);
}

static void initialize(const char *dir, const char *home)
{
    const char prefix[] = "-Djava.class.path=";
    const char jar[] = "/erodia-terraform.jar";
    char classpath[MAXPATHLEN];
    if (!dir || !*dir || strlen(dir) + sizeof(prefix) + sizeof(jar) > sizeof(classpath)) {
        snprintf(startup_failure, sizeof(startup_failure), "Set worldgen.terraform_dir to the absolute engine directory");
        return;
    }
    create_vm_fn create = load_vm(home);
    if (!create) {
        snprintf(startup_failure, sizeof(startup_failure), "Cannot load Java 21 from worldgen.java_home or JAVA_HOME");
        return;
    }
    snprintf(classpath, sizeof(classpath), "%s%s%s", prefix, dir, jar);
    JavaVMOption options[] = {
        {classpath, NULL}, {"-Xrs", NULL}, {"-Xmx1024m", NULL},
        {"-Djava.awt.headless=true", NULL}, {"-XX:+UseSerialGC", NULL}
    };
    JavaVMInitArgs args = {JNI_VERSION_1_8, sizeof(options) / sizeof(*options), options, JNI_FALSE};
    JNIEnv *env = NULL;
    jint status = create(&vm, (void **)&env, &args);
    if (status != JNI_OK) {
        snprintf(startup_failure, sizeof(startup_failure), "Cannot initialize JVM (JNI status %d)", status);
        return;
    }

    jclass local = (*env)->FindClass(env, "erodia/worldgen/TerraformEngine");
    if (local) {
        engine = (jclass)(*env)->NewGlobalRef(env, local);
    }
    if (engine) {
        generate = (*env)->GetStaticMethodID(env, engine, "generate", "(JZII)[B");
    }
    jmethodID init = generate ? (*env)->GetStaticMethodID(env, engine, "init", "(Ljava/lang/String;)V") : NULL;
    jstring path = init ? (*env)->NewStringUTF(env, dir) : NULL;
    if (path) (*env)->CallStaticVoidMethod(env, engine, init, path);
    if (!path || (*env)->ExceptionCheck(env)) {
        describe_failure(env, startup_failure, sizeof(startup_failure), "TerraformGenerator initialization failed");
    }
    /* A JVM cannot be recreated after DestroyJavaVM. Keep it until process exit. */
    (*vm)->DetachCurrentThread(vm);
}

zend_string *ewg_terraform(int64_t seed, int structures, int32_t x, int32_t z, const char *dir, const char *home)
{
    LOCK();
    if (!vm && !startup_failure[0]) initialize(dir, home);
    UNLOCK();
    if (startup_failure[0]) {
        zend_throw_exception(zend_ce_exception, startup_failure, 0);
        return NULL;
    }

    JNIEnv *env = NULL;
    if ((*vm)->AttachCurrentThreadAsDaemon(vm, (void **)&env, NULL) != JNI_OK) {
        zend_throw_exception(zend_ce_exception, "Cannot attach PHP worker to Java VM", 0);
        return NULL;
    }
    jbyteArray result = (jbyteArray)(*env)->CallStaticObjectMethod(env, engine, generate,
        (jlong)seed, structures ? JNI_TRUE : JNI_FALSE, (jint)x, (jint)z);
    zend_string *data = NULL;
    if (result && !(*env)->ExceptionCheck(env)) {
        jsize size = (*env)->GetArrayLength(env, result);
        if (size > 0 && size <= 2097152) {
            data = zend_string_alloc((size_t)size, 0);
            (*env)->GetByteArrayRegion(env, result, 0, size, (jbyte *)ZSTR_VAL(data));
            ZSTR_VAL(data)[size] = '\0';
        }
    }
    if (!data || (*env)->ExceptionCheck(env)) {
        char error[1024];
        if (data) zend_string_release(data);
        describe_failure(env, error, sizeof(error), "TerraformGenerator failed");
        (*vm)->DetachCurrentThread(vm);
        zend_throw_exception(zend_ce_exception, error, 0);
        return NULL;
    }
    (*vm)->DetachCurrentThread(vm);
    return data;
}
