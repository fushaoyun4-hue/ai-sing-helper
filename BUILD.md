# 🤖 AI去水印 - 本地构建指南

> 本文档包含将 React Native App 构建为独立 APK 的完整步骤。
> APK 可在无网络环境下离线运行。

---

## 📦 方案A: EAS Build (推荐，无需本地 Android SDK)

### 前置条件
1. Expo 账号: https://expo.dev
2. Node.js 18+

### 步骤

```bash
cd D:\ai_sing_new\code

# 1. 安装 EAS CLI
npm install -g eas-cli

# 2. 登录 Expo 账号
npx eas login

# 3. 配置 EAS Build (首次需要)
# 编辑 eas.json 配置项目信息

# 4. 构建 Android APK
npx eas build --platform android --profile preview

# 5. 下载 APK
# 构建完成后，在 Expo 控制台下载 APK
```

---

## 📦 方案B: 本地构建 (需要 Android SDK)

### 前置条件
- OpenJDK 17
- Android SDK (commandlinetools, platform-tools, android-34, build-tools)
- Node.js 18+

### 环境变量配置

创建 `android/local.properties`:
```
sdk.dir=D:\\your\\path\\to\\android-sdk
```

### 步骤

```bash
cd D:\ai_sing_new\code

# 1. 安装依赖
npm install

# 2. 生成 Android 原生项目
npx expo prebuild --platform android

# 3. 将 TFLite 模型复制到 assets
# 模型文件: yolov8n_float16.tflite
# 放置到: android/app/src/main/assets/

# 4. 编译 debug APK
cd android
./gradlew assembleDebug

# 5. 输出 APK
# android/app/build/outputs/apk/debug/app-debug.apk
```

---

## 📦 方案C: 腾讯云/国内镜像构建

如果网络受限，使用国内 CI/CD 服务：

1. **上传到 GitHub** → 使用 GitHub Actions + CCache
2. **阿里云效** → https://devops.aliyun.com
3. **华为云 DevCloud** → https://www.huaweicloud.com/devcloud

---

## 🤖 AI 模型说明

### 模型文件
| 模型 | 文件 | 用途 | 大小 |
|------|------|------|------|
| YOLOv8n | yolov8n_float16.tflite | 水印检测 | ~6MB |
| LaMa | lama_mobilenetv3.tflite | 图像修复 | ~12MB |

### 下载地址
```
YOLOv8n TFLite:
https://storage.googleapis.com/mediapipe-models/object_detector/yolo_v8/yolov8n_fp16.tflite

LaMa TFLite:
https://github.com/ViatorV/high-performance-lama/releases
```

### 模型转换 (如需自定义)
```bash
# ONNX → TFLite
python3 convert_yolov8.py --input yolov8n.onnx --output yolov8n_float16.tflite

# PyTorch → ONNX → TFLite
python3 -c "
import torch, onnx, onnx_tf
model = torch.hub.load('ultralytics/yolov8', 'yolov8n')
torch.onnx.export(model, torch.randn(1,3,640,640), 'yolov8n.onnx')
"
```

---

## ⚠️ 已知问题

### 1. cmdlinetools 华为云版本损坏
**现象**: `sdkmanager.bat` 报错 `ClassNotFoundException: SdkManagerCli`

**解决**: 下载官方完整版 cmdlinetools:
```
# 需要代理或镜像访问 dl.google.com
wget https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip
```

### 2. PowerShell 双引号字符串 %变量%
**现象**: `cmd /c "set JAVA_HOME=..." && echo %JAVA_HOME%"` 中变量展开失败

**解决**: 使用 `.cmd` 脚本文件而非 PowerShell 变量传递

### 3. 中文路径 JAVA_HOME
**现象**: `JAVA_HOME` 包含中文字符时 `sdkmanager.bat` 报错

**解决**: 使用 ASCII 短路径或迁移到 `D:\androiddev\`

---

## 📁 目录结构

```
D:\ai_sing_new\code\
├── App.js                          # 主应用入口
├── src/
│   ├── wmDetector.js                # 水印检测 (JS API)
│   ├── WMDetectorNative.js         # 原生模块 JS 包装
│   ├── videoProcessor.js           # FFmpeg 视频处理
│   └── watermarkRemover.js         # 主流水线
├── native/
│   └── android/
│       └── app/src/main/
│           ├── java/com/aisinghelper/watermark/
│           │   ├── WatermarkDetectorModule.java  # TFLite 推理模块
│           │   └── WatermarkPackage.java           # RN 包注册
│           └── assets/
│               └── yolov8n_float16.tflite         # 模型文件 (需手动下载)
├── package.json
├── app.json
├── eas.json
└── BUILD.md
```
