import Detonator from "detonator";

import { RTCRtpReceiver } from "./RTCRtpReceiver";
import { RTCRtpSender } from "./RTCRtpSender";
import { MediaStreamTrack } from "./MediaStreamTrack";

export class RTCRtpTransceiver {
  #mid: string | null = null;
  #direction: RTCRtpTransceiverDirection = "sendrecv";
  #currentDirection: RTCRtpTransceiverDirection | null = null;

  public sender: RTCRtpSender;
  public receiver: RTCRtpReceiver;

  private stateListener: (value: string) => any;

  constructor(
    public readonly id: string,
    direction: RTCRtpTransceiverDirection,
    receiverTrack: MediaStreamTrack,
  ) {
    this.sender = new RTCRtpSender(this.id);
    this.receiver = new RTCRtpReceiver(this.id, receiverTrack);

    this.#direction = direction;

    this.stateListener = (value): any => {
      const data: {
        transceiverId: string;
        mid: string | null;
        direction: RTCRtpTransceiverDirection;
        currentDirection: RTCRtpTransceiverDirection | null;
      } = JSON.parse(value);

      if (this.id !== data.transceiverId) {
        return true;
      }

      this.setState(data.mid, data.direction, data.currentDirection);

      return false;
    };

    Detonator.emitter.on(
      "com.iconshot.detonator.webrtc.rtptransceiver.state",
      this.stateListener,
    );
  }

  public get mid() {
    return this.#mid;
  }

  public get direction() {
    return this.#direction;
  }

  public set direction(value: RTCRtpTransceiverDirection) {
    this.#direction = value;

    Detonator.send(
      "com.iconshot.detonator.webrtc.rtptransceiver::setDirection",
      { transceiverId: this.id, direction: value },
    );
  }

  public get currentDirection() {
    return this.#currentDirection;
  }

  public setState(
    mid: string | null,
    direction: RTCRtpTransceiverDirection,
    currentDirection: RTCRtpTransceiverDirection | null,
  ): void {
    this.#mid = mid;
    this.#direction = direction;
    this.#currentDirection = currentDirection;
  }

  public async close(): Promise<void> {
    await this.receiver.track.stop();

    this.receiver.track.release();

    await this.sender.replaceTrack(null);

    Detonator.emitter.off(
      "com.iconshot.detonator.webrtc.rtptransceiver.state",
      this.stateListener,
    );

    Detonator.send("com.iconshot.detonator.webrtc.rtptransceiver::close", {
      transceiverId: this.id,
    });
  }
}
