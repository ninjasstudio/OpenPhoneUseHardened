package com.phoneuse.hardened

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A separate self-instrumenting APK, built without Provider, a credential or signaling.
 * Exercise the actual Android WebRTC library, offer gathering, Rust and JNI together. */
class OfferTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val offered = CountDownLatch(1)
        var valid = false
        var session: LivePeer? = null
        android.util.Log.i("OfferTest", "Starting Rust engine")
        val run = Core.start(json("route" to "LIVE", "mode" to 4, "draft" to ""))
        runOnMainSync {
            android.util.Log.i("OfferTest", "Creating WebRTC peer")
            val peer = LivePeer(targetContext, run, null, {}, { offered.countDown() })
            session = peer
            peer.connect { sdp ->
                android.util.Log.i("OfferTest", "Validating gathered offer")
                try {
                    val request = Core.call("Offer", "run" to run, "sdp" to sdp)
                    valid = request.getString("body").contains("gpt-6.3-astra") &&
                        sdp.contains("m=audio") && !sdp.contains("m=video")
                } finally { offered.countDown() }
                error("End the offline test before signaling")
            }
        }
        val completed = offered.await(30, TimeUnit.SECONDS)
        android.util.Log.i("OfferTest", "Closing peer")
        runOnMainSync { session?.close() }
        Core.call("Cancel", "run" to run)
        val ok = completed && valid
        finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("offlineOffer", if (ok) "passed" else "failed")
        })
    }
}
