/* Java's image classes only ask libawt for field ids at start: enough to read and write PNG files, no drawing. */
#include <jni.h>
#define N(c) JNIEXPORT void JNICALL Java_##c##_initIDs(JNIEnv *e, jclass k) {}
N(java_awt_image_ColorModel) N(java_awt_image_IndexColorModel) N(java_awt_image_BufferedImage) N(java_awt_image_Raster) N(java_awt_image_SampleModel) N(java_awt_image_SinglePixelPackedSampleModel) N(java_awt_image_Kernel)
N(sun_awt_image_ByteComponentRaster) N(sun_awt_image_BytePackedRaster) N(sun_awt_image_IntegerComponentRaster) N(sun_awt_image_ShortComponentRaster) N(sun_java2d_Disposer) N(java_awt_Dimension) N(java_awt_Insets) N(java_awt_Rectangle) N(java_awt_Font) N(java_awt_Toolkit) N(java_awt_Color)
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *v, void *r) { return JNI_VERSION_1_2; }
