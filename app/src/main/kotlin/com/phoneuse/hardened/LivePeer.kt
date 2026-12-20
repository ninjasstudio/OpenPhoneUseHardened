package com.phoneuse.hardened

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer

/** One explicitly approved session. Serialize native resource ownership on the main looper.
 * WebRTC callbacks post back here, so teardown never runs inside a native callback. */
internal class LivePeer(
    private val context: Context,
    private val runId: Long,
    private val projection: Intent?,
    private val started: () -> Unit,
    private val terminated: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var disposed = false
    private var negotiate: ((String) -> String)? = null
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var audio: AudioSource? = null
    private var microphone: AudioTrack? = null
    private var video: VideoSource? = null
    private var screen: VideoTrack? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var texture: SurfaceTextureHelper? = null
    private var events: DataChannel? = null

    private fun dispatch(action: () -> Unit) {
        main.post {
            if (disposed) return@post
            try { action() } catch (_: Exception) { terminated("Media session failed. Check permissions and History.") }
        }
    }

    private fun failed() = dispatch { terminated("Live connection lost") }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) dispatch { exchange() }
        }
        override fun onIceCandidate(candidate: IceCandidate) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: MediaStream) {}
        override fun onRemoveStream(stream: MediaStream) {}
        override fun onDataChannel(channel: DataChannel) {}
        override fun onRenegotiationNeeded() {}
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            when (state) {
                PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> failed()
                else -> Unit
            }
        }
    }

    private val sdp = object : SdpObserver {
        override fun onCreateSuccess(offer: SessionDescription) = dispatch { peer?.setLocalDescription(this, offer) }
        override fun onSetSuccess() {}
        override fun onCreateFailure(reason: String) = failed()
        override fun onSetFailure(reason: String) = failed()
    }

    private val channelObserver = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) {}
        override fun onStateChange() = dispatch {
            when (events?.state()) {
                DataChannel.State.CLOSED, DataChannel.State.CLOSING -> terminated("Live session closed")
                else -> Unit
            }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            if (buffer.binary || buffer.data.remaining() > 262144) return
            val raw = Charsets.UTF_8.decode(buffer.data).toString()
            dispatch {
                val event = JSONObject(raw)
                when (event.optString("type")) {
                    "session.started" -> {
                        Core.call("LiveEvent", "run" to runId, "event" to event)
                        if (projection != null) startCapture(projection)
                        microphone?.setEnabled(true)
                        started()
                    }
                    "session.input_transcript.delta", "session.output_transcript.delta" ->
                        Core.call("LiveEvent", "run" to runId, "event" to event)
                    "session.closed" -> terminated("Live session ended")
                    "error", "session.error" -> terminated("Live service reported an error")
                }
            }
        }
    }

    fun connect(exchangeOffer: (String) -> String) {
        negotiate = exchangeOffer
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
            .setInjectableLogger({ _, _, _ -> }, Logging.Severity.LS_NONE)
            .createInitializationOptions())
        val builder = PeerConnectionFactory.builder()
        if (projection != null) {
            val display = EglBase.create()
            egl = display
            builder.setVideoEncoderFactory(DefaultVideoEncoderFactory(display.eglBaseContext, false, false))
        }
        val device = JavaAudioDeviceModule.builder(context)
            .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                override fun onWebRtcAudioRecordInitError(message: String?) = failed()
                override fun onWebRtcAudioRecordStartError(code: JavaAudioDeviceModule.AudioRecordStartErrorCode?, message: String?) = failed()
                override fun onWebRtcAudioRecordError(message: String?) = failed()
            }).createAudioDeviceModule()
        val f = try { builder.setAudioDeviceModule(device).createPeerConnectionFactory() } finally { device.release() }
        factory = f
        val pc = checkNotNull(f.createPeerConnection(PeerConnection.RTCConfiguration(emptyList()), observer))
        peer = pc
        val source = f.createAudioSource(MediaConstraints())
        audio = source
        val mic = f.createAudioTrack("voice", source)
        microphone = mic
        mic.setEnabled(false)
        pc.addTransceiver(mic)
        if (projection != null) {
            val frames = f.createVideoSource(true)
            video = frames
            val track = f.createVideoTrack("screen", frames)
            screen = track
            val sender = pc.addTransceiver(track,
                RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY))
            val codecs = f.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs.filter {
                it.name.equals("rtx", true) || (it.name.equals("H264", true) && it.parameters["packetization-mode"] == "1")
            }
            if (codecs.none { it.name.equals("H264", true) } || sender.setCodecPreferences(codecs).isError) {
                terminated("Screen sharing needs H.264. Try voice only.")
                return
            }
        }
        events = pc.createDataChannel("oai-events", DataChannel.Init()).also { it.registerObserver(channelObserver) }
        pc.createOffer(sdp, MediaConstraints())
    }

    private fun exchange() {
        val exchangeOffer = negotiate ?: return
        negotiate = null
        val offer = checkNotNull(peer?.localDescription).description
        Thread {
            try {
                val answer = exchangeOffer(offer)
                dispatch { peer?.setRemoteDescription(sdp, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
            } catch (_: Exception) {
                dispatch { terminated("Could not connect. Check API access and History.") }
            }
        }.start()
    }

    private fun startCapture(grant: Intent) {
        val capture = ScreenCapturerAndroid(grant, object : MediaProjection.Callback() {
            override fun onStop() = dispatch { terminated("Screen sharing stopped") }
        })
        val helper = checkNotNull(SurfaceTextureHelper.create("Screen capture", checkNotNull(egl).eglBaseContext))
        texture = helper
        val source = checkNotNull(video)
        capture.initialize(helper, context, source.capturerObserver)
        capturer = capture
        val bounds = context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        val scale = minOf(1.0, 1280.0 / maxOf(bounds.width(), bounds.height()))
        val w = (bounds.width() * scale).toInt() and -2
        val h = (bounds.height() * scale).toInt() and -2
        source.adaptOutputFormat(w, h, 10)
        capture.startCapture(w, h, 10)
    }

    fun close() {
        if (disposed) return
        disposed = true
        negotiate = null
        microphone?.setEnabled(false)
        screen?.setEnabled(false)
        runCatching { capturer?.stopCapture() }
        capturer?.dispose()
        texture?.dispose()
        events?.let {
            it.unregisterObserver()
            if (it.state() == DataChannel.State.OPEN) {
                it.send(DataChannel.Buffer(ByteBuffer.wrap("""{"type":"session.close"}""".toByteArray()), false))
            }
            it.dispose()
        }
        peer?.dispose()
        microphone?.dispose()
        screen?.dispose()
        audio?.dispose()
        video?.dispose()
        factory?.dispose()
        egl?.release()
    }
}
