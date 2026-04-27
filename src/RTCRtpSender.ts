import Detonator from "detonator";

import { MediaStreamTrack } from "./MediaStreamTrack";
import { MediaStream } from "./MediaStream";

export class RTCRtpSender {
  #track: MediaStreamTrack | null = null;

  constructor(private transceiverId: string) {}

  public get track(): MediaStreamTrack | null {
    return this.#track;
  }

  public async replaceTrack(track: MediaStreamTrack | null): Promise<void> {
    await Detonator.request(
      "com.iconshot.detonator.webrtc.rtpsender::replaceTrack",
      { transceiverId: this.transceiverId, trackId: track?.id ?? null },
    ).fetch();

    if (this.#track !== null) {
      this.#track.removeSender(this);
    }

    if (track !== null) {
      track.addSender(this);
    }

    this.#track = track;
  }

  public setStreams(...streams: MediaStream[]): void {
    Detonator.send("com.iconshot.detonator.webrtc.rtpsender::setStreams", {
      transceiverId: this.transceiverId,
      streamIds: streams.map((stream): string => stream.id),
    });
  }
}
