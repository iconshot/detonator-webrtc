import Detonator

import WebRTC

class WebRTCViewElement: Element {
    private var videoTrack: RTCVideoTrack? = nil
    
    override public func decodeAttributes() -> WebRTCViewElementAttributes? {
        return super.decodeAttributes()
    }
    
    override public func createView() -> RTCMTLVideoView {
        return RTCMTLVideoView()
    }
    
    override public func setUpView() -> Void {
        let view = view as! RTCMTLVideoView
        
        setRequestListener("com.iconshot.detonator.webrtc.view::pipeTrack") { promise, value in
            let data: PipeTrackData = self.detonator.decode(value)!
            
            var track: RTCVideoTrack? = nil
            
            if let trackId = data.trackId {
                let trackMap = WebRTCModule.mediaStreamTrackMap[trackId]!
                
                track = trackMap["renderer"] as! RTCVideoTrack
            }
            
            if let videoTrack = self.videoTrack {
                videoTrack.remove(view)
            }
            
            self.videoTrack = track
            
            if let track = track {
                track.add(view)
            }
            
            promise.resolve()
        }
    }
    
    override func patchView() {
        let view = view as! RTCMTLVideoView
        
        let attributes = attributes as! WebRTCViewElementAttributes
        let prevAttributes = prevAttributes as? WebRTCViewElementAttributes
        
        let mirror = attributes.mirror
        let prevMirror = prevAttributes?.mirror
        
        let patchMirror = forcePatch || mirror != prevMirror
        
        if patchMirror {
            view.transform = CGAffineTransform(scaleX: mirror ? -1 : 1, y: 1)
        }
    }
    
    override public func patchObjectFit(objectFit: String?) {
        let view = view as! RTCMTLVideoView
        
        switch objectFit {
        case "cover":
            view.videoContentMode = .scaleAspectFill
            
            break
            
        case "contain":
            view.videoContentMode = .scaleAspectFit
            
            break
            
        case "fill":
            view.videoContentMode = .scaleToFill
            
            break
            
        default:
            view.videoContentMode = .scaleAspectFill
            
            break
        }
    }
    
    override public func removeView() {
        let view = view as! RTCMTLVideoView
        
        if let videoTrack = self.videoTrack {
            videoTrack.remove(view)
        }
    }
    
    class WebRTCViewElementAttributes: Attributes {
        var mirror: Bool
        
        required init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            
            mirror = try container.decode(Bool.self, forKey: .mirror)
            
            try super.init(from: decoder)
        }
        
        private enum CodingKeys: String, CodingKey {
            case mirror
        }
    }
    
    public struct PipeTrackData: Decodable {
        let trackId: String?
    }
}
