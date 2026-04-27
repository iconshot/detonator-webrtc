import { MediaStreamTrack } from "./MediaStreamTrack";

export class RTCRtpReceiver {
  constructor(
    private transceiverId: string,
    public readonly track: MediaStreamTrack,
  ) {}
}
