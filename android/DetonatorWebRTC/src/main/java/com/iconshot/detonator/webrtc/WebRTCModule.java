package com.iconshot.detonator.webrtc;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;

import androidx.core.content.ContextCompat;

import com.iconshot.detonator.Detonator;
import com.iconshot.detonator.module.Module;
import com.iconshot.detonator.webrtc.webrtcelement.WebRTCViewElement;

import org.webrtc.AddIceObserver;
import org.webrtc.AudioSource;
import org.webrtc.Camera1Enumerator;
import org.webrtc.Camera2Enumerator;
import org.webrtc.CameraEnumerator;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStreamTrack;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.MediaStream;
import org.webrtc.EglBase;
import org.webrtc.RtpTransceiver;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.VideoCapturer;
import org.webrtc.VideoSource;
import org.webrtc.VideoTrack;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class WebRTCModule extends Module {
    public static EglBase eglBase;
    public static PeerConnectionFactory peerConnectionFactory;

    /*

    A single trackId can correspond to multiple MediaStreamTrack instances.

    Some of these tracks are attached to a PeerConnection, while others are not.

    Tracks that are added to a PeerConnection should NOT be included in
    disposableTrackSet, since the PeerConnection is responsible for disposing them.

    However, tracks that are never attached to a PeerConnection (e.g. renderer-only
    tracks or standalone stream tracks) MUST be added to disposableTrackSet.
    This ensures that when JS calls track.stop(), we explicitly call dispose()
    on all such track instances. Otherwise, they would never be released and
    could lead to resource leaks.

    */

    public static Map<String, Map<String, MediaStreamTrack>> mediaStreamTrackMap = new HashMap<>();
    public static Map<String, Set<MediaStreamTrack>> disposableMediaStreamTrackMap = new HashMap<>();

    public static Map<String, VideoSource> videoSourceMap = new HashMap<>();
    public static Map<String, AudioSource> audioSourceMap = new HashMap<>();

    public static Map<String, VideoCapturer> videoCapturerMap = new HashMap<>();

    public static Map<String, SurfaceTextureHelper> surfaceTextureHelperMap = new HashMap<>();

    public static Map<String, PeerConnection> peerConnectionMap = new HashMap<>();

    public static Map<String, Map<Long, RtpTransceiver>> peerConnectionIdToTransceiverMap = new HashMap<>();

    public static Map<String, RtpTransceiver> transceiverMap = new HashMap<>();

    private static Map<Long, String> transceiverPointerIdToTransceiverIdMap = new HashMap<>();

    private static Map<String, String> trackIdToNativeTrackIdMap = new HashMap<>();
    private static Map<String, String> nativeTrackIdToTrackIdMap = new HashMap<>();

    private Field transceiverNativePointerField;

    public WebRTCModule(Detonator detonator) {
        super(detonator);
    }

    @Override
    public void setUp() {
        try {
            transceiverNativePointerField = RtpTransceiver.class.getDeclaredField("nativeRtpTransceiver");

            transceiverNativePointerField.setAccessible(true);
        } catch (Exception e) {}

        detonator.setElementClass("com.iconshot.detonator.webrtc.view", WebRTCViewElement.class);

        detonator.setRequestListener("com.iconshot.detonator.webrtc::requestVideoPermission", (promise, value, edge) -> {
            boolean hasPermission = ContextCompat.checkSelfPermission(
                    detonator.context,
                    Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED;

            boolean permissionsGranted = hasPermission;

            if (permissionsGranted) {
                promise.resolve(true);

                return;
            }

            WebRTCActivity.permissions = new String[] {Manifest.permission.CAMERA};

            WebRTCActivity.permissionResultCallback = granted -> {
                promise.resolve(granted);
            };

            detonator.context.startActivity(new Intent(detonator.context, WebRTCActivity.class));
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc::requestAudioPermission", (promise, value, edge) -> {
            boolean hasPermission = ContextCompat.checkSelfPermission(
                    detonator.context,
                    Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED;

            boolean permissionsGranted = hasPermission;

            if (permissionsGranted) {
                promise.resolve(true);

                return;
            }

            WebRTCActivity.permissions = new String[] {Manifest.permission.RECORD_AUDIO};

            WebRTCActivity.permissionResultCallback = granted -> {
                promise.resolve(granted);
            };

            detonator.context.startActivity(new Intent(detonator.context, WebRTCActivity.class));
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc::init", (promise, value, edge) -> {
            if (WebRTCModule.eglBase != null) {
                promise.resolve();

                return;
            }

            WebRTCModule.eglBase = EglBase.create();

            PeerConnectionFactory.InitializationOptions options =
                    PeerConnectionFactory.InitializationOptions.builder(detonator.context)
                            .setEnableInternalTracer(true)
                            .createInitializationOptions();

            PeerConnectionFactory.initialize(options);

            EglBase.Context eglBaseContext = WebRTCModule.eglBase.getEglBaseContext();

            WebRTCModule.peerConnectionFactory = PeerConnectionFactory.builder()
                    .setVideoEncoderFactory(
                            new DefaultVideoEncoderFactory(eglBaseContext,
                                    true,
                                    true))
                    .setVideoDecoderFactory(new DefaultVideoDecoderFactory(eglBaseContext))
                    .createPeerConnectionFactory();

            promise.resolve();
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc::destroy", (promise, value, edge) -> {
            if (WebRTCModule.eglBase == null) {
                promise.resolve();

                return;
            }

            WebRTCModule.peerConnectionFactory.dispose();
            WebRTCModule.eglBase.release();

            WebRTCModule.peerConnectionFactory = null;
            WebRTCModule.eglBase = null;

            promise.resolve();
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc::getMedia", (promise, value, edge) -> {
            GetMediaData data = detonator.decode(value, GetMediaData.class);

            boolean useVideo = data.video != null;
            boolean front = data.video != null && data.video.front;
            boolean useAudio = data.audio != null && data.audio;

            String streamId = UUID.randomUUID().toString();

            GetMediaResult result = new GetMediaResult();

            result.streamId = streamId;
            result.tracks = new ArrayList<>();

            if (useVideo) {
                String trackId = UUID.randomUUID().toString();

                EglBase.Context eglBaseContext = WebRTCModule.eglBase.getEglBaseContext();

                VideoCapturer capturer = null;

                CameraEnumerator enumerator;

                if (Camera2Enumerator.isSupported(detonator.context)) {
                    enumerator = new Camera2Enumerator(detonator.context);
                } else {
                    enumerator = new Camera1Enumerator(false);
                }

                for (String deviceName : enumerator.getDeviceNames()) {
                    if (front && enumerator.isFrontFacing(deviceName)) {
                        capturer = enumerator.createCapturer(deviceName, null);

                        break;
                    }

                    if (!front && enumerator.isBackFacing(deviceName)) {
                        capturer = enumerator.createCapturer(deviceName, null);

                        break;
                    }
                }

                VideoSource source = WebRTCModule.peerConnectionFactory.createVideoSource(capturer.isScreencast());

                SurfaceTextureHelper surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBaseContext);

                capturer.initialize(surfaceTextureHelper, detonator.context, source.getCapturerObserver());

                capturer.startCapture(1280, 720, 30);

                VideoTrack rendererTrack = WebRTCModule.peerConnectionFactory.createVideoTrack(trackId, source);

                WebRTCModule.ensureMediaStreamTrackId(trackId);

                Map<String, MediaStreamTrack> trackMap = WebRTCModule.mediaStreamTrackMap.get(trackId);
                Set<MediaStreamTrack> disposableTrackSet = WebRTCModule.disposableMediaStreamTrackMap.get(trackId);

                trackMap.put("renderer", rendererTrack);

                disposableTrackSet.add(rendererTrack);

                WebRTCModule.trackIdToNativeTrackIdMap.put(trackId, trackId);
                WebRTCModule.nativeTrackIdToTrackIdMap.put(trackId, trackId);

                WebRTCModule.videoSourceMap.put(trackId, source);
                WebRTCModule.videoCapturerMap.put(trackId, capturer);
                WebRTCModule.surfaceTextureHelperMap.put(trackId, surfaceTextureHelper);

                GetMediaResultTrack resultTrack = new GetMediaResultTrack();

                resultTrack.id = trackId;
                resultTrack.kind = "video";

                result.tracks.add(resultTrack);
            }

            if (useAudio) {
                String trackId = UUID.randomUUID().toString();

                AudioSource source = WebRTCModule.peerConnectionFactory.createAudioSource(new MediaConstraints());

                WebRTCModule.ensureMediaStreamTrackId(trackId);

                WebRTCModule.trackIdToNativeTrackIdMap.put(trackId, trackId);
                WebRTCModule.nativeTrackIdToTrackIdMap.put(trackId, trackId);

                WebRTCModule.audioSourceMap.put(trackId, source);

                GetMediaResultTrack resultTrack = new GetMediaResultTrack();

                resultTrack.id = trackId;
                resultTrack.kind = "audio";

                result.tracks.add(resultTrack);
            }

            promise.resolve(result);
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.peerconnection::init", (value) -> {
            PeerConnectionInitData data = detonator.decode(value, PeerConnectionInitData.class);

            List<PeerConnection.IceServer> iceServers = new ArrayList<>();

            if (data.configuration != null) {
                if (data.configuration.iceServers != null) {
                    for (PeerConnectionInitDataIceServer tmpIceServer : data.configuration.iceServers) {
                        PeerConnection.IceServer.Builder builder = PeerConnection.IceServer
                                .builder(tmpIceServer.urls);

                        if (tmpIceServer.username != null) {
                            builder.setUsername(tmpIceServer.username);
                        }

                        if (tmpIceServer.credential != null) {
                            builder.setPassword(tmpIceServer.credential);
                        }

                        PeerConnection.IceServer iceServer = builder.createIceServer();

                        iceServers.add(iceServer);
                    }
                }
            }

            PeerConnection.RTCConfiguration configuration = new PeerConnection.RTCConfiguration(iceServers);

            configuration.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;

            PeerConnection peerConnection = peerConnectionFactory.createPeerConnection(configuration, new PeerConnection.Observer() {
                @Override
                public void onConnectionChange(PeerConnection.PeerConnectionState peerConnectionState) {
                    if (!WebRTCModule.peerConnectionMap.containsKey(data.peerConnectionId)) {
                        return;
                    }

                    String state;

                    switch (peerConnectionState) {
                        case CONNECTING: state = "connecting"; break;
                        case CONNECTED: state = "connected"; break;
                        case DISCONNECTED: state = "disconnected"; break;
                        case FAILED: state = "failed"; break;
                        case CLOSED: state = "closed"; break;
                        case NEW:
                        default: state = "new"; break;
                    }

                    PeerConnectionConnectionStateChangeEventData tmpData = new PeerConnectionConnectionStateChangeEventData();

                    tmpData.peerConnectionId = data.peerConnectionId;
                    tmpData.connectionState = state;

                    detonator.send("com.iconshot.detonator.webrtc.peerconnection.connectionstatechange", tmpData);
                }

                @Override
                public void onIceCandidate(IceCandidate candidate) {
                    if (!WebRTCModule.peerConnectionMap.containsKey(data.peerConnectionId)) {
                        return;
                    }

                    PeerConnectionIceCandidateEventData tmpData = new PeerConnectionIceCandidateEventData();

                    tmpData.peerConnectionId = data.peerConnectionId;
                    tmpData.candidate = candidate.sdp;
                    tmpData.sdpMid = candidate.sdpMid;
                    tmpData.sdpMLineIndex = candidate.sdpMLineIndex;

                    detonator.send("com.iconshot.detonator.webrtc.peerconnection.icecandidate", tmpData);
                }

                @Override
                public void onTrack(RtpTransceiver transceiver) {
                    Long transceiverPointerId = getTransceiverPointerId(transceiver);

                    Map<Long, RtpTransceiver> transceiverMap = WebRTCModule.peerConnectionIdToTransceiverMap.get(data.peerConnectionId);

                    if (!transceiverMap.containsKey(transceiverPointerId)) {
                        transceiverMap.put(transceiverPointerId, transceiver);
                    }
                }

                @Override
                public void onSignalingChange(PeerConnection.SignalingState signalingState) {
                    if (!WebRTCModule.peerConnectionMap.containsKey(data.peerConnectionId)) {
                        return;
                    }

                    String state;

                    switch (signalingState) {
                        case STABLE: state = "stable"; break;
                        case HAVE_LOCAL_OFFER: state = "have-local-offer"; break;
                        case HAVE_LOCAL_PRANSWER: state = "have-local-pranswer"; break;
                        case HAVE_REMOTE_OFFER: state = "have-remote-offer"; break;
                        case HAVE_REMOTE_PRANSWER: state = "have-remote-pranswer"; break;
                        case CLOSED: state = "closed"; break;
                        default: state = "stable"; break;
                    }

                    PeerConnectionSignalingStateChangeEventData tmpData = new PeerConnectionSignalingStateChangeEventData();

                    tmpData.peerConnectionId = data.peerConnectionId;
                    tmpData.signalingState = state;

                    detonator.send("com.iconshot.detonator.webrtc.peerconnection.signalingstatechange", tmpData);
                }

                @Override
                public void onIceConnectionChange(PeerConnection.IceConnectionState iceConnectionState) {}

                @Override
                public void onIceConnectionReceivingChange(boolean b) {}

                @Override
                public void onIceGatheringChange(PeerConnection.IceGatheringState iceGatheringState) {}

                @Override
                public void onIceCandidatesRemoved(IceCandidate[] iceCandidates) {}

                @Override
                public void onAddStream(MediaStream mediaStream) {}

                @Override
                public void onRemoveStream(MediaStream mediaStream) {}

                @Override
                public void onDataChannel(DataChannel dataChannel) {}

                @Override
                public void onRenegotiationNeeded() {
                    if (!WebRTCModule.peerConnectionMap.containsKey(data.peerConnectionId)) {
                        return;
                    }

                    PeerConnectionNegotiationNeededEventData tmpData = new PeerConnectionNegotiationNeededEventData();

                    tmpData.peerConnectionId = data.peerConnectionId;

                    detonator.send("com.iconshot.detonator.webrtc.peerconnection.negotiationneeded", tmpData);
                }
            });

            peerConnectionMap.put(data.peerConnectionId, peerConnection);

            peerConnectionIdToTransceiverMap.put(data.peerConnectionId, new HashMap<>());
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.peerconnection::addTransceiver", (value) -> {
            PeerConnectionAddTransceiverData data = detonator.decode(value, PeerConnectionAddTransceiverData.class);

            PeerConnection peerConnection = peerConnectionMap.get(data.peerConnectionId);

            boolean isVideo = data.kind.equals("video");

            MediaStreamTrack.MediaType kind = isVideo
                    ? MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO
                    : MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO;

            RtpTransceiver.RtpTransceiverDirection direction;

            switch (data.configuration.direction) {
                case "sendonly": direction = RtpTransceiver.RtpTransceiverDirection.SEND_ONLY; break;
                case "recvonly": direction = RtpTransceiver.RtpTransceiverDirection.RECV_ONLY; break;
                case "inactive": direction = RtpTransceiver.RtpTransceiverDirection.INACTIVE; break;
                case "stopped": direction = RtpTransceiver.RtpTransceiverDirection.STOPPED; break;
                case "sendrecv":
                default: direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV; break;
            }

            RtpTransceiver.RtpTransceiverInit init = new RtpTransceiver.RtpTransceiverInit(direction);

            RtpTransceiver transceiver = peerConnection.addTransceiver(kind, init);

            MediaStreamTrack receiverTrack = transceiver.getReceiver().track();

            String receiverNativeTrackId = receiverTrack.id();

            Long transceiverPointerId = getTransceiverPointerId(transceiver);

            Map<Long, RtpTransceiver> transceiverMap = WebRTCModule.peerConnectionIdToTransceiverMap.get(data.peerConnectionId);

            transceiverMap.put(transceiverPointerId, transceiver);

            WebRTCModule.transceiverMap.put(data.transceiverId, transceiver);
            WebRTCModule.transceiverPointerIdToTransceiverIdMap.put(transceiverPointerId, data.transceiverId);

            WebRTCModule.ensureMediaStreamTrackId(data.receiverTrackId);

            Map<String, MediaStreamTrack> trackMap = WebRTCModule.mediaStreamTrackMap.get(data.receiverTrackId);

            if (isVideo) {
                trackMap.put("renderer", receiverTrack);
            }

            trackMap.put("transceiver-receiver-" + data.transceiverId, receiverTrack);

            WebRTCModule.trackIdToNativeTrackIdMap.put(data.receiverTrackId, receiverNativeTrackId);
            WebRTCModule.nativeTrackIdToTrackIdMap.put(receiverNativeTrackId, data.receiverTrackId);
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::createOffer", (promise, value, edge) -> {
            PeerConnectionCreateOfferData data = detonator.decode(value, PeerConnectionCreateOfferData.class);

            PeerConnection peerConnection = WebRTCModule.peerConnectionMap.get(data.peerConnectionId);

            peerConnection.createOffer(new SdpObserver() {
                @Override
                public void onCreateSuccess(SessionDescription sessionDescription) {
                    PeerConnectionCreateOfferResult result = new PeerConnectionCreateOfferResult();

                    result.type = sessionDescription.type.canonicalForm();
                    result.sdp = sessionDescription.description;

                    promise.resolve(result);
                }

                @Override public void onCreateFailure(String message) {
                    promise.reject("Failed to create offer.");
                }

                @Override public void onSetSuccess() {}
                @Override public void onSetFailure(String message) {}
            }, new MediaConstraints());
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::createAnswer", (promise, value, edge) -> {
            PeerConnectionCreateAnswerData data = detonator.decode(value, PeerConnectionCreateAnswerData.class);

            PeerConnection peerConnection = WebRTCModule.peerConnectionMap.get(data.peerConnectionId);

            peerConnection.createAnswer(new SdpObserver() {
                @Override
                public void onCreateSuccess(SessionDescription sessionDescription) {
                    PeerConnectionCreateAnswerResult result = new PeerConnectionCreateAnswerResult();

                    result.type = sessionDescription.type.canonicalForm();
                    result.sdp = sessionDescription.description;

                    promise.resolve(result);
                }

                @Override public void onCreateFailure(String message) {
                    promise.reject("Failed to create answer.");
                }

                @Override public void onSetSuccess() {}
                @Override public void onSetFailure(String message) {}
            }, new MediaConstraints());
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::setLocalDescription", (promise, value, edge) -> {
            PeerConnectionSetLocalDescriptionData data = detonator.decode(value, PeerConnectionSetLocalDescriptionData.class);

            if (data.sdp == null) {
                promise.reject("Undefined SDP.");

                return;
            }

            PeerConnection peerConnection = WebRTCModule.peerConnectionMap.get(data.peerConnectionId);

            SessionDescription.Type type;

            switch (data.type) {
                case "offer": type = SessionDescription.Type.OFFER; break;
                case "answer": type = SessionDescription.Type.ANSWER; break;
                case "pranswer": type = SessionDescription.Type.PRANSWER; break;
                case "rollback": type = SessionDescription.Type.ROLLBACK; break;
                default: {
                    promise.reject("Invalid SDP type.");

                    return;
                }
            }

            SessionDescription sessionDescription = new SessionDescription(type, data.sdp);

            peerConnection.setLocalDescription(new SdpObserver() {
                @Override
                public void onSetSuccess() {
                    sendTransceiverStateEvents(data.peerConnectionId);

                    promise.resolve();
                }

                @Override
                public void onSetFailure(String message) {
                    promise.reject("Failed to set local description.");
                }

                @Override
                public void onCreateSuccess(SessionDescription sessionDescription) {}

                @Override
                public void onCreateFailure(String message) {}
            }, sessionDescription);
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::setRemoteDescription", (promise, value, edge) -> {
            PeerConnectionSetRemoteDescriptionData data = detonator.decode(value, PeerConnectionSetRemoteDescriptionData.class);

            if (data.sdp == null) {
                promise.reject("Undefined SDP.");

                return;
            }

            PeerConnection peerConnection = WebRTCModule.peerConnectionMap.get(data.peerConnectionId);

            SessionDescription.Type type;

            switch (data.type) {
                case "offer": type = SessionDescription.Type.OFFER; break;
                case "answer": type = SessionDescription.Type.ANSWER; break;
                case "pranswer": type = SessionDescription.Type.PRANSWER; break;
                case "rollback": type = SessionDescription.Type.ROLLBACK; break;
                default: {
                    promise.reject("Invalid SDP type.");

                    return;
                }
            }

            SessionDescription sessionDescription = new SessionDescription(type, data.sdp);

            Map<String, Set<String>> midMap = extractMidToStreamIdMap(sessionDescription);

            peerConnection.setRemoteDescription(new SdpObserver() {
                @Override
                public void onSetSuccess() {
                    sendPeerConnectionTransceiverEvents(data.peerConnectionId, midMap);

                    promise.resolve();
                }

                @Override
                public void onSetFailure(String message) {
                    promise.reject("Failed to set remote description.");
                }

                @Override
                public void onCreateSuccess(SessionDescription sessionDescription) {}
                @Override
                public void onCreateFailure(String message) {}
            }, sessionDescription);
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::addIceCandidate", (promise, value, edge) -> {
            PeerConnectionAddIceCandidateData data = detonator.decode(value, PeerConnectionAddIceCandidateData.class);

            PeerConnection peerConnection = WebRTCModule.peerConnectionMap.get(data.peerConnectionId);

            if (data.sdp == null) {
                promise.reject("Undefined ICE candidate.");

                return;
            }

            if (data.sdpMid == null && data.sdpMLineIndex == null) {
                promise.reject("Incomplete ICE candidate.");

                return;
            }

            IceCandidate iceCandidate = new IceCandidate(
                    data.sdpMid,
                    data.sdpMLineIndex != null ? data.sdpMLineIndex : -1,
                    data.sdp
            );

            peerConnection.addIceCandidate(iceCandidate, new AddIceObserver() {
                @Override
                public void onAddSuccess() {
                    promise.resolve();
                }

                @Override
                public void onAddFailure(String message) {
                    promise.reject("Failed to add ICE candidate.");
                }
            });
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.peerconnection::close", (value) -> {
            PeerConnectionCloseData data = detonator.decode(value, PeerConnectionCloseData.class);

            PeerConnection peerConnection = WebRTCModule.peerConnectionMap.get(data.peerConnectionId);

            WebRTCModule.peerConnectionMap.remove(data.peerConnectionId);
            WebRTCModule.peerConnectionIdToTransceiverMap.remove(data.peerConnectionId);

            peerConnection.close();
            peerConnection.dispose();
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.rtptransceiver::close", (value) -> {
            RtpTransceiverCloseData data = detonator.decode(value, RtpTransceiverCloseData.class);

            RtpTransceiver transceiver = WebRTCModule.transceiverMap.get(data.transceiverId);

            Long transceiverPointerId = getTransceiverPointerId(transceiver);

            WebRTCModule.transceiverMap.remove(data.transceiverId);
            WebRTCModule.transceiverPointerIdToTransceiverIdMap.remove(transceiverPointerId);
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.rtptransceiver::setDirection", (value) -> {
            RtpTransceiverSetDirectionData data = detonator.decode(value, RtpTransceiverSetDirectionData.class);

            RtpTransceiver transceiver = WebRTCModule.transceiverMap.get(data.transceiverId);

            RtpTransceiver.RtpTransceiverDirection direction;

            switch (data.direction) {
                case "sendonly": direction = RtpTransceiver.RtpTransceiverDirection.SEND_ONLY; break;
                case "recvonly": direction = RtpTransceiver.RtpTransceiverDirection.RECV_ONLY; break;
                case "inactive": direction = RtpTransceiver.RtpTransceiverDirection.INACTIVE; break;
                case "stopped": direction = RtpTransceiver.RtpTransceiverDirection.STOPPED; break;
                case "sendrecv":
                default: direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV; break;
            }

            transceiver.setDirection(direction);
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.rtpsender::replaceTrack", (promise, value, edge) -> {
            RtpSenderReplaceTrackData data = detonator.decode(value, RtpSenderReplaceTrackData.class);

            RtpTransceiver transceiver = WebRTCModule.transceiverMap.get(data.transceiverId);

            String trackKey = "transceiver-sender-" + data.transceiverId;

            // no need for prevNativeTrackId because only getMedia tracks will succeed in replaceTrack

            String previousTrackId = transceiver.getSender().track() != null
                    ? transceiver.getSender().track().id()
                    : null;

            if (previousTrackId != null) {
                Map<String, MediaStreamTrack> previousTrackMap = WebRTCModule.mediaStreamTrackMap.get(previousTrackId);

                previousTrackMap.remove(trackKey);
            }

            if (data.trackId == null) {
                transceiver.getSender().setTrack(null, true);

                promise.resolve();

                return;
            }

            MediaStreamTrack track = null;

            AudioSource audioSource = WebRTCModule.audioSourceMap.get(data.trackId);
            VideoSource videoSource = WebRTCModule.videoSourceMap.get(data.trackId);

            if (audioSource != null) {
                track = WebRTCModule.peerConnectionFactory.createAudioTrack(data.trackId, audioSource);
            }

            if (videoSource != null) {
                track = WebRTCModule.peerConnectionFactory.createVideoTrack(data.trackId, videoSource);
            }

            if (track == null) {
                promise.reject("Track source not found.");

                return;
            }

            transceiver.getSender().setTrack(track, true);

            Map<String, MediaStreamTrack> trackMap = WebRTCModule.mediaStreamTrackMap.get(data.trackId);

            trackMap.put(trackKey, track);

            promise.resolve();
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.rtpsender::setStreams", (value) -> {
            RtpSenderSetStreamsData data = detonator.decode(value, RtpSenderSetStreamsData.class);

            RtpTransceiver transceiver = WebRTCModule.transceiverMap.get(data.transceiverId);

            transceiver.getSender().setStreams(List.of(data.streamIds));
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.mediastreamtrack::setEnabled", (value) -> {
            MediaStreamTrackSetEnabledData data = detonator.decode(value, MediaStreamTrackSetEnabledData.class);

            Map<String, MediaStreamTrack> trackMap = WebRTCModule.mediaStreamTrackMap.get(data.trackId);

            for (MediaStreamTrack track : trackMap.values()) {
                track.setEnabled(data.enabled);
            }
        });

        detonator.setRequestListener("com.iconshot.detonator.webrtc.mediastreamtrack::stop", (promise, value, edge) -> {
            MediaStreamTrackStopData data = detonator.decode(value, MediaStreamTrackStopData.class);

            Set<MediaStreamTrack> disposableTrackSet = WebRTCModule.disposableMediaStreamTrackMap.get(data.trackId);

            AudioSource audioSource = WebRTCModule.audioSourceMap.get(data.trackId);

            VideoCapturer videoCapturer = WebRTCModule.videoCapturerMap.get(data.trackId);
            VideoSource videoSource = WebRTCModule.videoSourceMap.get(data.trackId);
            SurfaceTextureHelper surfaceTextureHelper = WebRTCModule.surfaceTextureHelperMap.get(data.trackId);

            boolean isAudio = audioSource != null;
            boolean isVideo = videoSource != null;

            if (!isAudio && !isVideo) {
                promise.resolve();

                return;
            }

            if (isAudio) {
                for (MediaStreamTrack track : disposableTrackSet) {
                    track.dispose();
                }

                audioSource.dispose();

                promise.resolve();

                return;
            }

            new Thread(() -> {
                try {
                    videoCapturer.stopCapture();
                } catch (InterruptedException ignored) {}

                videoCapturer.dispose();

                for (MediaStreamTrack track : disposableTrackSet) {
                    track.dispose();
                }

                videoSource.dispose();
                surfaceTextureHelper.dispose();

                promise.resolve();
            }).start();
        });

        detonator.setEventListener("com.iconshot.detonator.webrtc.mediastreamtrack::release", (value) -> {
            MediaStreamTrackReleaseData data = detonator.decode(value, MediaStreamTrackReleaseData.class);

            WebRTCModule.mediaStreamTrackMap.remove(data.trackId);
            WebRTCModule.disposableMediaStreamTrackMap.remove(data.trackId);

            WebRTCModule.audioSourceMap.remove(data.trackId);

            WebRTCModule.videoCapturerMap.remove(data.trackId);
            WebRTCModule.videoSourceMap.remove(data.trackId);
            WebRTCModule.surfaceTextureHelperMap.remove(data.trackId);

            String nativeTrackId = WebRTCModule.trackIdToNativeTrackIdMap.get(data.trackId);

            WebRTCModule.trackIdToNativeTrackIdMap.remove(data.trackId);
            WebRTCModule.nativeTrackIdToTrackIdMap.remove(nativeTrackId);
        });
    }

    public static void ensureMediaStreamTrackId(String trackId) {
        if (!WebRTCModule.mediaStreamTrackMap.containsKey(trackId)) {
            WebRTCModule.mediaStreamTrackMap.put(trackId, new HashMap<>());
        }

        if (!WebRTCModule.disposableMediaStreamTrackMap.containsKey(trackId)) {
            WebRTCModule.disposableMediaStreamTrackMap.put(trackId, new HashSet<>());
        }
    }

    private Map<String, Set<String>> extractMidToStreamIdMap(SessionDescription sdp) {
        Map<String, Set<String>> midMap = new HashMap<>();

        String[] lines = sdp.description.split("\n");

        String mid = null;

        for (String line : lines) {
            line = line.trim();

            if (line.startsWith("a=mid:")) {
                mid = line.substring("a=mid:".length());
            } else if (line.startsWith("a=msid:") && mid != null) {
                String[] parts = line.substring("a=msid:".length()).split(" ");

                if (parts.length == 2) {
                    String streamId = parts[0];

                    Set<String> streamIdSet = midMap.get(mid);

                    if (streamIdSet == null) {
                        streamIdSet = new HashSet<>();

                        midMap.put(mid, streamIdSet);
                    }

                    streamIdSet.add(streamId);
                }
            }
        }

        return midMap;
    }

    private Long getTransceiverPointerId(RtpTransceiver transceiver) {
        try {
            return (Long) transceiverNativePointerField.get(transceiver);
        } catch (Exception e) {
            return null;
        }
    }

    private void sendPeerConnectionTransceiverEvents(String peerConnectionId, Map<String, Set<String>> midMap) {
        if (!WebRTCModule.peerConnectionMap.containsKey(peerConnectionId)) {
            return;
        }

        Map<Long, RtpTransceiver> transceiverMap = WebRTCModule.peerConnectionIdToTransceiverMap.get(peerConnectionId);

        for (Long transceiverPointerId : transceiverMap.keySet()) {
            RtpTransceiver transceiver = transceiverMap.get(transceiverPointerId);

            String mid = transceiver.getMid();

            MediaStreamTrack track = transceiver.getReceiver().track();

            String kind = track.kind();
            String nativeTrackId = track.id();

            boolean isVideo = "video".equals(kind);

            String transceiverId = WebRTCModule.transceiverPointerIdToTransceiverIdMap.get(transceiverPointerId);

            String trackId = WebRTCModule.nativeTrackIdToTrackIdMap.get(nativeTrackId);

            if (transceiverId == null) {
                transceiverId = UUID.randomUUID().toString();
                trackId = UUID.randomUUID().toString();

                WebRTCModule.transceiverMap.put(transceiverId, transceiver);
                WebRTCModule.transceiverPointerIdToTransceiverIdMap.put(transceiverPointerId, transceiverId);

                WebRTCModule.ensureMediaStreamTrackId(trackId);

                Map<String, MediaStreamTrack> trackMap = WebRTCModule.mediaStreamTrackMap.get(trackId);

                if (isVideo) {
                    trackMap.put("renderer", track);
                }

                trackMap.put("transceiver-receiver-" + transceiverId, track);

                WebRTCModule.trackIdToNativeTrackIdMap.put(trackId, nativeTrackId);
                WebRTCModule.nativeTrackIdToTrackIdMap.put(nativeTrackId, trackId);
            }

            List<String> streamIds = new ArrayList<>();

            if (mid != null) {
                Set<String> streamSet = midMap.get(mid);

                if (streamSet != null) {
                    streamIds.addAll(streamSet);
                }
            }

            String direction;

            switch (transceiver.getDirection()) {
                case SEND_ONLY: direction = "sendonly"; break;
                case RECV_ONLY: direction = "recvonly"; break;
                case INACTIVE: direction = "inactive"; break;
                case STOPPED: direction = "stopped"; break;
                case SEND_RECV:
                default: direction = "sendrecv"; break;
            }

            String currentDirection = null;

            if (transceiver.getCurrentDirection() != null) {
                switch (transceiver.getCurrentDirection()) {
                    case SEND_ONLY: currentDirection = "sendonly"; break;
                    case RECV_ONLY: currentDirection = "recvonly"; break;
                    case INACTIVE: currentDirection = "inactive"; break;
                    case STOPPED: currentDirection = "stopped"; break;
                    case SEND_RECV:
                    default: currentDirection = "sendrecv"; break;
                }
            }

            PeerConnectionTransceiverEventData tmpData = new PeerConnectionTransceiverEventData();

            tmpData.peerConnectionId = peerConnectionId;
            tmpData.transceiverId = transceiverId;
            tmpData.trackId = trackId;
            tmpData.streamIds = streamIds;
            tmpData.kind = kind;
            tmpData.mid = mid;
            tmpData.direction = direction;
            tmpData.currentDirection = currentDirection;

            detonator.send("com.iconshot.detonator.webrtc.peerconnection.transceiver", tmpData);
        }
    }

    private void sendTransceiverStateEvents(String peerConnectionId) {
        if (!WebRTCModule.peerConnectionMap.containsKey(peerConnectionId)) {
            return;
        }

        Map<Long, RtpTransceiver> transceiverMap = WebRTCModule.peerConnectionIdToTransceiverMap.get(peerConnectionId);

        for (Long transceiverPointerId : transceiverMap.keySet()) {
            RtpTransceiver transceiver = transceiverMap.get(transceiverPointerId);

            String mid = transceiver.getMid();

            RtpTransceiverStateEventData tmpData = new RtpTransceiverStateEventData();

            String transceiverId = WebRTCModule.transceiverPointerIdToTransceiverIdMap.get(transceiverPointerId);

            String direction;

            switch (transceiver.getDirection()) {
                case SEND_ONLY: direction = "sendonly"; break;
                case RECV_ONLY: direction = "recvonly"; break;
                case INACTIVE: direction = "inactive"; break;
                case STOPPED: direction = "stopped"; break;
                case SEND_RECV:
                default: direction = "sendrecv"; break;
            }

            String currentDirection = null;

            if (transceiver.getCurrentDirection() != null) {
                switch (transceiver.getCurrentDirection()) {
                    case SEND_ONLY: currentDirection = "sendonly"; break;
                    case RECV_ONLY: currentDirection = "recvonly"; break;
                    case INACTIVE: currentDirection = "inactive"; break;
                    case STOPPED: currentDirection = "stopped"; break;
                    case SEND_RECV:
                    default: currentDirection = "sendrecv"; break;
                }
            }

            tmpData.transceiverId = transceiverId;
            tmpData.mid = mid;
            tmpData.direction = direction;
            tmpData.currentDirection = currentDirection;

            detonator.send("com.iconshot.detonator.webrtc.rtptransceiver.state", tmpData);
        }
    }

    public static class GetMediaData {
        GetMediaDataVideo video;
        Boolean audio;
    }

    public static class GetMediaDataVideo {
        Boolean front;
    }

    public static class GetMediaResult {
        String streamId;
        ArrayList<GetMediaResultTrack> tracks;
    }

    public static class GetMediaResultTrack {
        String id;
        String kind;
    }

    public static class PeerConnectionInitData {
        String peerConnectionId;
        PeerConnectionInitDataConfiguration configuration;
    }

    public static class PeerConnectionInitDataConfiguration {
        List<PeerConnectionInitDataIceServer> iceServers;
        String iceTransportPolicy;
    }

    public static class PeerConnectionInitDataIceServer {
        String credential;
        List<String> urls;
        String username;
    }

    public static class PeerConnectionAddTransceiverData {
        String peerConnectionId;
        String transceiverId;
        String kind;
        PeerConnectionAddTransceiverDataConfiguration configuration;
        String receiverTrackId;
    }

    public static class PeerConnectionAddTransceiverDataConfiguration {
        String direction;
    }

    public static class PeerConnectionCreateOfferData {
        String peerConnectionId;
    }

    public static class PeerConnectionCreateOfferResult {
        String type;
        String sdp;
    }

    public static class PeerConnectionCreateAnswerData {
        String peerConnectionId;
    }

    public static class PeerConnectionCreateAnswerResult {
        String type;
        String sdp;
    }

    public static class PeerConnectionSetLocalDescriptionData {
        String peerConnectionId;
        String type;
        String sdp;
    }

    public static class PeerConnectionSetRemoteDescriptionData {
        String peerConnectionId;
        String type;
        String sdp;
    }

    public static class PeerConnectionAddIceCandidateData {
        String peerConnectionId;
        String sdpMid;
        Integer sdpMLineIndex;
        String sdp;
    }

    public static class PeerConnectionCloseData {
        String peerConnectionId;
    }

    public static class RtpTransceiverSetDirectionData {
        String transceiverId;
        String direction;
    }

    public static class RtpTransceiverCloseData {
        String transceiverId;
    }

    public static class RtpSenderReplaceTrackData {
        String transceiverId;
        String trackId;
    }

    public static class RtpSenderSetStreamsData {
        String transceiverId;
        String[] streamIds;
    }

    public static class MediaStreamTrackSetEnabledData {
        String trackId;
        boolean enabled;
    }

    public static class MediaStreamTrackStopData {
        String trackId;
    }

    public static class MediaStreamTrackReleaseData {
        String trackId;
    }

    public static class PeerConnectionConnectionStateChangeEventData {
        String peerConnectionId;
        String connectionState;
    }

    public static class PeerConnectionSignalingStateChangeEventData {
        String peerConnectionId;
        String signalingState;
    }

    public static class PeerConnectionIceCandidateEventData {
        String peerConnectionId;
        String candidate;
        Integer sdpMLineIndex;
        String sdpMid;
    }

    public static class PeerConnectionTransceiverEventData {
        String peerConnectionId;
        String transceiverId;
        String trackId;
        List<String> streamIds;
        String kind;
        String mid;
        String direction;
        String currentDirection;
    }

    public static class PeerConnectionNegotiationNeededEventData {
        String peerConnectionId;
    }

    public static class RtpTransceiverStateEventData {
        String transceiverId;
        String mid;
        String direction;
        String currentDirection;
    }
}
