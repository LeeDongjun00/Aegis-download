#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <time.h>
#include <yara.h>
#include <libchdr/chd.h>

static pthread_once_t once = PTHREAD_ONCE_INIT;
static YR_RULES *rules;
static void initialize(void) {
    YR_COMPILER *compiler = NULL;
    if (yr_initialize() || yr_compiler_create(&compiler)) return;
    const char *source =
        "rule AccessibilityTextNetwork { strings: $a=\"onAccessibilityEvent\" $b=\"getRootInActiveWindow\" $c=\"getText\" $d=\"Ljava/net/Socket;\" condition: ($a or $b) and $c and $d } "
        "rule ShellNetwork { strings: $a=\"Ljava/lang/ProcessBuilder;\" $b=\"Ljava/net/Socket;\" $c=\"/system/bin/sh\" condition: all of them } "
        "rule SystemRemount { strings: $a=\"mount -o remount\" $b=\"/system/xbin/su\" $c=\"/system/bin/su\" condition: $a and ($b or $c) }";
    if (!yr_compiler_add_string(compiler, source, NULL)) yr_compiler_get_rules(compiler, &rules);
    yr_compiler_destroy(compiler);
}
static int match(YR_SCAN_CONTEXT *context,int message,void *data,void *user) {
    if (message == CALLBACK_MSG_RULE_MATCHING) {
        *(const char **)user = ((YR_RULE *)data)->identifier;
        return CALLBACK_ABORT;
    }
    return CALLBACK_CONTINUE;
}
JNIEXPORT jstring JNICALL Java_dev_dualos_aegis_NativeInspection_match(JNIEnv *env,jclass cls,jobject buffer) {
    pthread_once(&once,initialize);
    const char *hit = "";
    void *bytes = (*env)->GetDirectBufferAddress(env,buffer);
    jlong size = (*env)->GetDirectBufferCapacity(env,buffer);
    if (!rules || !bytes || size<0 || yr_rules_scan_mem(rules,bytes,size,0,match,&hit,8)) {
        (*env)->ThrowNew(env,(*env)->FindClass(env,"java/io/IOException"),"YARA 검사 미완료");
        return NULL;
    }
    return (*env)->NewStringUTF(env,hit);
}
JNIEXPORT jlong JNICALL Java_dev_dualos_aegis_NativeInspection_decode(JNIEnv *env,jclass cls,jint source,jint target) {
    FILE *in=fdopen(dup(source),"rb");
    chd_file *disc=NULL;
    unsigned char *buffer=NULL;
    jlong result=-1;
    if (!in || fseek(in,0,SEEK_SET) || chd_open_file(in,CHD_OPEN_READ,NULL,&disc)!=CHDERR_NONE) goto done;
    const chd_header *h=chd_get_header(disc);
    if (!h->logicalbytes || h->logicalbytes>2147483648ULL || !h->hunkbytes || h->hunkbytes>16*1024*1024) goto done;
    buffer=malloc(h->hunkbytes);
    if (!buffer || ftruncate(target,0) || lseek(target,0,SEEK_SET)<0) goto done;
    struct timespec start,current;
    clock_gettime(CLOCK_MONOTONIC,&start);
    uint64_t left=h->logicalbytes;
    for (uint32_t i=0;left;i++) {
        clock_gettime(CLOCK_MONOTONIC,&current);
        if(current.tv_sec-start.tv_sec>=100 || chd_read(disc,i,buffer)!=CHDERR_NONE) goto done;
        size_t n=left<h->hunkbytes?(size_t)left:h->hunkbytes;
        if(write(target,buffer,n)!=(ssize_t)n)goto done;
        left-=n;
    }
    result=h->logicalbytes;
done:
    free(buffer);
    if(disc)chd_close(disc);
    if(in)fclose(in);
    return result;
}
