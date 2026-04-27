import AVFoundation

import Detonator

import WebRTC

public class WebRTCModule: Module {
    public static var peerConnectionFactory: RTCPeerConnectionFactory? = nil
    
    public static var peerConnectionMap: [String: RTCPeerConnection] = [:]
    public static var peerConnectionDelegateMap: [String: WebRTCPeerConnectionDelegate] = [:]
    
    public static var peerConnectionIdToTransceiverMap: [String: [RTCRtpTransceiver]] = [:]
        
    public static var mediaStreamTrackMap: [String: [String: RTCMediaStreamTrack]] = [:]
    
    public static var videoSourceMap: [String: RTCVideoSource] = [:]
    public static var audioSourceMap: [String: RTCAudioSource] = [:]
    
    public static var videoCapturerMap: [String: RTCVideoCapturer] = [:]
    
    public static var transceiverMap: [String: RTCRtpTransceiver] = [:]
    
    public static var nativeTrackIdToTrackIdMap: [String: String] = [:]
    public static var trackIdToNativeTrackIdMap: [String: String] = [:]
    
    override public func setUp() -> Void {
        detonator.setElementClass("com.iconshot.detonator.webrtc.view", WebRTCViewElement.self)
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc::requestVideoPermission") { promise, value, edge in
            let status = AVCaptureDevice.authorizationStatus(for: .video)

            switch status {
            case .authorized:
                promise.resolve(true)

            case .denied, .restricted:
                promise.resolve(false)

            case .notDetermined:
                AVCaptureDevice.requestAccess(for: .video) { granted in
                    promise.resolve(granted)
                }

            @unknown default:
                promise.resolve(false)
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc::requestAudioPermission") { promise, value, edge in
            let audioSession = AVAudioSession.sharedInstance()
            
            let status = audioSession.recordPermission
            
            switch status {
            case .granted:
                promise.resolve(true)

            case .denied:
                promise.resolve(false)

            case .undetermined:
                audioSession.requestRecordPermission { granted in
                    promise.resolve(granted)
                }

            @unknown default:
                promise.resolve(false)
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc::init") { promise, value, edge in
            if WebRTCModule.peerConnectionFactory != nil {
                promise.resolve()
                
                return
            }
            
            RTCInitializeSSL()
            
            WebRTCModule.peerConnectionFactory = RTCPeerConnectionFactory()
            
            promise.resolve()
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc::destroy") { promise, value, edge in
            if WebRTCModule.peerConnectionFactory == nil {
                promise.resolve()
                
                return
            }
            
            WebRTCModule.peerConnectionFactory = nil
            
            RTCCleanupSSL()
            
            promise.resolve()
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc::getMedia") { promise, value, edge in
            let data: GetMediaData = self.detonator.decode(value)!

            let useVideo = data.video != nil
            let front = data.video?.front ?? true
            let useAudio = data.audio ?? false

            let peerConnectionFactory = WebRTCModule.peerConnectionFactory!
            
            let streamId = UUID().uuidString
            
            var result = GetMediaResult(streamId: streamId, tracks: [])
            
            if useVideo {
                let trackId = UUID().uuidString

                let source = peerConnectionFactory.videoSource()

                let capturer: RTCVideoCapturer
                
                if #available(iOS 10.0, *) {
                    capturer = RTCCameraVideoCapturer(delegate: source)
                    
                    if let capturer = capturer as? RTCCameraVideoCapturer,
                       let device = (RTCCameraVideoCapturer.captureDevices().first {
                            front ? $0.position == .front : $0.position == .back
                       }) {
                        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
                        
                        let targetWidth: Int32 = 1280

                        let bestFormat = formats.min { f1, f2 in
                            let d1 = CMVideoFormatDescriptionGetDimensions(f1.formatDescription)
                            let d2 = CMVideoFormatDescriptionGetDimensions(f2.formatDescription)
                            
                            return abs(d1.width - targetWidth) < abs(d2.width - targetWidth)
                        } ?? formats.first!

                        let fps = min(30, Int(bestFormat.videoSupportedFrameRateRanges.first!.maxFrameRate))
                        
                        capturer.startCapture(with: device, format: bestFormat, fps: fps)
                    }
                } else {
                    capturer = RTCVideoCapturer(delegate: source)
                }
                
                let rendererTrack = peerConnectionFactory.videoTrack(with: source, trackId: trackId)
                
                WebRTCModule.ensureMediaStreamTrackId(trackId)
                
                var trackMap = WebRTCModule.mediaStreamTrackMap[trackId]!
                
                trackMap["renderer"] = rendererTrack
                
                WebRTCModule.mediaStreamTrackMap[trackId] = trackMap
                
                WebRTCModule.nativeTrackIdToTrackIdMap[trackId] = trackId
                WebRTCModule.trackIdToNativeTrackIdMap[trackId] = trackId
                
                WebRTCModule.videoSourceMap[trackId] = source
                WebRTCModule.videoCapturerMap[trackId] = capturer
                
                let resultTrack = GetMediaResultTrack(id: trackId, kind: "video")
                
                result.tracks.append(resultTrack)
            }

            if useAudio {
                let trackId = UUID().uuidString
                
                let source = peerConnectionFactory.audioSource(with: RTCMediaConstraints(mandatoryConstraints: nil,
                                                                               optionalConstraints: nil))
                
                WebRTCModule.ensureMediaStreamTrackId(trackId)
                
                WebRTCModule.nativeTrackIdToTrackIdMap[trackId] = trackId
                WebRTCModule.trackIdToNativeTrackIdMap[trackId] = trackId
                
                WebRTCModule.audioSourceMap[trackId] = source
                
                let resultTrack = GetMediaResultTrack(id: trackId, kind: "audio")
                
                result.tracks.append(resultTrack)
            }

            promise.resolve(result)
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.peerconnection::init") { value in
            let data: PeerConnectionInitData = self.detonator.decode(value)!
            
            var iceServers: [RTCIceServer] = []
            
            for iceServer in data.configuration.iceServers {
                let server = RTCIceServer(
                    urlStrings: iceServer.urls,
                    username: iceServer.username,
                    credential: iceServer.credential
                )
                
                iceServers.append(server)
            }
            
            let configuration = RTCConfiguration()
            
            configuration.iceServers = iceServers
            configuration.sdpSemantics = .unifiedPlan
            
            let constraints = RTCMediaConstraints(mandatoryConstraints: nil,
                                                  optionalConstraints: ["DtlsSrtpKeyAgreement": "true"])
            
            let peerConnectionDelegate = WebRTCPeerConnectionDelegate(self.detonator, data.peerConnectionId)
            
            let peerConnection = WebRTCModule.peerConnectionFactory!.peerConnection(
                with: configuration,
                constraints: constraints,
                delegate: peerConnectionDelegate
            )!
            
            WebRTCModule.peerConnectionMap[data.peerConnectionId] = peerConnection
            WebRTCModule.peerConnectionDelegateMap[data.peerConnectionId] = peerConnectionDelegate
            
            WebRTCModule.peerConnectionIdToTransceiverMap[data.peerConnectionId] = []
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.peerconnection::addTransceiver") { value in
            let data: PeerConnectionAddTransceiverData = self.detonator.decode(value)!
                        
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!
            
            let isVideo = data.kind == "video"

            let kind: RTCRtpMediaType = isVideo ? .video : .audio

            let direction: RTCRtpTransceiverDirection

            switch data.configuration.direction {
            case "sendonly": direction = .sendOnly
            case "recvonly": direction = .recvOnly
            case "inactive": direction = .inactive
            case "stopped": direction = .stopped
            case "sendrecv": fallthrough
            default: direction = .sendRecv
            }

            let initConfig = RTCRtpTransceiverInit()
            
            initConfig.direction = direction

            let transceiver = peerConnection.addTransceiver(of: kind, init: initConfig)!
            
            let receiverTrack = transceiver.receiver.track!
            
            let receiverNativeTrackId = receiverTrack.trackId
            
            var transceiverSet = WebRTCModule.peerConnectionIdToTransceiverMap[data.peerConnectionId]!
            
            transceiverSet.append(transceiver)
            
            WebRTCModule.peerConnectionIdToTransceiverMap[data.peerConnectionId] = transceiverSet
            
            WebRTCModule.transceiverMap[data.transceiverId] = transceiver
            
            WebRTCModule.ensureMediaStreamTrackId(data.receiverTrackId)
            
            var trackMap = WebRTCModule.mediaStreamTrackMap[data.receiverTrackId]!
            
            if isVideo {
                trackMap["renderer"] = receiverTrack
            }
            
            trackMap["transceiver-receiver-" + data.transceiverId] = receiverTrack
            
            WebRTCModule.mediaStreamTrackMap[data.receiverTrackId] = trackMap
            
            WebRTCModule.trackIdToNativeTrackIdMap[data.receiverTrackId] = receiverNativeTrackId
            WebRTCModule.nativeTrackIdToTrackIdMap[receiverNativeTrackId] = data.receiverTrackId
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::createOffer") { promise, value, edge in
            let data: PeerConnectionCreateOfferData = self.detonator.decode(value)!
            
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!

            let constraints = RTCMediaConstraints(
                mandatoryConstraints: nil,
                optionalConstraints: ["DtlsSrtpKeyAgreement": "true"]
            )
            
            peerConnection.offer(for: constraints) { sdp, error in
                if let error = error {
                    promise.reject("Failed to create offer.")
                    
                    return
                }
                
                guard let sdp = sdp else {
                    promise.reject("SDP is null.")
                    
                    return
                }
                
                var type: String = ""
                
                switch sdp.type {
                case .answer: type = "answer"
                case .offer: type = "offer"
                case .prAnswer: type = "pranswer"
                case .rollback: type = "rollback"
                }
                
                let result = PeerConnectionCreateOfferResult(
                    type: type,
                    sdp: sdp.sdp
                )
                
                promise.resolve(result)
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::createAnswer") { promise, value, edge in
            let data: PeerConnectionCreateAnswerData = self.detonator.decode(value)!
            
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!

            let constraints = RTCMediaConstraints(
                mandatoryConstraints: nil,
                optionalConstraints: ["DtlsSrtpKeyAgreement": "true"]
            )
            
            peerConnection.answer(for: constraints) { sdp, error in
                if let error = error {
                    promise.reject("Failed to create answer.")
                    
                    return
                }
                
                guard let sdp = sdp else {
                    promise.reject("SDP is null.")
                    
                    return
                }
                
                var type: String = ""
                
                switch sdp.type {
                case .answer: type = "answer"
                case .offer: type = "offer"
                case .prAnswer: type = "pranswer"
                case .rollback: type = "rollback"
                }
                
                let result = PeerConnectionCreateAnswerResult(
                    type: type,
                    sdp: sdp.sdp
                )
                
                promise.resolve(result)
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::setLocalDescription") { promise, value, edge in
            let data: PeerConnectionSetLocalDescriptionData = self.detonator.decode(value)!
            
            if data.sdp == nil {
                promise.reject("Undefined SDP.")
                
                return
            }
            
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!
            
            var type: RTCSdpType
            
            switch data.type {
            case "offer": type = .offer
            case "answer": type = .answer
            case "pranswer": type = .prAnswer
            case "rollback": type = .rollback
            default:
                promise.reject("Invalid SDP type.")
                
                return
            }
            
            let sdp = RTCSessionDescription(type: type, sdp: data.sdp!)
            
            peerConnection.setLocalDescription(sdp) { error in
                if let error = error {
                    promise.reject("Failed to set local description.")
                    
                    return
                }
                
                self.sendTransceiverStateEvents(data.peerConnectionId)
                
                promise.resolve()
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::setRemoteDescription") { promise, value, edge in
            let data: PeerConnectionSetRemoteDescriptionData = self.detonator.decode(value)!
            
            if data.sdp == nil {
                promise.reject("Undefined SDP.")
                
                return
            }
            
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!
            
            var type: RTCSdpType
            
            switch data.type {
            case "offer": type = .offer
            case "answer": type = .answer
            case "pranswer": type = .prAnswer
            case "rollback": type = .rollback
            default:
                promise.reject("Invalid SDP type.")
                
                return
            }
            
            let sdp = RTCSessionDescription(type: type, sdp: data.sdp!)
            
            let midMap = self.extractMidToStreamIdMap(sdp)
            
            peerConnection.setRemoteDescription(sdp) { error in
                if let error = error {
                    promise.reject("Failed to set remote description.")
                    
                    return
                }
                
                var transceiverSet = WebRTCModule.peerConnectionIdToTransceiverMap[data.peerConnectionId]!
                
                for transceiver in peerConnection.transceivers {
                    var exists = false
                    
                    for tmpTransceiver in transceiverSet {
                        if tmpTransceiver == transceiver {
                            exists = true
                            
                            break
                        }
                    }
                    
                    if !exists {
                        transceiverSet.append(transceiver)
                    }
                }
                
                WebRTCModule.peerConnectionIdToTransceiverMap[data.peerConnectionId] = transceiverSet
                
                self.sendPeerConnectionTransceiverEvents(data.peerConnectionId, midMap)
                
                promise.resolve()
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.peerconnection::addIceCandidate") { promise, value, edge in
            let data: PeerConnectionAddIceCandidateData = self.detonator.decode(value)!
            
            if data.sdp == nil {
                promise.reject("Undefined ICE candidate.")
                
                return
            }
            
            if data.sdpMid == nil && data.sdpMLineIndex == nil {
                promise.reject("Incomplete ICE candidate.")
                
                return
            }
            
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!
            
            let iceCandidate = RTCIceCandidate(
                sdp: data.sdp!,
                sdpMLineIndex: Int32(data.sdpMLineIndex ?? -1),
                sdpMid: data.sdpMid
            )

            peerConnection.add(iceCandidate) { error in
                if let error = error {
                    promise.reject("Failed to add ICE candidate.")
                    
                    return
                }
                
                promise.resolve()
            }
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.peerconnection::close") { value in
            let data: PeerConnectionCloseData = self.detonator.decode(value)!
            
            let peerConnection = WebRTCModule.peerConnectionMap[data.peerConnectionId]!
            
            WebRTCModule.peerConnectionMap[data.peerConnectionId] = nil
            WebRTCModule.peerConnectionIdToTransceiverMap[data.peerConnectionId] = nil
            
            peerConnection.close()
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.rtptransceiver::setDirection") { value in
            let data: RtpTransceiverSetDirectionData = self.detonator.decode(value)!
            
            let transceiver = WebRTCModule.transceiverMap[data.transceiverId]!
            
            var direction: RTCRtpTransceiverDirection
            
            switch data.direction {
            case "sendonly": direction = .sendOnly
            case "recvonly": direction = .recvOnly
            case "inactive": direction = .inactive
            case "stopped": direction = .stopped
            case "sendrecv": fallthrough
            default: direction = .sendRecv
            }
            
            transceiver.setDirection(direction, error: nil)
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.rtptransceiver::close") { value in
            let data: RtpTransceiverReleaseData = self.detonator.decode(value)!
            
            WebRTCModule.transceiverMap[data.transceiverId] = nil
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.rtpsender::replaceTrack") { promise, value, edge in
            let data: RtpSenderReplaceTrackData = self.detonator.decode(value)!
            
            let transceiver = WebRTCModule.transceiverMap[data.transceiverId]!
            
            let trackKey = "transceiver-sender-" + data.transceiverId
            
            let previousTrackId = transceiver.sender.track?.trackId ?? nil
            
            if let previousTrackId = previousTrackId {
                var previousTrackMap = WebRTCModule.mediaStreamTrackMap[previousTrackId]!
                
                previousTrackMap[trackKey] = nil
                                
                WebRTCModule.mediaStreamTrackMap[previousTrackId] = previousTrackMap
            }
            
            guard let trackId = data.trackId else {
                transceiver.sender.track = nil
                
                promise.resolve()
                
                return
            }
            
            var track: RTCMediaStreamTrack? = nil
            
            let audioSource = WebRTCModule.audioSourceMap[trackId]
            let videoSource = WebRTCModule.videoSourceMap[trackId]
            
            if audioSource == nil && videoSource == nil {
                promise.reject("Track source not found.")
                
                return
            }
            
            if let audioSource = audioSource {
                track = WebRTCModule.peerConnectionFactory!.audioTrack(with: audioSource, trackId: trackId)
            }
            
            if let videoSource = videoSource {
                track = WebRTCModule.peerConnectionFactory!.videoTrack(with: videoSource, trackId: trackId)
            }
            
            guard let track = track else {
                return
            }
            
            transceiver.sender.track = track
            
            var trackMap = WebRTCModule.mediaStreamTrackMap[trackId]!
            
            trackMap[trackKey] = track
            
            WebRTCModule.mediaStreamTrackMap[trackId] = trackMap
            
            promise.resolve()
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.rtpsender::setStreams") { value in
            let data: RtpSenderSetStreamsData = self.detonator.decode(value)!
            
            let transceiver = WebRTCModule.transceiverMap[data.transceiverId]!
            
            transceiver.sender.streamIds = data.streamIds
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.mediastreamtrack::setEnabled") { value in
            let data: MediaStreamTrackSetEnabledData = self.detonator.decode(value)!
            
            let trackMap = WebRTCModule.mediaStreamTrackMap[data.trackId]!
            
            for (_, track) in trackMap {
                track.isEnabled = data.enabled
            }
        }
        
        detonator.setRequestListener("com.iconshot.detonator.webrtc.mediastreamtrack::stop") { promise, value, edge in
            let data: MediaStreamTrackStopData = self.detonator.decode(value)!
         
            let videoCapturer = WebRTCModule.videoCapturerMap[data.trackId]
            
            if let videoCapturer = videoCapturer as? RTCCameraVideoCapturer {
                videoCapturer.stopCapture()
            }
            
            promise.resolve()
        }
        
        detonator.setEventListener("com.iconshot.detonator.webrtc.mediastreamtrack::release") { value in
            let data: MediaStreamTrackReleaseData = self.detonator.decode(value)!
            
            WebRTCModule.mediaStreamTrackMap[data.trackId] = nil
            
            WebRTCModule.audioSourceMap[data.trackId] = nil
            
            WebRTCModule.videoSourceMap[data.trackId] = nil
            WebRTCModule.videoCapturerMap[data.trackId] = nil
            
            let nativeTrackId = WebRTCModule.trackIdToNativeTrackIdMap[data.trackId]!
            
            WebRTCModule.trackIdToNativeTrackIdMap[data.trackId] = nil
            WebRTCModule.nativeTrackIdToTrackIdMap[nativeTrackId] = nil
        }
    }
    
    private func extractMidToStreamIdMap(_ sdp: RTCSessionDescription) -> [String: [String]] {
        var midMap: [String: [String]] = [:]
        
        let lines = sdp.sdp.components(separatedBy: "\n")

        var mid: String?

        for var line in lines {
            line = line.trimmingCharacters(in: .whitespacesAndNewlines)

            if line.hasPrefix("a=mid:") {
                mid = String(line.dropFirst("a=mid:".count))
            } else if line.hasPrefix("a=msid:"), let mid = mid {
                let rest = String(line.dropFirst("a=msid:".count))
                let parts = rest.split(separator: " ")

                if parts.count == 2 {
                    let streamId = String(parts[0])

                    var streamIdSet = midMap[mid] ?? []
                    
                    streamIdSet.append(streamId)

                    midMap[mid] = streamIdSet
                }
            }
        }
        
        return midMap
    }
    
    private static func ensureMediaStreamTrackId(_ trackId: String) -> Void {
        let trackMap = WebRTCModule.mediaStreamTrackMap[trackId]
        
        if trackMap == nil {
            WebRTCModule.mediaStreamTrackMap[trackId] = [:]
        }
    }
    
    private func sendPeerConnectionTransceiverEvents(_ peerConnectionId: String, _ midMap: [String: [String]]) -> Void {
        guard WebRTCModule.peerConnectionMap[peerConnectionId] != nil else {
            return
        }
        
        let peerConnection = WebRTCModule.peerConnectionMap[peerConnectionId]!
        
        let transceiverSet = WebRTCModule.peerConnectionIdToTransceiverMap[peerConnectionId]!
        
        for transceiver in transceiverSet {
            let mid = transceiver.mid.count != 0 ? transceiver.mid : nil
            
            let track = transceiver.receiver.track!
            
            let kind = track.kind
            let nativeTrackId = track.trackId
            
            let isVideo = kind == "video"
            
            var transceiverId: String?
            
            var trackId = WebRTCModule.nativeTrackIdToTrackIdMap[nativeTrackId]
            
            for (key, tmpTransceiver) in WebRTCModule.transceiverMap {
                if transceiver == tmpTransceiver {
                    transceiverId = key
                    
                    break
                }
            }
            
            if transceiverId == nil {
                transceiverId = UUID().uuidString
                trackId = UUID().uuidString
                
                let transceiverId = transceiverId!
                let trackId = trackId!
                
                WebRTCModule.transceiverMap[transceiverId] = transceiver
                
                WebRTCModule.ensureMediaStreamTrackId(trackId)
                
                var trackMap = WebRTCModule.mediaStreamTrackMap[trackId]!
                
                if isVideo {
                    trackMap["renderer"] = track
                }
                
                trackMap["transceiver-receiver-" + transceiverId] = track
                
                WebRTCModule.mediaStreamTrackMap[trackId] = trackMap
                
                WebRTCModule.trackIdToNativeTrackIdMap[trackId] = nativeTrackId
                WebRTCModule.nativeTrackIdToTrackIdMap[nativeTrackId] = trackId
            }
            
            guard let transceiverId = transceiverId else {
                return
            }
            
            guard let trackId = trackId else {
                return
            }
            
            var streamIds: [String] = []
            
            if let mid = mid {
                if let tmpStreamIds = midMap[mid] {
                    streamIds = tmpStreamIds
                }
            }
            
            let direction: String

            switch transceiver.direction {
            case .sendRecv: direction = "sendrecv"
            case .sendOnly: direction = "sendonly"
            case .recvOnly: direction = "recvonly"
            case .inactive: direction = "inactive"
            case .stopped: direction = "stopped"
            @unknown default: direction = "sendrecv"
            }

            var currentDirection: String? = nil
            
            var tmpCurrentDirection = RTCRtpTransceiverDirection.sendRecv
            
            if transceiver.currentDirection(&tmpCurrentDirection) {
                switch tmpCurrentDirection {
                case .sendRecv: currentDirection = "sendrecv"
                case .sendOnly: currentDirection = "sendonly"
                case .recvOnly: currentDirection = "recvonly"
                case .inactive: currentDirection = "inactive"
                case .stopped: currentDirection = "stopped"
                @unknown default: currentDirection = "sendrecv"
                }
            }
            
            let tmpData = PeerConnectionTrackEventData(
                peerConnectionId: peerConnectionId,
                transceiverId: transceiverId,
                trackId: trackId,
                streamIds: streamIds,
                kind: kind,
                mid: NullEncodable(mid),
                direction: direction,
                currentDirection: NullEncodable(currentDirection)
            )

            self.detonator.send("com.iconshot.detonator.webrtc.peerconnection.transceiver", tmpData)
        }
    }
    
    private func sendTransceiverStateEvents(_ peerConnectionId: String) -> Void {
        guard WebRTCModule.peerConnectionMap[peerConnectionId] != nil else {
            return
        }
        
        let peerConnection = WebRTCModule.peerConnectionMap[peerConnectionId]!
        
        let transceiverSet = WebRTCModule.peerConnectionIdToTransceiverMap[peerConnectionId]!
        
        for transceiver in transceiverSet {
            let mid = transceiver.mid.count != 0 ? transceiver.mid : nil
            
            var transceiverId: String?
            
            for (key, tmpTransceiver) in WebRTCModule.transceiverMap {
                if transceiver == tmpTransceiver {
                    transceiverId = key
                    
                    break
                }
            }
            
            guard let transceiverId = transceiverId else {
                continue
            }
            
            let direction: String

            switch transceiver.direction {
            case .sendRecv: direction = "sendrecv"
            case .sendOnly: direction = "sendonly"
            case .recvOnly: direction = "recvonly"
            case .inactive: direction = "inactive"
            case .stopped: direction = "stopped"
            @unknown default: direction = "sendrecv"
            }
            
            var currentDirection: String? = nil
            
            var tmpCurrentDirection = RTCRtpTransceiverDirection.sendRecv
            
            if transceiver.currentDirection(&tmpCurrentDirection) {
                switch tmpCurrentDirection {
                case .sendRecv: currentDirection = "sendrecv"
                case .sendOnly: currentDirection = "sendonly"
                case .recvOnly: currentDirection = "recvonly"
                case .inactive: currentDirection = "inactive"
                case .stopped: currentDirection = "stopped"
                @unknown default: currentDirection = "sendrecv"
                }
            }
            
            let tmpData = RtpTransceiverStateData(
                transceiverId: transceiverId,
                mid: NullEncodable(mid),
                direction: direction,
                currentDirection: NullEncodable(currentDirection)
            )
            
            self.detonator.send("com.iconshot.detonator.webrtc.rtptransceiver.state", tmpData)
        }
    }
    
    public struct GetMediaData: Decodable {
        let video: GetMediaDataVideo?
        let audio: Bool?
    }
    
    public struct GetMediaDataVideo: Decodable {
        let front: Bool
    }
    
    public struct GetMediaResult: Encodable {
        let streamId: String
        var tracks: [GetMediaResultTrack]
    }
    
    public struct GetMediaResultTrack: Encodable {
        let id: String
        let kind: String
    }
    
    public struct PeerConnectionInitData: Decodable {
        let peerConnectionId: String
        let configuration: PeerConnectionInitDataConfiguration
    }
    
    public struct PeerConnectionInitDataConfiguration: Decodable {
        let iceServers: [PeerConnectionInitDataIceServer]
        let iceTransportPolicy: String?
    }
    
    public struct PeerConnectionInitDataIceServer: Decodable {
        let credential: String?
        let urls: [String]
        let username: String?
    }
    
    public struct PeerConnectionAddTransceiverData: Decodable {
        let peerConnectionId: String
        let transceiverId: String
        let kind: String
        let configuration: PeerConnectionAddTransceiverDataConfiguration
        let receiverTrackId: String
    }
    
    public struct PeerConnectionAddTransceiverDataConfiguration: Decodable {
        let direction: String
    }
    
    public struct PeerConnectionCreateOfferData: Decodable {
        let peerConnectionId: String
    }
    
    public struct PeerConnectionCreateOfferResult: Encodable {
        let type: String
        let sdp: String
    }
    
    public struct PeerConnectionCreateAnswerData: Decodable {
        let peerConnectionId: String
    }
    
    public struct PeerConnectionCreateAnswerResult: Encodable {
        let type: String
        let sdp: String
    }
    
    public struct PeerConnectionSetLocalDescriptionData: Decodable {
        let peerConnectionId: String
        let type: String
        let sdp: String?
    }
    
    public struct PeerConnectionSetRemoteDescriptionData: Decodable {
        let peerConnectionId: String
        let type: String
        let sdp: String?
    }
    
    public struct PeerConnectionAddIceCandidateData: Decodable {
        let peerConnectionId: String
        let sdpMid: String?
        let sdpMLineIndex: Int?
        let sdp: String?
    }
    
    public struct PeerConnectionCloseData: Decodable {
        let peerConnectionId: String
    }
    
    public struct RtpTransceiverSetDirectionData: Decodable {
        let transceiverId: String
        let direction: String
    }
    
    public struct RtpTransceiverReleaseData: Decodable {
        let transceiverId: String
    }
    
    public struct RtpSenderReplaceTrackData: Decodable {
        let transceiverId: String
        let trackId: String?
    }
    
    public struct RtpSenderSetStreamsData: Decodable {
        let transceiverId: String
        let streamIds: [String]
    }
    
    public struct MediaStreamTrackSetEnabledData: Decodable {
        let trackId: String
        let enabled: Bool
    }
    
    public struct MediaStreamTrackStopData: Decodable {
        let trackId: String
    }
    
    public struct MediaStreamTrackReleaseData: Decodable {
        let trackId: String
    }
    
    public struct PeerConnectionConnectionStateChangeEventData: Encodable {
        let peerConnectionId: String
        let connectionState: String
    }
    
    public struct PeerConnectionSignalingStateChangeEventData: Encodable {
        let peerConnectionId: String
        let signalingState: String
    }
    
    public struct PeerConnectionIceCandidateEventData: Encodable {
        let peerConnectionId: String
        let candidate: String
        let sdpMid: NullEncodable<String>
        let sdpMLineIndex: NullEncodable<Int>
    }
    
    public struct PeerConnectionTrackEventData: Encodable {
        let peerConnectionId: String
        let transceiverId: String
        let trackId: String
        let streamIds: [String]
        let kind: String
        let mid: NullEncodable<String>
        let direction: String
        let currentDirection: NullEncodable<String>
    }
    
    public struct PeerConnectionNegotiationNeededEventData: Encodable {
        let peerConnectionId: String
    }
    
    public struct RtpTransceiverStateData: Encodable {
        let transceiverId: String
        let mid: NullEncodable<String>
        let direction: String
        let currentDirection: NullEncodable<String>
    }
}
