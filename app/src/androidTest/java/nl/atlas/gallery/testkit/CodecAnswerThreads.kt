package nl.atlas.gallery.testkit

import android.util.Log

/**
 * #2467: eight threads of the test process answer the emulator's codec services, in place of one.
 *
 * When a video decoder is released while one more picture of it is ready, two threads inside Android's own codec code
 * can wait for each other for ever: the answer thread (`CCodec::onWorkDone`) ends the released decoder's looper with
 * the lock of its work queue in hand, and that looper's thread waits for the lock. The emulator's codec services are
 * of the older kind (HIDL), for which an app has one answer thread. Without it no video shows a picture and every
 * encoder stops after its four input buffers until the process ends, so the rest of the shard failed.
 *
 * It happens about once in 3,700 releases under load, and stopping the decoder first does not prevent it. With eight
 * threads it costs one of them (run 53274242286). The call is not public; the emulator script lets it through with
 * `hidden_api_blacklist_exemptions`, for this one class.
 */
internal object CodecAnswerThreads {
    private const val COUNT = 8L

    fun raise() {
        Class.forName("android.os.HwBinder")
            .getMethod("configureRpcThreadpool", Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .invoke(null, COUNT, false)
        // A warning, so that the codec log of the shard keeps it.
        Log.w(BASELINE_LOG_TAG, "$COUNT threads answer the codec services (#2467)")
    }
}
