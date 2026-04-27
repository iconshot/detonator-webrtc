import Detonator from "detonator";

import { EverEmitter } from "everemitter";

import { v4 as uuid } from "uuid";

import { RTCConfiguration } from "./RTCConfiguration";
import { MediaStream } from "./MediaStream";
import { MediaStreamTrack, MediaStreamTrackKind } from "./MediaStreamTrack";
import { RTCRtpTransceiver } from "./RTCRtpTransceiver";

type RTCPeerConnectionSignatures = {
  connectionstatechange: (data: {
    connectionState: RTCPeerConnectionState;
  }) => void;
  signalingstatechange: (data: { signalingState: RTCSignalingState }) => void;
  icecandidate: (data: { candidate: RTCIceCandidate | null }) => void;
  transceiver: (data: {
    transceiver: RTCRtpTransceiver;
    track: MediaStreamTrack;
    streams: MediaStream[];
  }) => void;
  negotiationneeded: () => void;
};

export class RTCPeerConnection extends EverEmitter<RTCPeerConnectionSignatures> {
  private id: string = uuid();

  #connectionState: RTCPeerConnectionState = "new";
  #signalingState: RTCSignalingState = "stable";

  private remoteStreams: Map<string, MediaStream> = new Map();

  private transceivers: Map<string, RTCRtpTransceiver> = new Map();

  private connectionStateChangeListener: (value: string) => any;

  private signalingStateChangeListener: (value: string) => any;

  private iceCandidateListener: (value: string) => any;

  private transceiverListener: (value: string) => any;

  private negotiationNeededListener: (value: string) => any;

  constructor(configuration?: RTCConfiguration) {
    super();

    this.connectionStateChangeListener = (value): any => {
      const data: {
        peerConnectionId: string;
        connectionState: RTCPeerConnectionState;
      } = JSON.parse(value);

      if (this.id !== data.peerConnectionId) {
        return true;
      }

      this.#connectionState = data.connectionState;

      this.emit("connectionstatechange", {
        connectionState: data.connectionState,
      });

      return false;
    };

    this.signalingStateChangeListener = (value): any => {
      const data: {
        peerConnectionId: string;
        signalingState: RTCSignalingState;
      } = JSON.parse(value);

      if (this.id !== data.peerConnectionId) {
        return true;
      }

      this.#signalingState = data.signalingState;

      this.emit("signalingstatechange", {
        signalingState: data.signalingState,
      });

      return false;
    };

    this.iceCandidateListener = (value): any => {
      const data: {
        peerConnectionId: string;
        candidate: string;
        sdpMid: string | null;
        sdpMLineIndex: number | null;
      } = JSON.parse(value);

      if (this.id !== data.peerConnectionId) {
        return true;
      }

      this.emit("icecandidate", {
        candidate: new RTCIceCandidate({
          candidate: data.candidate,
          sdpMid: data.sdpMid,
          sdpMLineIndex: data.sdpMLineIndex,
        }),
      });

      return false;
    };

    this.transceiverListener = (value): any => {
      const data: {
        peerConnectionId: string;
        transceiverId: string;
        trackId: string;
        streamIds: string[];
        kind: MediaStreamTrackKind;
        mid: string | null;
        direction: RTCRtpTransceiverDirection;
        currentDirection: RTCRtpTransceiverDirection | null;
      } = JSON.parse(value);

      if (this.id !== data.peerConnectionId) {
        return true;
      }

      let transceiver = this.transceivers.get(data.transceiverId) ?? null;

      if (transceiver === null) {
        const receiverTrack = new MediaStreamTrack(data.trackId, data.kind);

        transceiver = new RTCRtpTransceiver(
          data.transceiverId,
          data.direction,
          receiverTrack,
        );

        this.transceivers.set(data.transceiverId, transceiver);
      }

      transceiver.setState(data.mid, data.direction, data.currentDirection);

      const track = transceiver.receiver.track;

      const streams = data.streamIds.map((streamId): MediaStream => {
        let stream = this.remoteStreams.get(streamId) ?? null;

        if (stream === null) {
          stream = new MediaStream(streamId);

          this.remoteStreams.set(streamId, stream);
        }

        const tracks = stream.getTracks();

        if (!tracks.includes(track)) {
          tracks.push(track);
        }

        return stream;
      });

      this.emit("transceiver", { transceiver, track, streams });

      return false;
    };

    this.negotiationNeededListener = (value): any => {
      const data: { peerConnectionId: string } = JSON.parse(value);

      if (this.id !== data.peerConnectionId) {
        return true;
      }

      this.emit("negotiationneeded");

      return false;
    };

    Detonator.emitter.on(
      "com.iconshot.detonator.webrtc.peerconnection.connectionstatechange",
      this.connectionStateChangeListener,
    );

    Detonator.emitter.on(
      "com.iconshot.detonator.webrtc.peerconnection.signalingstatechange",
      this.signalingStateChangeListener,
    );

    Detonator.emitter.on(
      "com.iconshot.detonator.webrtc.peerconnection.icecandidate",
      this.iceCandidateListener,
    );

    Detonator.emitter.on(
      "com.iconshot.detonator.webrtc.peerconnection.transceiver",
      this.transceiverListener,
    );

    Detonator.emitter.on(
      "com.iconshot.detonator.webrtc.peerconnection.negotiationneeded",
      this.negotiationNeededListener,
    );

    const tmpConfiguration = configuration ?? null;

    if (tmpConfiguration !== null) {
      if (tmpConfiguration.iceServers !== undefined) {
        tmpConfiguration.iceServers = tmpConfiguration.iceServers.map(
          (iceServer): RTCIceServer => ({
            ...iceServer,
            urls: Array.isArray(iceServer.urls)
              ? iceServer.urls
              : [iceServer.urls],
          }),
        );
      }
    }

    Detonator.send("com.iconshot.detonator.webrtc.peerconnection::init", {
      peerConnectionId: this.id,
      configuration: tmpConfiguration,
    });
  }

  public get connectionState() {
    return this.#connectionState;
  }

  public get signalingState() {
    return this.#signalingState;
  }

  public addTransceiver(
    kind: MediaStreamTrackKind,
    init: RTCRtpTransceiverInit,
  ): RTCRtpTransceiver {
    const tmpInit: RTCRtpTransceiverInit = {};

    tmpInit.direction = init.direction ?? "sendrecv";

    const transceiverId = uuid();
    const receiverTrackId = uuid();

    const receiverTrack = new MediaStreamTrack(receiverTrackId, kind);

    const transceiver = new RTCRtpTransceiver(
      transceiverId,
      tmpInit.direction,
      receiverTrack,
    );

    this.transceivers.set(transceiverId, transceiver);

    Detonator.send(
      "com.iconshot.detonator.webrtc.peerconnection::addTransceiver",
      {
        peerConnectionId: this.id,
        transceiverId: transceiver.id,
        kind,
        configuration: tmpInit,
        receiverTrackId,
      },
    );

    return transceiver;
  }

  public getTransceivers(): RTCRtpTransceiver[] {
    return Array.from(this.transceivers.values());
  }

  public getRemoteStreams(): MediaStream[] {
    return Array.from(this.remoteStreams.values());
  }

  public async createOffer(): Promise<RTCSessionDescriptionInit> {
    const result: { type: RTCSdpType; sdp: string } = await Detonator.request(
      "com.iconshot.detonator.webrtc.peerconnection::createOffer",
      { peerConnectionId: this.id },
    ).fetchAndDecode();

    return { type: result.type, sdp: result.sdp };
  }

  public async createAnswer(): Promise<RTCSessionDescriptionInit> {
    const result: { type: RTCSdpType; sdp: string } = await Detonator.request(
      "com.iconshot.detonator.webrtc.peerconnection::createAnswer",
      { peerConnectionId: this.id },
    ).fetchAndDecode();

    return { type: result.type, sdp: result.sdp };
  }

  public async setLocalDescription(
    description: RTCSessionDescriptionInit,
  ): Promise<void> {
    await Detonator.request(
      "com.iconshot.detonator.webrtc.peerconnection::setLocalDescription",
      {
        peerConnectionId: this.id,
        type: description.type,
        sdp: description.sdp,
      },
    ).fetch();
  }

  public async setRemoteDescription(
    description: RTCSessionDescriptionInit,
  ): Promise<void> {
    await Detonator.request(
      "com.iconshot.detonator.webrtc.peerconnection::setRemoteDescription",
      {
        peerConnectionId: this.id,
        type: description.type,
        sdp: description.sdp,
      },
    ).fetch();
  }

  public async addIceCandidate(candidate: RTCIceCandidateInit): Promise<void> {
    await Detonator.request(
      "com.iconshot.detonator.webrtc.peerconnection::addIceCandidate",
      {
        peerConnectionId: this.id,
        sdpMid: candidate.sdpMid,
        sdpMLineIndex: candidate.sdpMLineIndex,
        sdp: candidate.candidate,
      },
    ).fetch();
  }

  public async close(): Promise<void> {
    this.#connectionState = "closed";

    const promises: Promise<void>[] = [];

    for (const transceiver of this.transceivers.values()) {
      promises.push(transceiver.close());
    }

    await Promise.all(promises);

    Detonator.emitter.off(
      "com.iconshot.detonator.webrtc.peerconnection.connectionstatechange",
      this.connectionStateChangeListener,
    );

    Detonator.emitter.off(
      "com.iconshot.detonator.webrtc.peerconnection.signalingstatechange",
      this.signalingStateChangeListener,
    );

    Detonator.emitter.off(
      "com.iconshot.detonator.webrtc.peerconnection.icecandidate",
      this.iceCandidateListener,
    );

    Detonator.emitter.off(
      "com.iconshot.detonator.webrtc.peerconnection.transceiver",
      this.transceiverListener,
    );

    Detonator.emitter.off(
      "com.iconshot.detonator.webrtc.peerconnection.negotiationneeded",
      this.negotiationNeededListener,
    );

    Detonator.send("com.iconshot.detonator.webrtc.peerconnection::close", {
      peerConnectionId: this.id,
    });
  }
}
