/**
 * WatermarkDetectorModule.java
 * Android 原生水印检测模块
 *
 * 功能：
 * 1. 加载 YOLOv8n ONNX 模型 (TensorFlow Lite 格式)
 * 2. 在图像上运行水印检测
 * 3. 返回检测框 [x1, y1, x2, y2, confidence, class]
 *
 * 部署路径: android/app/src/main/java/com/aisinghelper/watermark/
 */

package com.aisinghelper.watermark;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RectF;
import android.util.Log;

import androidx.annotation.NonNull;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.module.annotations.ReactModule;

import org.tensorflow.lite.Interpreter;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

@ReactModule(name = WatermarkDetectorModule.NAME)
public class WatermarkDetectorModule extends ReactContextBaseJavaModule {
    public static final String NAME = "WMDetectorModule";
    private static final String TAG = "Watermark";
    private static final String MODEL_FILE = "yolov8n_float16.tflite";
    private static final int INPUT_SIZE = 640;
    private static final float CONF_THRESHOLD = 0.5f;
    private static final float IOU_THRESHOLD = 0.45f;
    private static final int NUM_THREADS = 4;

    private static final String[] CLASS_NAMES = {
        "text_watermark", "logo_watermark", "region_watermark",
        "moving_watermark", "semi_transparent"
    };

    private Interpreter tflite;
    private boolean modelLoaded = false;
    private final ReactApplicationContext reactContext;

    public WatermarkDetectorModule(ReactApplicationContext context) {
        super(context);
        this.reactContext = context;
    }

    @Override
    @NonNull
    public String getName() { return NAME; }

    @ReactMethod
    public void isModelAvailable(Promise promise) {
        try {
            if (modelLoaded && tflite != null) { promise.resolve(true); return; }
            File mf = getModelFile();
            if (mf.exists()) { loadModel(mf); promise.resolve(true); return; }
            if (isAssetAvailable(MODEL_FILE)) { loadModelFromAssets(); promise.resolve(true); return; }
            promise.resolve(false);
        } catch (Exception e) {
            Log.e(TAG, "isModelAvailable failed", e);
            promise.resolve(false);
        }
    }

    @ReactMethod
    public void detectWatermarks(String imagePath, Promise promise) {
        new Thread(() -> {
            try {
                if (!modelLoaded) { promise.reject("E_MODEL_NOT_LOADED", "Model not loaded"); return; }
                Bitmap bitmap = loadBitmap(imagePath);
                if (bitmap == null) { promise.reject("E_LOAD_IMAGE_FAILED", "Cannot load: " + imagePath); return; }
                ByteBuffer input = preprocessImage(bitmap);
                float[][] output = runInference(input);
                List<Map.Entry<RectF, float[]>> detections = postProcess(output, bitmap.getWidth(), bitmap.getHeight());
                WritableArray result = Arguments.createArray();
                for (Map.Entry<RectF, float[]> det : detections) {
                    WritableMap box = Arguments.createMap();
                    RectF r = det.getKey();
                    float[] conf = det.getValue();
                    box.putDouble("x", r.left / bitmap.getWidth());
                    box.putDouble("y", r.top / bitmap.getHeight());
                    box.putDouble("w", r.width() / bitmap.getWidth());
                    box.putDouble("h", r.height() / bitmap.getHeight());
                    box.putDouble("confidence", conf[0]);
                    box.putString("label", CLASS_NAMES[(int) conf[1]]);
                    box.putInt("classId", (int) conf[1]);
                    result.pushMap(box);
                }
                bitmap.recycle();
                promise.resolve(result);
            } catch (Exception e) {
                Log.e(TAG, "detect failed", e);
                promise.reject("E_DETECTION_FAILED", e.getMessage());
            }
        }).start();
    }

    @ReactMethod
    public void getModelInfo(Promise promise) {
        WritableMap info = Arguments.createMap();
        info.putBoolean("available", modelLoaded);
        info.putString("model", MODEL_FILE);
        info.putInt("inputSize", INPUT_SIZE);
        info.putString("framework", "tflite");
        promise.resolve(info);
    }

    private File getModelFile() { return new File(reactContext.getFilesDir(), MODEL_FILE); }

    private boolean isAssetAvailable(String name) {
        try { reactContext.getAssets().open(name).close(); return true; } catch (IOException e) { return false; } }

    private void loadModel(File f) throws IOException {
        Interpreter.Options opts = new Interpreter.Options();
        opts.setNumThreads(NUM_THREADS);
        tflite = new Interpreter(f, opts);
        modelLoaded = true;
    }

    private void loadModelFromAssets() throws IOException {
        InputStream is = reactContext.getAssets().open(MODEL_FILE);
        File tmp = new File(reactContext.getCacheDir(), MODEL_FILE);
        java.nio.file.Files.copy(is, tmp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        is.close();
        loadModel(tmp);
    }

    private Bitmap loadBitmap(String path) {
        try {
            if (path.startsWith("file://")) path = path.substring(7);
            File f = new File(path);
            if (f.exists()) return BitmapFactory.decodeFile(path);
            return BitmapFactory.decodeStream(reactContext.getContentResolver().openInputStream(android.net.Uri.parse(path)));
        } catch (Exception e) { Log.e(TAG, "loadBitmap failed: " + path, e); return null; }
    }

    private ByteBuffer preprocessImage(Bitmap bitmap) {
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true);
        ByteBuffer buf = ByteBuffer.allocateDirect(1 * 3 * INPUT_SIZE * INPUT_SIZE * 4);
        buf.order(ByteOrder.nativeOrder());
        int[] pixels = new int[INPUT_SIZE * INPUT_SIZE];
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE);
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < INPUT_SIZE * INPUT_SIZE; i++) {
                int px = pixels[i];
                float v = ((c == 0 ? (px >> 16) : c == 1 ? (px >> 8) : px) & 0xFF) / 255.0f;
                buf.putFloat(v * 2.0f - 1.0f);
            }
        }
        scaled.recycle();
        buf.rewind();
        return buf;
    }

    private float[][] runInference(ByteBuffer input) {
        int numClasses = CLASS_NAMES.length;
        int stride = numClasses + 4;
        float[][] output = new float[1][8400 * stride];
        java.util.Map<Integer, Object> outputs = new java.util.HashMap<>();
        outputs.put(0, output);
        tflite.runForMultipleInputsOutputs(new Object[]{input}, outputs);
        return output;
    }

    private List<Map.Entry<RectF, float[]>> postProcess(float[][] output, int imgW, int imgH) {
        List<Map.Entry<RectF, float[]>> all = new ArrayList<>();
        int numClasses = CLASS_NAMES.length;
        int stride = numClasses + 4;
        for (int i = 0; i < 8400; i++) {
            float maxConf = 0; int maxClass = 0;
            for (int c = 0; c < numClasses; c++) {
                float conf = output[0][i * stride + 4 + c];
                if (conf > maxConf) { maxConf = conf; maxClass = c; }
            }
            if (maxConf < CONF_THRESHOLD) continue;
            float cx = output[0][i * stride];
            float cy = output[0][i * stride + 1];
            float w = output[0][i * stride + 2];
            float h = output[0][i * stride + 3];
            float x1 = Math.max(0, Math.min(cx - w / 2, INPUT_SIZE - 1));
            float y1 = Math.max(0, Math.min(cy - h / 2, INPUT_SIZE - 1));
            float x2 = Math.max(0, Math.min(cx + w / 2, INPUT_SIZE - 1));
            float y2 = Math.max(0, Math.min(cy + h / 2, INPUT_SIZE - 1));
            RectF box = new RectF(x1 / INPUT_SIZE, y1 / INPUT_SIZE, x2 / INPUT_SIZE, y2 / INPUT_SIZE);
            all.add(new AbstractMap.SimpleEntry<>(box, new float[]{maxConf, maxClass}));
        }
        return applyNMS(all);
    }

    private List<Map.Entry<RectF, float[]>> applyNMS(List<Map.Entry<RectF, float[]>> boxes) {
        boxes.sort((a, b) -> Float.compare(b.getValue()[0], a.getValue()[0]));
        boolean[] sup = new boolean[boxes.size()];
        List<Map.Entry<RectF, float[]>> result = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) {
            if (sup[i]) continue;
            Map.Entry<RectF, float[]> cur = boxes.get(i);
            result.add(cur);
            for (int j = i + 1; j < boxes.size(); j++) {
                if (sup[j] || boxes.get(j).getValue()[1] != cur.getValue()[1]) continue;
                float ix1 = Math.max(cur.getKey().left, boxes.get(j).getKey().left);
                float iy1 = Math.max(cur.getKey().top, boxes.get(j).getKey().top);
                float ix2 = Math.min(cur.getKey().right, boxes.get(j).getKey().right);
                float iy2 = Math.min(cur.getKey().bottom, boxes.get(j).getKey().bottom);
                if (ix2 <= ix1 || iy2 <= iy1) continue;
                float inter = (ix2 - ix1) * (iy2 - iy1);
                float a1 = cur.getKey().width() * cur.getKey().height();
                float a2 = boxes.get(j).getKey().width() * boxes.get(j).getKey().height();
                if (inter / (a1 + a2 - inter) > IOU_THRESHOLD) sup[j] = true;
            }
        }
        return result;
    }
}
