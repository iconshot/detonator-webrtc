import { MediaStreamTrack } from "./MediaStreamTrack";

export class MediaStream {
  constructor(
    public readonly id: string,
    private tracks: MediaStreamTrack[] = [],
  ) {}

  public getTracks(): MediaStreamTrack[] {
    return this.tracks;
  }

  public getAudioTracks(): MediaStreamTrack[] {
    return this.tracks.filter((track): boolean => track.kind === "audio");
  }

  public getVideoTracks(): MediaStreamTrack[] {
    return this.tracks.filter((track): boolean => track.kind === "video");
  }
}
