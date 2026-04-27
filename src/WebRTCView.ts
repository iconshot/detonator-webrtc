import $, { Ref } from "untrue";

import Detonator, { BaseView, ViewProps } from "detonator";

import { MediaStreamTrack } from "./MediaStreamTrack";

export interface WebRTCViewProps extends ViewProps {
  mirror?: boolean;
}

export class WebRTCView extends BaseView<WebRTCViewProps> {
  private trackId: string | null = null;

  private elementRef: Ref<Element> = new Ref();

  public async pipeTrack(track: MediaStreamTrack | null): Promise<void> {
    if (track !== null && track.kind !== "video") {
      throw new Error("Only video tracks can be piped to WebRTCView.");
    }

    const element = this.elementRef.value;

    if (element === null) {
      throw new Error("WebRTCView element is not mounted.");
    }

    const trackId = track?.id ?? null;

    if (this.trackId === trackId) {
      return;
    }

    this.trackId = trackId;

    await Detonator.request("com.iconshot.detonator.webrtc.view::pipeTrack", {
      trackId,
    })
      .withEdge(element)
      .fetch();
  }

  public render(): any {
    const { children, ...attributes } = this.props;

    const mirror = attributes.mirror ?? false;

    const tmpAttributes = { ref: this.elementRef, ...attributes, mirror };

    return $("com.iconshot.detonator.webrtc.view", tmpAttributes);
  }
}
