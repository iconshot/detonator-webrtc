import Detonator

import WebRTC

public class WebRTCPeerConnectionDelegate: NSObject, RTCPeerConnectionDelegate {
    private let detonator: Detonator
    
    private let peerConnectionId: String
        
    init(_ detonator: Detonator, _ peerConnectionId: String) {
        self.detonator = detonator
        self.peerConnectionId = peerConnectionId
    }
    
    public func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        guard WebRTCModule.peerConnectionMap[peerConnectionId] != nil else {
            return
        }
        
        let tmpData = WebRTCModule.PeerConnectionIceCandidateEventData(
            peerConnectionId: peerConnectionId,
            candidate: candidate.sdp,
            sdpMid: NullEncodable(candidate.sdpMid),
            sdpMLineIndex: NullEncodable(Int(candidate.sdpMLineIndex))
        )
        
        detonator.send("com.iconshot.detonator.webrtc.peerconnection.icecandidate", tmpData)
    }
    
    public func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCPeerConnectionState) {
        guard WebRTCModule.peerConnectionMap[peerConnectionId] != nil else {
            return
        }
        
        let state: String

        switch stateChanged {
        case .connecting: state = "connecting"
        case .connected: state = "connected"
        case .disconnected: state = "disconnected"
        case .failed: state = "failed"
        case .closed: state = "closed"
        case .new: fallthrough
        default: state = "new"
        }

        let tmpData = WebRTCModule.PeerConnectionConnectionStateChangeEventData(
            peerConnectionId: peerConnectionId,
            connectionState: state
        )

        detonator.send("com.iconshot.detonator.webrtc.peerconnection.connectionstatechange", tmpData)
    }
    
    public func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {
        guard WebRTCModule.peerConnectionMap[peerConnectionId] != nil else {
            return
        }
        
        let state: String

        switch stateChanged {
        case .closed: state = "closed"
        case .haveLocalOffer: state = "have-local-offer"
        case .haveLocalPrAnswer: state = "have-local-pranswer"
        case .haveRemoteOffer: state = "have-remote-offer"
        case .haveRemotePrAnswer: state = "have-remote-pranswer"
        case .stable: fallthrough
        default: state = "stable"
        }

        let tmpData = WebRTCModule.PeerConnectionSignalingStateChangeEventData(
            peerConnectionId: peerConnectionId,
            signalingState: state
        )

        detonator.send("com.iconshot.detonator.webrtc.peerconnection.signalingstatechange", tmpData)
    }

    public func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {
    }

    public func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {
    }

    public func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {
        guard WebRTCModule.peerConnectionMap[peerConnectionId] != nil else {
            return
        }
        
        let tmpData = WebRTCModule.PeerConnectionNegotiationNeededEventData(peerConnectionId: peerConnectionId)
        
        detonator.send("com.iconshot.detonator.webrtc.peerconnection.negotiationneeded", tmpData)
    }

    public func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
    }

    public func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {
    }

    public func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {
    }

    public func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {
    }
}
