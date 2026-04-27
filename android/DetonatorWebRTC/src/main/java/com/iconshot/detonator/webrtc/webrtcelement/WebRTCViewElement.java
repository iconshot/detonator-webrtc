package com.iconshot.detonator.webrtc.webrtcelement;

import android.view.View;

import com.iconshot.detonator.Detonator;
import com.iconshot.detonator.element.Element;
import com.iconshot.detonator.element.videoelement.VideoLayout;
import com.iconshot.detonator.layout.ViewLayout;

import com.iconshot.detonator.webrtc.WebRTCModule;

import org.webrtc.EglBase;
import org.webrtc.MediaStreamTrack;
import org.webrtc.VideoTrack;

import java.util.Map;

public class WebRTCViewElement extends Element<VideoLayout, WebRTCViewElement.Attributes> {
    private TextureViewRenderer rendererView;

    private VideoTrack videoTrack;

    public WebRTCViewElement(Detonator detonator) {
        super(detonator);
    }

    public Class<WebRTCViewElement.Attributes> getAttributesClass() {
        return WebRTCViewElement.Attributes.class;
    }

    @Override
    protected VideoLayout createView() {
        VideoLayout view = new VideoLayout(detonator.context);

        rendererView = new TextureViewRenderer(detonator.context);

        rendererView.setOpaque(false);

        rendererView.setOnClickListener((View v) -> {
            view.callOnClick();
        });

        view.addView(rendererView);

        return view;
    }

    @Override
    protected void setUpView() {
        EglBase.Context eglBaseContext = WebRTCModule.eglBase.getEglBaseContext();

        rendererView.init(eglBaseContext);

        setRequestListener("com.iconshot.detonator.webrtc.view::pipeTrack", (promise, value) -> {
            PipeTrackData data = detonator.decode(value, PipeTrackData.class);

            VideoTrack track = null;

            if (data.trackId != null) {
                Map<String, MediaStreamTrack> trackMap = WebRTCModule.mediaStreamTrackMap.get(data.trackId);

                track = (VideoTrack) trackMap.get("renderer");
            }

            if (videoTrack != null) {
                videoTrack.removeSink(rendererView);
            }

            videoTrack = track;

            if (track != null) {
                track.addSink(rendererView);
            }

            promise.resolve();
        });
    }

    @Override
    protected void patchView() {
        super.patchView();

        boolean mirror = attributes.mirror;
        Boolean prevMirror = prevAttributes != null ? prevAttributes.mirror : null;

        boolean patchMirror = forcePatch || (prevMirror != null && mirror != prevMirror);

        if (patchMirror) {
            rendererView.setMirror(mirror);
        }
    }

    protected void patchBackgroundColor(
            Object backgroundColor,
            Object borderRadius,
            Object borderRadiusTopLeft,
            Object borderRadiusTopRight,
            Object borderRadiusBottomLeft,
            Object borderRadiusBottomRight
    ) {
        super.patchBackgroundColor(
                backgroundColor,
                borderRadius,
                borderRadiusTopLeft,
                borderRadiusTopRight,
                borderRadiusBottomLeft,
                borderRadiusBottomRight
        );

        ViewLayout.LayoutParams layoutParams = (ViewLayout.LayoutParams) view.getLayoutParams();

        layoutParams.onLayoutClosures.put("borderRadius", () -> {
            float[] radii = getRadii(
                    borderRadius,
                    borderRadiusTopLeft,
                    borderRadiusTopRight,
                    borderRadiusBottomLeft,
                    borderRadiusBottomRight
            );

            view.setRadii(radii);
        });
    }

    @Override
    protected void patchObjectFit(String objectFit) {
        String tmpObjectFit = objectFit != null ? objectFit : "cover";

        rendererView.setObjectFit(tmpObjectFit);
    }

    @Override
    protected void removeView() {
        if (videoTrack != null) {
            videoTrack.removeSink(rendererView);
        }

        rendererView.release();
    }

    public static class Attributes extends Element.Attributes {
        boolean mirror;
    }

    public static class PipeTrackData {
        String trackId;
    }
}
