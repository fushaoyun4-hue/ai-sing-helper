/**
 * AI唱歌助手 - 短视频去水印 App
 * 主入口 App.js
 */
import React, { useState, useCallback } from 'react';
import {
  StyleSheet,
  View,
  Text,
  TouchableOpacity,
  Image,
  ActivityIndicator,
  Alert,
  Platform,
  PermissionsAndroid,
} from 'react-native';
import { StatusBar } from 'expo-status-bar';
import { Video } from 'expo-av';
import * as FileSystem from 'expo-file-system';
import * as Sharing from 'expo-sharing';
import * as DocumentPicker from 'expo-document-picker';
import { WatermarkRemover } from './src/watermarkRemover';
import { VideoProcessor } from './src/videoProcessor';
import { WMDetector } from './src/wmDetector';

// ==================== 颜色主题 ====================
const COLORS = {
  primary: '#6366F1',    // 靛蓝
  primaryDark: '#4F46E5',
  success: '#10B981',
  warning: '#F59E0B',
  danger: '#EF4444',
  bg: '#0F172A',         // 深蓝黑
  surface: '#1E293B',    // 卡片背景
  surfaceLight: '#334155',
  text: '#F8FAFC',
  textDim: '#94A3B8',
  border: '#475569',
};

// ==================== 工具函数 ====================
function formatDuration(ms) {
  const seconds = Math.floor(ms / 1000);
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return `${m}:${String(s).padStart(2, '0')}`;
}

function formatFileSize(bytes) {
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)}KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)}MB`;
  return `${(bytes / 1024 / 1024 / 1024).toFixed(2)}GB`;
}

// ==================== 进度条组件 ====================
function ProgressBar({ progress, color = COLORS.primary }) {
  const pct = Math.round(progress * 100);
  return (
    <View style={styles.progressContainer}>
      <View style={styles.progressTrack}>
        <View style={[styles.progressFill, { width: `${pct}%`, backgroundColor: color }]} />
      </View>
      <Text style={styles.progressText}>{pct}%</Text>
    </View>
  );
}

// ==================== 步骤指示器 ====================
function StepIndicator({ step, total = 4 }) {
  const steps = ['选择视频', '检测水印', 'AI修复', '导出保存'];
  return (
    <View style={styles.stepContainer}>
      {steps.slice(0, total).map((s, i) => (
        <View key={i} style={styles.stepItem}>
          <View style={[
            styles.stepCircle,
            i + 1 < step && { backgroundColor: COLORS.success },
            i + 1 === step && { backgroundColor: COLORS.primary },
            i + 1 > step && { borderColor: COLORS.border },
          ]}>
            {i + 1 < step ? (
              <Text style={styles.stepCheck}>✓</Text>
            ) : (
              <Text style={styles.stepNum}>{i + 1}</Text>
            )}
          </View>
          <Text style={[styles.stepLabel, i + 1 === step && { color: COLORS.primary }]}>
            {s}
          </Text>
        </View>
        {i < steps.length - 1 && (
          <View style={[styles.stepLine, i + 1 < step && { backgroundColor: COLORS.success }]} />
        )}
      ))}
    </View>
  );
}

// ==================== 主屏幕 ====================
export default function App() {
  // 状态
  const [step, setStep] = useState(0);          // 0=选择, 1=处理中, 2=完成
  const [videoUri, setVideoUri] = useState(null);
  const [videoInfo, setVideoInfo] = useState(null);
  const [resultUri, setResultUri] = useState(null);
  const [progress, setProgress] = useState(0);
  const [statusText, setStatusText] = useState('');
  const [detectedWatermarks, setDetectedWatermarks] = useState([]);
  const [error, setError] = useState(null);

  // ==================== 选择视频 ====================
  const pickVideo = useCallback(async () => {
    try {
      const result = await DocumentPicker.getDocumentAsync({
        type: ['video/mp4', 'video/quicktime', 'video/x-m4v', 'video/*'],
        copyToCacheDirectory: true,
      });

      if (result.canceled || !result.assets?.length) return;

      const asset = result.assets[0];
      const uri = asset.uri;
      const fileSize = asset.size || 0;

      setVideoUri(uri);
      setVideoInfo({ name: asset.name, size: fileSize, uri });
      setStep(1);
      setError(null);

      // 开始处理
      processVideo(uri);
    } catch (err) {
      Alert.alert('错误', `选择视频失败: ${err.message}`);
    }
  }, []);

  // ==================== 处理视频 ====================
  const processVideo = useCallback(async (uri) => {
    try {
      setStatusText('正在分析视频...');
      setProgress(0.05);

      // 步骤1: 读取视频信息
      const tempDir = FileSystem.cacheDirectory + 'watermark_temp/';
      await FileSystem.makeDirectoryAsync(tempDir, { intermediates: true });

      // 步骤2: 提取帧用于检测
      setStatusText('提取关键帧...');
      setProgress(0.15);

      // 使用 FFmpegKit 提取帧 (每2秒一帧，最多10帧)
      const framesDir = tempDir + 'frames/';
      await FileSystem.makeDirectoryAsync(framesDir, { intermediates: true });

      const extractResult = await VideoProcessor.extractFrames(uri, framesDir, 10);
      setProgress(0.3);

      // 步骤3: 水印检测 (YOLOv8n ONNX)
      setStatusText('AI 正在检测水印区域...');
      const frameFiles = await FileSystem.readDirectoryAsync(framesDir);

      const wmResults = [];
      for (let i = 0; i < Math.min(frameFiles.length, 5); i++) {
        const framePath = framesDir + frameFiles[i];
        const boxes = await WMDetector.detect(framePath);
        wmResults.push(...boxes);
        setProgress(0.3 + 0.15 * (i / 5));
      }

      setDetectedWatermarks(wmResults);

      // 步骤4: 视频修复
      setStatusText('AI 正在修复视频...');
      setProgress(0.5);

      // 计算所有帧的水印区域（合并所有检测结果）
      const mergedRegions = WMDetector.mergeRegions(wmResults);

      const outputPath = FileSystem.cacheDirectory + 'watermark_removed.mp4';
      const processResult = await VideoProcessor.removeWatermarks(
        uri,
        outputPath,
        mergedRegions
      );

      setProgress(0.95);
      setStatusText('正在保存...');

      // 复制到可分享位置
      const finalUri = await WatermarkRemover.saveToGallery(outputPath);

      setProgress(1.0);
      setStatusText('完成！');
      setResultUri(finalUri);
      setStep(2);

    } catch (err) {
      console.error('处理失败:', err);
      setError(err.message || '未知错误');
      setStep(-1);
    }
  }, []);

  // ==================== 重置 ====================
  const reset = useCallback(() => {
    setStep(0);
    setVideoUri(null);
    setVideoInfo(null);
    setResultUri(null);
    setProgress(0);
    setStatusText('');
    setDetectedWatermarks([]);
    setError(null);
  }, []);

  // ==================== 分享 ====================
  const shareVideo = useCallback(async () => {
    if (!resultUri) return;
    try {
      const canShare = await Sharing.isAvailableAsync();
      if (canShare) {
        await Sharing.shareAsync(resultUri, { mimeType: 'video/mp4' });
      } else {
        Alert.alert('提示', '当前设备不支持分享');
      }
    } catch (err) {
      Alert.alert('分享失败', err.message);
    }
  }, [resultUri]);

  // ==================== 渲染 ====================
  const renderHome = () => (
    <View style={styles.centerScreen}>
      <View style={styles.heroCard}>
        <Text style={styles.heroIcon}>🎬</Text>
        <Text style={styles.heroTitle}>短视频去水印</Text>
        <Text style={styles.heroSubtitle}>
          智能检测并移除视频中的各类水印\nAI 驱动 · 完全本地离线 · 保护隐私
        </Text>

        <View style={styles.featureList}>
          {[
            { icon: '🤖', text: 'YOLOv8n AI 水印检测' },
            { icon: '✨', text: 'LaMa 图像修复算法' },
            { icon: '📱', text: '5秒/10秒/15秒短视频' },
            { icon: '🔒', text: '本地处理，不上传云端' },
          ].map((f, i) => (
            <View key={i} style={styles.featureItem}>
              <Text style={styles.featureIcon}>{f.icon}</Text>
              <Text style={styles.featureText}>{f.text}</Text>
            </View>
          ))}
        </View>

        <TouchableOpacity style={styles.mainButton} onPress={pickVideo}>
          <Text style={styles.mainButtonText}>📂 选择视频文件</Text>
        </TouchableOpacity>
      </View>
    </View>
  );

  const renderProcessing = () => (
    <View style={styles.centerScreen}>
      <View style={styles.processCard}>
        <StepIndicator step={step} />

        <View style={styles.videoPreviewContainer}>
          {videoUri ? (
            <Video
              source={{ uri: videoUri }}
              style={styles.videoPreview}
              resizeMode="cover"
              isLooping
              shouldPlay
              isMuted
            />
          ) : (
            <View style={styles.videoPreviewPlaceholder}>
              <Text style={styles.videoPreviewText}>📹</Text>
            </View>
          )}
        </View>

        <View style={styles.processInfo}>
          <Text style={styles.processStatus}>{statusText}</Text>
          <ProgressBar progress={progress} />
        </View>

        {videoInfo && (
          <View style={styles.infoRow}>
            <Text style={styles.infoLabel}>文件:</Text>
            <Text style={styles.infoValue} numberOfLines={1}>{videoInfo.name}</Text>
            <Text style={styles.infoValue}>{formatFileSize(videoInfo.size)}</Text>
          </View>
        )}

        {detectedWatermarks.length > 0 && (
          <View style={styles.detectedInfo}>
            <Text style={styles.detectedText}>
              🤖 检测到 {detectedWatermarks.length} 个水印区域
            </Text>
          </View>
        )}

        <TouchableOpacity style={styles.cancelButton} onPress={reset}>
          <Text style={styles.cancelButtonText}>取消</Text>
        </TouchableOpacity>
      </View>
    </View>
  );

  const renderResult = () => (
    <View style={styles.centerScreen}>
      <View style={styles.resultCard}>
        <View style={styles.successHeader}>
          <Text style={styles.successIcon}>✅</Text>
          <Text style={styles.successTitle}>处理完成！</Text>
        </View>

        <View style={styles.comparisonContainer}>
          {videoUri && (
            <View style={styles.comparisonItem}>
              <Text style={styles.comparisonLabel}>处理前</Text>
              <Video
                source={{ uri: videoUri }}
                style={styles.comparisonVideo}
                resizeMode="cover"
                isLooping
                shouldPlay
                isMuted
              />
            </View>
          )}

          {resultUri && (
            <View style={styles.comparisonItem}>
              <Text style={styles.comparisonLabel}>处理后</Text>
              <Video
                source={{ uri: resultUri }}
                style={styles.comparisonVideo}
                resizeMode="cover"
                isLooping
                shouldPlay
                isMuted
              />
            </View>
          )}
        </View>

        {detectedWatermarks.length > 0 && (
          <View style={styles.statsCard}>
            <Text style={styles.statsTitle}>📊 处理统计</Text>
            <View style={styles.statsRow}>
              <View style={styles.statItem}>
                <Text style={styles.statNum}>{detectedWatermarks.length}</Text>
                <Text style={styles.statLabel}>水印区域</Text>
              </View>
              <View style={styles.statDivider} />
              <View style={styles.statItem}>
                <Text style={styles.statNum}>{detectedWatermarks.filter(w => w.type === 'text').length}</Text>
                <Text style={styles.statLabel}>文字水印</Text>
              </View>
              <View style={styles.statDivider} />
              <View style={styles.statItem}>
                <Text style={styles.statNum}>{detectedWatermarks.filter(w => w.type === 'logo').length}</Text>
                <Text style={styles.statLabel}>LOGO水印</Text>
              </View>
            </View>
          </View>
        )}

        <View style={styles.resultButtons}>
          <TouchableOpacity style={styles.shareButton} onPress={shareVideo}>
            <Text style={styles.shareButtonText}>📤 分享视频</Text>
          </TouchableOpacity>
          <TouchableOpacity style={styles.newButton} onPress={reset}>
            <Text style={styles.newButtonText}>🆕 处理新视频</Text>
          </TouchableOpacity>
        </View>
      </View>
    </View>
  );

  const renderError = () => (
    <View style={styles.centerScreen}>
      <View style={styles.errorCard}>
        <Text style={styles.errorIcon}>❌</Text>
        <Text style={styles.errorTitle}>处理失败</Text>
        <Text style={styles.errorText}>{error}</Text>
        <TouchableOpacity style={styles.mainButton} onPress={reset}>
          <Text style={styles.mainButtonText}>重试</Text>
        </TouchableOpacity>
      </View>
    </View>
  );

  return (
    <View style={styles.container}>
      <StatusBar style="light" />

      {/* 顶部标题栏 */}
      <View style={styles.header}>
        <Text style={styles.headerTitle}>去水印工具</Text>
        <Text style={styles.headerSubtitle}>本地离线 · AI 驱动</Text>
      </View>

      {/* 主内容 */}
      <View style={styles.content}>
        {step === 0 && renderHome()}
        {step === 1 && renderProcessing()}
        {step === 2 && renderResult()}
        {step === -1 && renderError()}
      </View>

      {/* 底部信息 */}
      {step === 0 && (
        <View style={styles.footer}>
          <Text style={styles.footerText}>
            支持抖音、快手、B站等短视频平台的本地去水印处理
          </Text>
        </View>
      )}
    </View>
  );
}

// ==================== 样式 ====================
const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: COLORS.bg,
  },
  header: {
    paddingTop: Platform.OS === 'ios' ? 60 : 40,
    paddingBottom: 16,
    paddingHorizontal: 20,
    backgroundColor: COLORS.surface,
    borderBottomWidth: 1,
    borderBottomColor: COLORS.border,
  },
  headerTitle: {
    fontSize: 22,
    fontWeight: '700',
    color: COLORS.text,
  },
  headerSubtitle: {
    fontSize: 13,
    color: COLORS.textDim,
    marginTop: 2,
  },
  content: {
    flex: 1,
  },
  centerScreen: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  heroCard: {
    backgroundColor: COLORS.surface,
    borderRadius: 20,
    padding: 28,
    width: '100%',
    maxWidth: 420,
    alignItems: 'center',
    borderWidth: 1,
    borderColor: COLORS.border,
  },
  heroIcon: {
    fontSize: 56,
    marginBottom: 12,
  },
  heroTitle: {
    fontSize: 26,
    fontWeight: '700',
    color: COLORS.text,
    marginBottom: 8,
  },
  heroSubtitle: {
    fontSize: 14,
    color: COLORS.textDim,
    textAlign: 'center',
    lineHeight: 22,
    marginBottom: 24,
  },
  featureList: {
    width: '100%',
    marginBottom: 24,
  },
  featureItem: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 8,
    paddingHorizontal: 12,
  },
  featureIcon: {
    fontSize: 20,
    marginRight: 12,
  },
  featureText: {
    fontSize: 14,
    color: COLORS.text,
  },
  mainButton: {
    backgroundColor: COLORS.primary,
    paddingVertical: 14,
    paddingHorizontal: 36,
    borderRadius: 14,
    width: '100%',
    alignItems: 'center',
  },
  mainButtonText: {
    color: '#fff',
    fontSize: 17,
    fontWeight: '600',
  },
  processCard: {
    backgroundColor: COLORS.surface,
    borderRadius: 20,
    padding: 24,
    width: '100%',
    maxWidth: 480,
    alignItems: 'center',
  },
  stepContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    marginBottom: 24,
    paddingHorizontal: 4,
  },
  stepItem: {
    alignItems: 'center',
  },
  stepCircle: {
    width: 30,
    height: 30,
    borderRadius: 15,
    backgroundColor: COLORS.surfaceLight,
    borderWidth: 2,
    borderColor: COLORS.border,
    justifyContent: 'center',
    alignItems: 'center',
  },
  stepCheck: {
    color: '#fff',
    fontSize: 14,
    fontWeight: '700',
  },
  stepNum: {
    color: COLORS.textDim,
    fontSize: 12,
    fontWeight: '600',
  },
  stepLabel: {
    fontSize: 10,
    color: COLORS.textDim,
    marginTop: 4,
  },
  stepLine: {
    width: 24,
    height: 2,
    backgroundColor: COLORS.border,
    marginBottom: 18,
  },
  videoPreviewContainer: {
    width: '100%',
    aspectRatio: 16 / 9,
    borderRadius: 12,
    overflow: 'hidden',
    backgroundColor: COLORS.surfaceLight,
    marginBottom: 20,
  },
  videoPreview: {
    width: '100%',
    height: '100%',
  },
  videoPreviewPlaceholder: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
  },
  videoPreviewText: {
    fontSize: 48,
  },
  processInfo: {
    width: '100%',
    marginBottom: 12,
  },
  processStatus: {
    fontSize: 14,
    color: COLORS.text,
    textAlign: 'center',
    marginBottom: 8,
  },
  progressContainer: {
    flexDirection: 'row',
    alignItems: 'center',
  },
  progressTrack: {
    flex: 1,
    height: 8,
    backgroundColor: COLORS.surfaceLight,
    borderRadius: 4,
    overflow: 'hidden',
  },
  progressFill: {
    height: '100%',
    borderRadius: 4,
  },
  progressText: {
    fontSize: 13,
    color: COLORS.primary,
    fontWeight: '600',
    width: 40,
    textAlign: 'right',
    marginLeft: 8,
  },
  infoRow: {
    flexDirection: 'row',
    alignItems: 'center',
    width: '100%',
    marginBottom: 8,
  },
  infoLabel: {
    color: COLORS.textDim,
    fontSize: 12,
    marginRight: 6,
  },
  infoValue: {
    color: COLORS.text,
    fontSize: 12,
    flex: 1,
  },
  detectedInfo: {
    backgroundColor: COLORS.surfaceLight,
    borderRadius: 8,
    padding: 10,
    marginBottom: 12,
  },
  detectedText: {
    color: COLORS.warning,
    fontSize: 13,
  },
  cancelButton: {
    paddingVertical: 10,
    paddingHorizontal: 24,
    marginTop: 8,
  },
  cancelButtonText: {
    color: COLORS.textDim,
    fontSize: 14,
  },
  resultCard: {
    backgroundColor: COLORS.surface,
    borderRadius: 20,
    padding: 24,
    width: '100%',
    maxWidth: 480,
    alignItems: 'center',
  },
  successHeader: {
    alignItems: 'center',
    marginBottom: 20,
  },
  successIcon: {
    fontSize: 48,
    marginBottom: 8,
  },
  successTitle: {
    fontSize: 22,
    fontWeight: '700',
    color: COLORS.success,
  },
  comparisonContainer: {
    flexDirection: 'row',
    width: '100%',
    marginBottom: 16,
    gap: 8,
  },
  comparisonItem: {
    flex: 1,
    alignItems: 'center',
  },
  comparisonLabel: {
    fontSize: 11,
    color: COLORS.textDim,
    marginBottom: 4,
  },
  comparisonVideo: {
    width: '100%',
    aspectRatio: 16 / 9,
    borderRadius: 8,
    backgroundColor: COLORS.surfaceLight,
  },
  statsCard: {
    backgroundColor: COLORS.surfaceLight,
    borderRadius: 12,
    padding: 16,
    width: '100%',
    marginBottom: 20,
  },
  statsTitle: {
    color: COLORS.text,
    fontSize: 13,
    fontWeight: '600',
    marginBottom: 12,
  },
  statsRow: {
    flexDirection: 'row',
    alignItems: 'center',
  },
  statItem: {
    flex: 1,
    alignItems: 'center',
  },
  statNum: {
    fontSize: 22,
    fontWeight: '700',
    color: COLORS.primary,
  },
  statLabel: {
    fontSize: 11,
    color: COLORS.textDim,
    marginTop: 2,
  },
  statDivider: {
    width: 1,
    height: 30,
    backgroundColor: COLORS.border,
  },
  resultButtons: {
    width: '100%',
    gap: 10,
  },
  shareButton: {
    backgroundColor: COLORS.primary,
    paddingVertical: 14,
    borderRadius: 14,
    alignItems: 'center',
  },
  shareButtonText: {
    color: '#fff',
    fontSize: 16,
    fontWeight: '600',
  },
  newButton: {
    backgroundColor: COLORS.surfaceLight,
    paddingVertical: 14,
    borderRadius: 14,
    alignItems: 'center',
    borderWidth: 1,
    borderColor: COLORS.border,
  },
  newButtonText: {
    color: COLORS.text,
    fontSize: 16,
    fontWeight: '600',
  },
  errorCard: {
    backgroundColor: COLORS.surface,
    borderRadius: 20,
    padding: 28,
    width: '100%',
    maxWidth: 400,
    alignItems: 'center',
  },
  errorIcon: {
    fontSize: 48,
    marginBottom: 12,
  },
  errorTitle: {
    fontSize: 20,
    fontWeight: '700',
    color: COLORS.danger,
    marginBottom: 12,
  },
  errorText: {
    fontSize: 14,
    color: COLORS.textDim,
    textAlign: 'center',
    marginBottom: 20,
    lineHeight: 20,
  },
  footer: {
    padding: 16,
    alignItems: 'center',
  },
  footerText: {
    fontSize: 12,
    color: COLORS.textDim,
    textAlign: 'center',
  },
});
