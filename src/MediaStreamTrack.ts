import Detonator from "detonator";

import { RTCRtpSender } from "./RTCRtpSender";

export type MediaStreamTrackKind = "audio" | "video";

export class MediaStreamTrack {
  #enabled: boolean = true;

  private senders: Set<RTCRtpSender> = new Set();

  private stopped: boolean = false;

  constructor(
    public readonly id: string,
    public readonly kind: MediaStreamTrackKind,
  ) {}

  public get enabled() {
    return this.#enabled;
  }

  public set enabled(value: boolean) {
    this.#enabled = value;

    Detonator.send(
      "com.iconshot.detonator.webrtc.mediastreamtrack::setEnabled",
      { trackId: this.id, enabled: value },
    );
  }

  public addSender(sender: RTCRtpSender): void {
    this.senders.add(sender);
  }

  public removeSender(sender: RTCRtpSender): void {
    this.senders.delete(sender);
  }

  public async stop(): Promise<void> {
    if (this.stopped) {
      return;
    }

    this.stopped = true;

    this.enabled = false;

    await Detonator.request(
      "com.iconshot.detonator.webrtc.mediastreamtrack::stop",
      { trackId: this.id },
    ).fetch();

    const promises: Promise<void>[] = [];

    for (const sender of this.senders) {
      promises.push(sender.replaceTrack(null));
    }

    await Promise.all(promises);
  }

  public release(): void {
    Detonator.send("com.iconshot.detonator.webrtc.mediastreamtrack::release", {
      trackId: this.id,
    });
  }
}
