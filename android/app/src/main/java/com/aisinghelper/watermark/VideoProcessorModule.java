/**
 * VideoProcessorModule.java
 * Android 原生视频处理模块 - 使用 MediaCodec + EGL
 *
 * 功能：
 * 1. 提取视频帧 (MediaMetadataRetriever)
 * 2. 合成视频 (MediaCodec + MediaMuxer + EGL渲染Bitmap)
 * 3. 获取视频信息
 *
 * 零外部依赖，使用 Android 内置 API
 */

package com.aisinghelper.watermark;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.NonNull;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.module.annotations.ReactModule;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ReactModule(name = VideoProcessorModule.NAME)
public class VideoProcessorModule extends ReactContextBaseJavaModule {
    public static final String NAME = "VideoProcessorModule";
    private static final String TAG = "VideoProcessor";
    private static final long TIMEOUT_US = 10000L;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    // OpenGL shader IDs
    private int glProgram;
    private int glTextureId = -1;
    private FloatBuffer quadBuffer;

    public VideoProcessorModule(ReactApplicationContext context) {
        super(context);
    }

    @Override
    @NonNull
    public String getName() { return NAME; }

    // ==================== 公开 API ====================

    @ReactMethod
    public void getVideoInfo(String videoPath, Promise promise) {
        executor.execute(() -> {
            MediaMetadataRetriever retriever = null;
            try {
                String cleanPath = cleanPath(videoPath);
                retriever = new MediaMetadataRetriever();
                retriever.setDataSource(cleanPath);

                WritableMap info = Arguments.createMap();
                String dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                String w   = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                String h   = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                String rot  = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);

                info.putDouble("duration", dur  != null ? Long.parseLong(dur)  / 1000.0 : 0);
                info.putInt("width",      w    != null ? Integer.parseInt(w)   : 0);
                info.putInt("height",     h    != null ? Integer.parseInt(h)   : 0);
                info.putInt("rotation",   rot  != null ? Integer.parseInt(rot) : 0);
                info.putString("path", cleanPath);

                promise.resolve(info);
            } catch (Exception e) {
                Log.e(TAG, "getVideoInfo failed", e);
                promise.reject("E_VIDEO_INFO", e.getMessage());
            } finally {
                if (retriever != null) try { retriever.release(); } catch (Exception ignored) {}
            }
        });
    }

    @ReactMethod
    public void extractKeyFrames(String videoPath, String outputDir, int frameCount, Promise promise) {
        executor.execute(() -> {
            MediaMetadataRetriever retriever = null;
            try {
                String cleanPath = cleanPath(videoPath);
                retriever = new MediaMetadataRetriever();
                retriever.setDataSource(cleanPath);

                String durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                long duration = durStr != null ? Long.parseLong(durStr) : 0;

                File outDir = new File(cleanPath(outputDir));
                if (!outDir.exists()) outDir.mkdirs();

                WritableArray frames = Arguments.createArray();

                for (int i = 0; i < frameCount; i++) {
                    long timeUs;
                    if (frameCount == 1) {
                        timeUs = duration / 2 * 1000;
                    } else {
                        timeUs = (duration * 1000 * i) / (frameCount - 1);
                    }

                    Bitmap frame = null;
                    try {
                        frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    } catch (Exception ignored) {}

                    if (frame != null) {
                        String fileName = String.format(Locale.US, "frame_%03d.png", i);
                        String outPath = outDir.getAbsolutePath() + File.separator + fileName;
                        FileOutputStream fos = new FileOutputStream(outPath);
                        frame.compress(Bitmap.CompressFormat.PNG, 95, fos);
                        fos.close();
                        frame.recycle();

                        WritableMap info = Arguments.createMap();
                        info.putString("path", outPath);
                        info.putDouble("timestamp", timeUs / 1_000_000.0);
                        info.putInt("index", i);
                        frames.pushMap(info);
                    }
                }

                promise.resolve(frames);
            } catch (Exception e) {
                Log.e(TAG, "extractKeyFrames failed", e);
                promise.reject("E_EXTRACT_FRAMES", e.getMessage());
            } finally {
                if (retriever != null) try { retriever.release(); } catch (Exception ignored) {}
            }
        });
    }

    @ReactMethod
    public void saveFrame(String base64Data, String outputPath, Promise promise) {
        executor.execute(() -> {
            try {
                byte[] data = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT);
                Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
                File outFile = new File(cleanPath(outputPath));
                outFile.getParentFile().mkdirs();
                FileOutputStream fos = new FileOutputStream(outFile);
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos);
                fos.close();
                bitmap.recycle();
                promise.resolve(outFile.getAbsolutePath());
            } catch (Exception e) {
                Log.e(TAG, "saveFrame failed", e);
                promise.reject("E_SAVE_FRAME", e.getMessage());
            }
        });
    }

    @ReactMethod
    public void combineFramesToVideo(String framesDir, String outputPath, double fps,
                                      int width, int height, Promise promise) {
        executor.execute(() -> doCombineFrames(framesDir, outputPath, fps, width, height, promise));
    }

    // ==================== 核心合并逻辑 ====================

    private void doCombineFrames(String framesDir, String outputPath, double fps,
                                  int targetWidth, int targetHeight, Promise promise) {
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
        EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
        EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
        Surface encoderSurface = null;

        try {
            File dir = new File(cleanPath(framesDir));
            File[] files = dir.listFiles((d, name) ->
                name.matches("frame_\\d+\\.png") || name.matches("repaired_frame_\\d+\\.png"));
            if (files == null || files.length == 0) {
                promise.reject("E_NO_FRAMES", "No frame files found");
                return;
            }
            java.util.Arrays.sort(files, (a, b) -> {
                int na = Integer.parseInt(a.getName().replaceAll("\\D", ""));
                int nb = Integer.parseInt(b.getName().replaceAll("\\D", ""));
                return Integer.compare(na, nb);
            });

            // 读取第一帧确定分辨率
            Bitmap firstBmp = BitmapFactory.decodeFile(files[0].getAbsolutePath());
            int vidW = (targetWidth  > 0) ? targetWidth  : firstBmp.getWidth();
            int vidH = (targetHeight > 0) ? targetHeight : firstBmp.getHeight();
            vidW = (vidW + 1) & ~1;  // 偶数对齐
            vidH = (vidH + 1) & ~1;
            firstBmp.recycle();

            File outFile = new File(cleanPath(outputPath));
            outFile.getParentFile().mkdirs();
            if (outFile.exists()) outFile.delete();

            // 创建 H.264 编码器
            MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, vidW, vidH);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, (int) fps);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoderSurface = encoder.createInputSurface();
            encoder.start();

            // 设置 EGL 环境
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                throw new RuntimeException("eglGetDisplay failed");
            }
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) {
                throw new RuntimeException("eglInitialize failed");
            }

            EGLConfig[] configs = new EGLConfig[1];
            int[] nConfigs = new int[1];
            int[] attribs = {
                EGL14.EGL_RED_SIZE,   8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE,  8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            };
            if (!EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, nConfigs, 0)) {
                throw new RuntimeException("eglChooseConfig failed");
            }
            EGLConfig eglConfig = configs[0];

            int[] ctxAttribs = { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE };
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                throw new RuntimeException("eglCreateContext failed");
            }

            int[] surfAttribs = { EGL14.EGL_NONE };
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, encoderSurface, surfAttribs, 0);
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                throw new RuntimeException("eglCreateWindowSurface failed: " + Log.getStackTraceString(new Exception()));
            }

            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                throw new RuntimeException("eglMakeCurrent failed");
            }

            // 初始化 GL 渲染程序
            initGL(vidW, vidH);

            // 创建 MediaMuxer
            muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int trackIndex = -1;
            boolean muxerStarted = false;
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            long frameIntervalUs = (long) (1_000_000L / fps);

            // 渲染第一帧，触发编码器格式变化
            Bitmap warmupBmp = BitmapFactory.decodeFile(files[0].getAbsolutePath());
            Bitmap warmupScaled = Bitmap.createScaledBitmap(warmupBmp, vidW, vidH, true);
            warmupBmp.recycle();
            renderBitmapToSurface(warmupScaled, vidW, vidH);
            warmupScaled.recycle();
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, 0);
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);

            drainEncoder(encoder, bufferInfo, trackIndex, false);

            if (!muxerStarted) {
                int idx = encoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat newFmt = encoder.getOutputFormat();
                    trackIndex = muxer.addTrack(newFmt);
                    muxer.start();
                    muxerStarted = true;
                }
            }
            drainEncoder(encoder, bufferInfo, trackIndex, muxerStarted);

            // 渲染所有帧
            for (int i = 1; i < files.length; i++) {
                Bitmap raw = BitmapFactory.decodeFile(files[i].getAbsolutePath());
                Bitmap scaled = Bitmap.createScaledBitmap(raw, vidW, vidH, true);
                raw.recycle();

                renderBitmapToSurface(scaled, vidW, vidH);
                scaled.recycle();
                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, i * frameIntervalUs);
                EGL14.eglSwapBuffers(eglDisplay, eglSurface);

                drainEncoder(encoder, bufferInfo, trackIndex, muxerStarted);
            }

            // EOS
            encoder.signalEndOfInputStream();
            drainEncoder(encoder, bufferInfo, trackIndex, muxerStarted);

            // 清理 GL 资源
            if (glProgram != 0) {
                GLES20.glDeleteProgram(glProgram);
                glProgram = 0;
            }
            if (glTextureId != -1) {
                GLES20.glDeleteTextures(1, new int[]{glTextureId}, 0);
                glTextureId = -1;
            }

            WritableMap result = Arguments.createMap();
            result.putString("path", outFile.getAbsolutePath());
            result.putInt("frameCount", files.length);
            result.putDouble("fps", fps);
            result.putInt("width", vidW);
            result.putInt("height", vidH);
            promise.resolve(result);

        } catch (Exception e) {
            Log.e(TAG, "combineFramesToVideo failed", e);
            promise.reject("E_COMBINE_FRAMES", e.getMessage());
        } finally {
            // 清理 EGL
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
                if (eglContext != EGL14.EGL_NO_CONTEXT)  EGL14.eglDestroyContext(eglDisplay, eglContext);
                EGL14.eglTerminate(eglDisplay);
            }
            if (encoderSurface != null) encoderSurface.release();
            try { if (encoder != null) { encoder.stop(); encoder.release(); } } catch (Exception ignored) {}
            try { if (muxer != null) { muxer.stop(); muxer.release(); } } catch (Exception ignored) {}
        }
    }

    // ==================== OpenGL 渲染 ====================

    private static final String VERTEX_SHADER =
        "attribute vec4 aPosition;\n" +
        "attribute vec2 aTexCoord;\n" +
        "varying vec2 vTexCoord;\n" +
        "void main() {\n" +
        "  gl_Position = aPosition;\n" +
        "  vTexCoord = aTexCoord;\n" +
        "}\n";

    private static final String FRAGMENT_SHADER =
        "#extension GL_OES_EGL_image_external : require\n" +
        "precision mediump float;\n" +
        "uniform sampler2D uTexture;\n" +
        "varying vec2 vTexCoord;\n" +
        "void main() {\n" +
        "  gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
        "}\n";

    private void initGL(int width, int height) {
        // 编译着色器
        int vert = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int frag = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);

        glProgram = GLES20.glCreateProgram();
        GLES20.glAttachShader(glProgram, vert);
        GLES20.glAttachShader(glProgram, frag);
        GLES20.glLinkProgram(glProgram);

        int[] linkStatus = new int[1];
        GLES20.glGetProgramiv(glProgram, GLES20.GL_LINK_STATUS, linkStatus, 0);
        if (linkStatus[0] == 0) {
            String err = GLES20.glGetProgramInfoLog(glProgram);
            GLES20.glDeleteProgram(glProgram);
            throw new RuntimeException("GL link failed: " + err);
        }

        GLES20.glUseProgram(glProgram);

        // 全屏四边形顶点
        float[] quadVerts = {
            -1f, -1f,   0f, 1f,
             1f, -1f,   1f, 1f,
            -1f,  1f,   0f, 0f,
             1f,  1f,   1f, 0f,
        };
        quadBuffer = ByteBuffer.allocateDirect(quadVerts.length * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
            .put(quadVerts);
        quadBuffer.rewind();

        int posLoc = GLES20.glGetAttribLocation(glProgram, "aPosition");
        int texLoc = GLES20.glGetAttribLocation(glProgram, "aTexCoord");

        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer);
        GLES20.glEnableVertexAttribArray(texLoc);
        quadBuffer.position(2);
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer);
        quadBuffer.position(0);

        // 创建 GL 纹理
        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        glTextureId = textures[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        GLES20.glViewport(0, 0, width, height);
    }

    private int compileShader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] compiled = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] == 0) {
            String err = GLES20.glGetShaderInfoLog(shader);
            GLES20.glDeleteShader(shader);
            throw new RuntimeException("Shader compile failed: " + err);
        }
        return shader;
    }

    private void renderBitmapToSurface(Bitmap bitmap, int width, int height) {
        // 将 Bitmap 上传到 GL 2D 纹理
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId);

        // 提取像素并转换 ARGB → RGBA
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);

        byte[] rgba = new byte[pixels.length * 4];
        for (int i = 0; i < pixels.length; i++) {
            int px = pixels[i];
            rgba[i * 4 + 0] = (byte) ((px >> 16) & 0xFF); // R
            rgba[i * 4 + 1] = (byte) ((px >>  8) & 0xFF); // G
            rgba[i * 4 + 2] = (byte) ( px        & 0xFF); // B
            rgba[i * 4 + 3] = (byte) ((px >> 24) & 0xFF); // A
        }

        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
            w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(rgba));

        // 绘制全屏四边形
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    // ==================== 编码器 Drain ====================

    private void drainEncoder(MediaCodec encoder, MediaCodec.BufferInfo info, int trackIndex, boolean muxerStarted) {
        if (!muxerStarted) return;
        ByteBuffer[] outputBuffers = encoder.getOutputBuffers();
        while (true) {
            int idx = encoder.dequeueOutputBuffer(info, TIMEOUT_US);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break;
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                // already handled externally
            } else if (idx >= 0) {
                ByteBuffer encodedData = outputBuffers[idx];
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    info.size = 0;
                }
                if (info.size != 0) {
                    encodedData.position(info.offset);
                    encodedData.limit(info.offset + info.size);
                    // muxer is started externally when INFO_OUTPUT_FORMAT_CHANGED is received
                }
                encoder.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        }
    }

    private String cleanPath(String path) {
        if (path == null) return "";
        if (path.startsWith("file://")) return path.substring(7);
        return path;
    }
}
