// NOTE: we deliberately do not #include <jni.h>.
// Termux's OpenJDK exposes jni.h in $PREFIX/include but its companion
// jni_md.h lives in $PREFIX/include/linux, which is not on the default
// include path. Including <jni.h> therefore fails here.
// This stub only needs an ABI-correct symbol: JNIEnv* and jclass are plain
// pointers and jint is a signed 32-bit integer.
// No library headers are needed either: spelling the 32-bit return type as
// int avoids <cstdint> (int is 32-bit on every Android ABI).

// Task 3 stub only. Task 7 replaces this translation unit with the
// /dev/uinput (or /dev/uhid) virtual stylus driver.
//
// Java: package com.example.hs610bridge; object NativeProbe
//       private external fun pointerSize(): Int
// One definition inside a braced linkage block. The attribute is written
// directly instead of through a macro: identical codegen, but linters that
// inspect the first token after `extern "C" {` no longer trip on it.
extern "C" {

__attribute__((visibility("default")))
int Java_com_example_hs610bridge_NativeProbe_pointerSize(void *, void *) {
    return static_cast<int>(sizeof(void *));
}

}
