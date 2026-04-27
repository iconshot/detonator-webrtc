import Detonator from "detonator";

import { MediaStreamTrack } from "./MediaStreamTrack";
import { MediaStream } from "./MediaStream";

export type MediaStreamConstraints = {
  video?: { front: boolean } | null;
  audio?: boolean | null;
};

export class WebRTC {
  public static async requestVideoPermission(): Promise<boolean> {
    return await Detonator.request(
      "com.iconshot.detonator.webrtc::requestVideoPermission",
    ).fetchAndDecode();
  }

  public static async requestAudioPermission(): Promise<boolean> {
    return await Detonator.request(
      "com.iconshot.detonator.webrtc::requestAudioPermission",
    ).fetchAndDecode();
  }

  public static async init(): Promise<void> {
    await Detonator.request("com.iconshot.detonator.webrtc::init").fetch();
  }

  public static async destroy(): Promise<void> {
    await Detonator.request("com.iconshot.detonator.webrtc::destroy").fetch();
  }

  public static async getMedia({
    video = null,
    audio = null,
  }: MediaStreamConstraints): Promise<MediaStream> {
    const result: {
      streamId: string;
      tracks: { id: string; kind: MediaStreamTrack["kind"] }[];
    } = await Detonator.request("com.iconshot.detonator.webrtc::getMedia", {
      video,
      audio,
    }).fetchAndDecode();

    const tracks = result.tracks.map(
      (resultTrack): MediaStreamTrack =>
        new MediaStreamTrack(resultTrack.id, resultTrack.kind),
    );

    return new MediaStream(result.streamId, tracks);
  }
}
