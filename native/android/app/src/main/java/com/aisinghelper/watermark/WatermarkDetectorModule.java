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
import android.graphics.Color;
import android.graphics.RectF;
import android.util.Log;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.ReadableArray;
import com.facebook.react.bridge.ReadableMap;
import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.module.annotations.ReactModule;

import org.tensorflow.lite.Interpreter;
import org.tensorflow.liteInterpreter from tflite;

import java.io.File;
import java.io.FileInputStream;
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
import java.util.stream.Collectors;

@ReactModule(name = WatermarkDetectorModule.NAME)
public class WatermarkDetectorModule extends ReactContextBaseJavaModule {
    public static final String NAME = "WMDetectorModule";
    private static final String TAG = "WatermarkDetector";

    // 模型配置
    private static final String MODEL_FILE = "yolov8n_float16.tflite";
    private static final int INPUT_SIZE = 640;        // YOLOv8n 输入尺寸
    private static final float CONF_THRESHOLD = 0.5f;  // 置信度阈值
    private static final float IOU_THRESHOLD = 0.45f;  // NMS IOU 阈值
    private static final int NUM_THREADS = 4;          // CPU 线程数

    // 水印类别
    private static final String[] CLASS_NAMES = {
        "text_watermark",    // 0: 文字水印
        "logo_watermark",    // 1: LOGO水印
        "region_watermark",  // 2: 区域水印
        "moving_watermark",  // 3: 移动水印
        "semi_transparent"   // 4: 半透明水印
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
    public String getName() {
        return NAME;
    }

    // ==============================================================
    // React Native 方法
    // ==============================================================

    @ReactMethod
    public void isModelAvailable(Promise promise) {
        try {
            if (modelLoaded && tflite != null) {
                promise.resolve(true);
                return;
            }

            // 尝试从 assets 加载
            File modelFile = getModelFile();
            if (modelFile.exists()) {
                loadModel(modelFile);
                promise.resolve(true);
            } else {
                // 检查 assets
                if (isAssetAvailable(MODEL_FILE)) {
                    loadModelFromAssets();
                    promise.resolve(true);
                } else {
                    promise.resolve(false);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "isModelAvailable failed", e);
            promise.resolve(false);
        }
    }

    @ReactMethod
    public void detectWatermarks(String imagePath, Promise promise) {
        new Thread(() -> {
            try {
                if (!modelLoaded) {
                    promise.reject("E_MODEL_NOT_LOADED", "模型未加载");
                    return;
                }

                // 加载图片
                Bitmap bitmap = loadBitmap(imagePath);
                if (bitmap == null) {
                    promise.reject("E_LOAD_IMAGE_FAILED", "无法加载图片: " + imagePath);
                    return;
                }

                // 预处理
                ByteBuffer inputBuffer = preprocessImage(bitmap);

                // 推理
                float[][] output = runInference(inputBuffer);

                // 后处理: NMS
                List<Map.Entry<RectF, float[]>> detections = postProcess(
                    output, bitmap.getWidth(), bitmap.getHeight()
                );

                // 转换为 RN 格式
                WritableArray result = Arguments.createArray();
                for (Map.Entry<RectF, float[]> det : detections) {
                    WritableMap box = Arguments.createMap();
                    RectF rect = det.getKey();
                    float[] conf = det.getValue();

                    // 转为相对坐标 (0-1)
                    box.putDouble("x", rect.left / bitmap.getWidth());
                    box.putDouble("y", rect.top / bitmap.getHeight());
                    box.putDouble("w", rect.width() / bitmap.getWidth());
                    box.putDouble("h", rect.height() / bitmap.getHeight());
                    box.putDouble("confidence", conf[0]);
                    box.putString("label", CLASS_NAMES[(int) conf[1]]);
                    box.putInt("classId", (int) conf[1]);

                    result.pushMap(box);
                }

                bitmap.recycle();
                promise.resolve(result);

            } catch (Exception e) {
                Log.e(TAG, "detectWatermarks failed", e);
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
        info.putString("version", "1.0.0");
        promise.resolve(info);
    }

    // ==============================================================
    // 模型加载
    // ==============================================================

    private File getModelFile() {
        File dir = reactContext.getFilesDir();
        return new File(dir, MODEL_FILE);
    }

    private boolean isAssetAvailable(String filename) {
        try {
            InputStream is = reactContext.getAssets().open(filename);
            is.close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void loadModel(File modelFile) throws IOException {
        Log.i(TAG, "从文件加载模型: " + modelFile.getAbsolutePath());
        Interpreter.Options options = new Interpreter.Options();
        options.setNumThreads(NUM_THREADS);
        options.setAllowFp16PrecisionForFp32(true);  // ARM CPU 优化
        tflite = new Interpreter(modelFile, options);
        modelLoaded = true;
    }

    private void loadModelFromAssets() throws IOException {
        Log.i(TAG, "从 Assets 加载模型: " + MODEL_FILE);
        MappedByteBuffer buffer = loadModelFromAssets2();
        Interpreter.Options options = new Interpreter.Options();
        options.setNumThreads(NUM_THREADS);
        options.setAllowFp16PrecisionForFp32(true);
        tflite = new Interpreter(buffer, options);
        modelLoaded = true;
    }

    private MappedByteBuffer loadModelFromAssets2() throws IOException {
        return reactContext.getAssets().openFd(MODEL_FILE).createInputStream()
            .getChannel().map(FileChannel.MapMode.READ_ONLY, 0,
                reactContext.getAssets().openFd(MODEL_FILE).getLength());
    }

    // ==============================================================
    // 图像处理
    // ==============================================================

    private Bitmap loadBitmap(String path) {
        // 支持 file:// 和 content:// URI
        try {
            if (path.startsWith("file://")) {
                path = path.substring(7);
            }
            File file = new File(path);
            if (file.exists()) {
                return BitmapFactory.decodeFile(path);
            }
            // content:// URI
            return BitmapFactory.decodeStream(
                reactContext.getContentResolver().openInputStream(
                    android.net.Uri.parse(path)
                )
            );
        } catch (Exception e) {
            Log.e(TAG, "loadBitmap failed: " + path, e);
            return null;
        }
    }

    /**
     * 图像预处理: Bitmap → ByteBuffer (NCHW, RGB, float32)
     * YOLOv8 预处理: 归一化到 [0, 1]，然后减 mean=0.5，div=0.5
     * 即: (pixel / 255.0 - 0.5) / 0.5 = pixel * 2 / 255 - 1
     */
    private ByteBuffer preprocessImage(Bitmap bitmap) {
        // 缩放到 INPUT_SIZE x INPUT_SIZE
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true);

        ByteBuffer buffer = ByteBuffer.allocateDirect(
            1 * 3 * INPUT_SIZE * INPUT_SIZE * 4  // float32 = 4 bytes
        );
        buffer.order(ByteOrder.nativeOrder());

        int[] pixels = new int[INPUT_SIZE * INPUT_SIZE];
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE);

        // YOLOv8: NCHW format, RGB 顺序
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < INPUT_SIZE * INPUT_SIZE; i++) {
                int pixel = pixels[i];
                float r = ((pixel >> 16) & 0xFF) / 255.0f;
                float g = ((pixel >> 8) & 0xFF) / 255.0f;
                float b = (pixel & 0xFF) / 255.0f;

                float normalized;
                if (c == 0) normalized = r;
                else if (c == 1) normalized = g;
                else normalized = b;

                // YOLOv8 标准化: [-1, 1]
                normalized = normalized * 2.0f - 1.0f;
                buffer.putFloat(normalized);
            }
        }

        scaled.recycle();
        buffer.rewind();
        return buffer;
    }

    // ==============================================================
    // YOLOv8 推理
    // ==============================================================

    /**
     * 运行 TFLite 推理
     * YOLOv8 输出: [1, 84, 8400] (COCO: 84 = 4(box) + 80(class))
     * 自定义水印: 84 = 4(box) + 5(class)
     */
    private float[][] runInference(ByteBuffer inputBuffer) {
        // 输出张量形状: [1, num_predictions, num_classes + 4]
        // 8400 = 80*80 + 40*40 + 20*20 (三种特征图的总 anchor 数)
        int numPredictions = 8400;
        int numClasses = CLASS_NAMES.length;
        int stride = numClasses + 4;  // 84 = 5 + 4

        float[][] output = new float[1][numPredictions * stride];

        Object[] inputs = { inputBuffer };
        Map<Integer, Object> outputs = new java.util.HashMap<>();
        outputs.put(0, output);

        tflite.runForMultipleInputsOutputs(inputs, outputs);

        return output;
    }

    // ==============================================================
    // 后处理: NMS (非极大值抑制)
    // ==============================================================

    private List<Map.Entry<RectF, float[]>> postProcess(
        float[][] output, int imgW, int imgH
    ) {
        List<Map.Entry<RectF, float[]>> allBoxes = new ArrayList<>();
        int numClasses = CLASS_NAMES.length;
        int stride = numClasses + 4;

        // 遍历所有预测
        for (int i = 0; i < 8400; i++) {
            float[] pred = output[0];

            // 找最大置信度类别
            float maxConf = 0;
            int maxClass = 0;
            for (int c = 0; c < numClasses; c++) {
                float conf = pred[i * stride + 4 + c];
                if (conf > maxConf) {
                    maxConf = conf;
                    maxClass = c;
                }
            }

            if (maxConf < CONF_THRESHOLD) continue;

            // 解析 box: cx, cy, w, h
            float cx = pred[i * stride + 0];
            float cy = pred[i * stride + 1];
            float w = pred[i * stride + 2];
            float h = pred[i * stride + 3];

            // 转为 x1, y1, x2, y2
            float x1 = cx - w / 2;
            float y1 = cy - h / 2;
            float x2 = cx + w / 2;
            float y2 = cy + h / 2;

            // 限制在图像范围内
            x1 = Math.max(0, Math.min(x1, INPUT_SIZE - 1));
            y1 = Math.max(0, Math.min(y1, INPUT_SIZE - 1));
            x2 = Math.max(0, Math.min(x2, INPUT_SIZE - 1));
            y2 = Math.max(0, Math.min(y2, INPUT_SIZE - 1));

            // 转换为原图坐标 (相对)
            RectF box = new RectF(
                x1 / INPUT_SIZE,
                y1 / INPUT_SIZE,
                x2 / INPUT_SIZE,
                y2 / INPUT_SIZE
            );

            allBoxes.add(new AbstractMap.SimpleEntry<>(
                box, new float[] { maxConf, maxClass }
            ));
        }

        // NMS: 按类别分别做
        return applyNMS(allBoxes);
    }

    /**
     * 非极大值抑制
     */
    private List<Map.Entry<RectF, float[]>> applyNMS(
        List<Map.Entry<RectF, float[]>> boxes
    ) {
        // 按置信度排序
        boxes.sort((a, b) -> Float.compare(b.getValue()[0], a.getValue()[0]));

        boolean[] suppressed = new boolean[boxes.size()];
        List<Map.Entry<RectF, float[]>> result = new ArrayList<>();

        for (int i = 0; i < boxes.size(); i++) {
            if (suppressed[i]) continue;

            Map.Entry<RectF, float[]> current = boxes.get(i);
            result.add(current);

            for (int j = i + 1; j < boxes.size(); j++) {
                if (suppressed[j]) continue;

                // 同一类别才做 NMS
                if (boxes.get(j).getValue()[1] != current.getValue()[1]) continue;

                // 计算 IOU
                float iou = computeIOU(current.getKey(), boxes.get(j).getKey());
                if (iou > IOU_THRESHOLD) {
                    suppressed[j] = true;
                }
            }
        }

        return result;
    }

    /**
     * 计算两个框的 IOU (交并比)
     */
    private float computeIOU(RectF a, RectF b) {
        float x1 = Math.max(a.left, b.left);
        float y1 = Math.max(a.top, b.top);
        float x2 = Math.min(a.right, b.right);
        float y2 = Math.min(a.bottom, b.bottom);

        if (x2 <= x1 || y2 <= y1) return 0;

        float intersection = (x2 - x1) * (y2 - y1);
        float union = a.width() * a.height() + b.width() * b.height() - intersection;

        return union > 0 ? intersection / union : 0;
    }
}
