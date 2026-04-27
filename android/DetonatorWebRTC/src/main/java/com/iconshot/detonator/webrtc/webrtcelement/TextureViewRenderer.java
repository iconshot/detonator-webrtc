package com.iconshot.detonator.webrtc.webrtcelement;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import android.view.TextureView;

import org.webrtc.EglBase;
import org.webrtc.GlRectDrawer;
import org.webrtc.VideoFrame;
import org.webrtc.VideoSink;

public class TextureViewRenderer extends TextureView
        implements TextureView.SurfaceTextureListener, VideoSink {
    private EglBase eglBase;
    private GlRectDrawer drawer;

    private Surface surface;

    private final Object lock = new Object();

    private boolean isSurfaceReady = false;

    private boolean isReleased = false;

    private HandlerThread renderThread;

    private Handler renderHandler;

    private boolean mirror = false;
    private String objectFit = null;

    public TextureViewRenderer(Context context) {
        super(context);

        setSurfaceTextureListener(this);
    }

    public void init(EglBase.Context sharedContext) {
        renderThread = new HandlerThread("TextureViewRendererThread");

        renderThread.start();

        renderHandler = new Handler(renderThread.getLooper());

        renderHandler.post(() -> {
            eglBase = EglBase.create(sharedContext, EglBase.CONFIG_RGBA);

            drawer = new GlRectDrawer();
        });
    }

    public void release() {
        isReleased = true;

        synchronized (lock) {
            isSurfaceReady = false;
        }

        Handler handler = renderHandler;

        if (handler != null) {
            handler.removeCallbacksAndMessages(null);

            handler.post(() -> {
                if (drawer != null) {
                    drawer.release();

                    drawer = null;
                }

                if (eglBase != null) {
                    eglBase.release();

                    eglBase = null;
                }
            });
        }

        if (renderThread != null) {
            renderThread.quitSafely();

            try {
                renderThread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            renderThread = null;
        }

        renderHandler = null;
    }

    public void setMirror(boolean mirror) {
        this.mirror = mirror;
    }

    public void setObjectFit(String objectFit) {
        this.objectFit = objectFit;
    }

    // texture lifecycle

    @Override

    public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
        Handler handler = renderHandler;

        if (handler == null || isReleased) {
            return;
        }

        handler.post(() -> {
            surface = new Surface(surfaceTexture);

            eglBase.createSurface(surface);
            eglBase.makeCurrent();

            isSurfaceReady = true;
        });
    }

    @Override

    public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
        Handler handler = renderHandler;

        isSurfaceReady = false;

        if (handler != null) {
            handler.post(() -> {
                if (eglBase != null) {
                    eglBase.detachCurrent();
                    eglBase.releaseSurface();
                }

                if (surface != null) {
                    surface.release();

                    surface = null;
                }
            });
        }

        return true;
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}

    // track integration

    @Override
    public void onFrame(VideoFrame frame) {
        frame.retain();

        Handler handler = renderHandler;

        if (handler == null || isReleased) {
            frame.release();

            return;
        }

        handler.post(() -> {
            try {
                renderFrame(frame);
            } finally {
                frame.release();
            }
        });
    }

    private void renderFrame(VideoFrame frame) {
        if (!isSurfaceReady || eglBase == null) {
            return;
        }

        int viewWidth = getWidth();
        int viewHeight = getHeight();

        GLES20.glViewport(0, 0, viewWidth, viewHeight);
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

        eglBase.makeCurrent();

        int frameWidth = 0;
        int frameHeight = 0;
        int viewportX = 0;
        int viewportY = 0;

        int videoWidth = frame.getRotatedWidth();
        int videoHeight = frame.getRotatedHeight();

        float viewRatio = (float) viewWidth / viewHeight;
        float videoRatio = (float) videoWidth / videoHeight;

        switch (objectFit) {
            case "contain": {
                if (videoRatio > viewRatio) {
                    // video is wider → fit width

                    frameWidth = viewWidth;
                    frameHeight = (int) (viewWidth / videoRatio);
                } else {
                    // video is taller → fit height

                    frameHeight = viewHeight;
                    frameWidth = (int) (viewHeight * videoRatio);
                }

                viewportX = (viewWidth - frameWidth) / 2;
                viewportY = (viewHeight - frameHeight) / 2;

                break;
            }

            case "cover": {
                if (videoRatio > viewRatio) {
                    // video is wider → fill height, crop width

                    frameHeight = viewHeight;
                    frameWidth = (int) (viewHeight * videoRatio);

                } else {
                    // video is taller → fill width, crop height

                    frameWidth = viewWidth;
                    frameHeight = (int) (viewWidth / videoRatio);
                }

                viewportX = (viewWidth - frameWidth) / 2;
                viewportY = (viewHeight - frameHeight) / 2;

                break;
            }

            case "fill": {
                frameWidth = viewWidth;
                frameHeight = viewHeight;
                viewportX = 0;
                viewportY = 0;

                break;
            }
        }

        VideoFrame.Buffer buffer = frame.getBuffer();

        if (buffer instanceof VideoFrame.TextureBuffer) {
            VideoFrame.TextureBuffer textureBuffer = (VideoFrame.TextureBuffer) buffer;

            int textureId = textureBuffer.getTextureId();

            float[] textureMatrix = convertMatrix(textureBuffer.getTransformMatrix());

            if (frame.getRotation() != 0) {
                textureMatrix = rotateMatrix(textureMatrix, frame.getRotation());
            }

            if (mirror) {
                textureMatrix = mirrorMatrix(textureMatrix);
            }

            if (textureBuffer.getType() == VideoFrame.TextureBuffer.Type.OES) {
                drawer.drawOes(
                        textureId,
                        textureMatrix,
                        frameWidth,
                        frameHeight,
                        viewportX,
                        viewportY,
                        frameWidth,
                        frameHeight
                );
            } else {
                drawer.drawRgb(
                        textureId,
                        textureMatrix,
                        frameWidth,
                        frameHeight,
                        viewportX,
                        viewportY,
                        frameWidth,
                        frameHeight
                );
            }
        }

        eglBase.swapBuffers();
    }

    private float[] convertMatrix(Matrix inputMatrix) {
        float[] values = new float[9];

        inputMatrix.getValues(values);

        float[] outputMatrix = new float[16];

        outputMatrix[0]  = values[0]; // scale X
        outputMatrix[1]  = values[3]; // skew Y
        outputMatrix[2]  = 0;
        outputMatrix[3]  = 0;
        outputMatrix[4]  = values[1]; // skew X
        outputMatrix[5]  = values[4]; // scale Y
        outputMatrix[6]  = 0;
        outputMatrix[7]  = 0;
        outputMatrix[8]  = 0;
        outputMatrix[9]  = 0;
        outputMatrix[10] = 1;
        outputMatrix[11] = 0;
        outputMatrix[12] = values[2]; // translate X
        outputMatrix[13] = values[5]; // translate Y
        outputMatrix[14] = 0;
        outputMatrix[15] = 1;

        return outputMatrix;
    }

    private float[] rotateMatrix(float[] matrix, int rotation) {
        float[] rotationMatrix = new float[16];

        android.opengl.Matrix.setIdentityM(rotationMatrix, 0);
        android.opengl.Matrix.translateM(rotationMatrix, 0, 0.5f, 0.5f, 0f);
        android.opengl.Matrix.rotateM(rotationMatrix, 0, rotation, 0f, 0f, 1f);
        android.opengl.Matrix.translateM(rotationMatrix, 0, -0.5f, -0.5f, 0f);

        float[] resultMatrix = new float[16];

        android.opengl.Matrix.multiplyMM(resultMatrix, 0, matrix, 0, rotationMatrix, 0);

        return resultMatrix;
    }

    private float[] mirrorMatrix(float[] matrix) {
        float[] mirrorMatrix = new float[16];

        android.opengl.Matrix.setIdentityM(mirrorMatrix, 0);
        android.opengl.Matrix.translateM(mirrorMatrix, 0, 0.5f, 0.5f, 0f);
        android.opengl.Matrix.scaleM(mirrorMatrix, 0, -1f, 1f, 1f); // horizontal flip
        android.opengl.Matrix.translateM(mirrorMatrix, 0, -0.5f, -0.5f, 0f);

        float[] resultMatrix = new float[16];

        android.opengl.Matrix.multiplyMM(resultMatrix, 0, matrix, 0, mirrorMatrix, 0);

        return resultMatrix;
    }
}