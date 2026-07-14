/**
 * src/watermarkRemover.js
 * 去水印主流水线 - 整合检测 + 修复
 * 
 * 使用流程:
 * 1. WatermarkRemover.init()      - 初始化模型
 * 2. WatermarkRemover.process()   - 处理视频
 * 3. WatermarkRemover.saveToGallery() - 保存到相册
 */

import { Platform } from 'react-native';
import * as FileSystem from 'expo-file-system';
import { VideoProcessor } from './videoProcessor';
import { detectWatermarks, mergeWatermarkRegions, classifyWatermark } from './wmDetector';
import { WMDetectorNative } from './WMDetectorNative';

// 全局状态
let isInitialized = false;
let modelInfo = null;

/**
 * 初始化检测模型
 */
export async function init() {
  if (isInitialized) return modelInfo;

  try {
    // 检查模型可用性
    const available = await WMDetectorNative.isModelAvailable();
    if (available) {
      modelInfo = await WMDetectorNative.getModelInfo();
      isInitialized = true;
      console.log('[WatermarkRemover] 模型加载成功:', modelInfo);
    } else {
      console.warn('[WatermarkRemover] TFLite 模型不可用，使用 JS 降级方案');
      modelInfo = { type: 'js_fallback', available: false };
    }
  } catch (err) {
    console.error('[WatermarkRemover] 初始化失败:', err);
    modelInfo = { type: 'error', error: err.message };
  }

  return modelInfo;
}

/**
 * 处理视频文件
 * @param {string} videoPath - 视频 URI
 * @param {Object} options - 处理选项
 * @returns {Promise<Object>} 处理结果
 */
export async function process(videoPath, options = {}) {
  const {
    onProgress = () => {},
    onStatus = () => {},
    detectOnly = false,     // 只检测不修复
  } = options;

  // 确保已初始化
  await init();

  onStatus('正在分析视频...');
  onProgress(0);

  // === Step 1: 提取帧 ===
  onStatus('正在提取关键帧...');
  onProgress(0.05);

  const tempDir = FileSystem.cacheDirectory + 'wm_temp/';
  await FileSystem.makeDirectoryAsync(tempDir, { intermediates: true });
  const framesDir = tempDir + 'frames/';
  await FileSystem.makeDirectoryAsync(framesDir, { intermediates: true });

  const framePaths = await VideoProcessor.extractFrames(videoPath, framesDir, 8);
  onProgress(0.2);

  // === Step 2: 水印检测 ===
  onStatus('AI 正在检测水印区域...');
  const allDetections = [];

  for (let i = 0; i < framePaths.length; i++) {
    try {
      const boxes = await detectWatermarks(framePaths[i]);
      allDetections.push(...boxes);
    } catch (err) {
      console.warn(`帧 ${i} 检测失败:`, err.message);
    }
    onProgress(0.2 + (i / framePaths.length) * 0.15);
  }

  onProgress(0.35);

  // === Step 3: 分析水印类型 ===
  const mergedRegions = mergeWatermarkRegions(allDetections);
  const classification = classifyWatermark(mergedRegions);

  onStatus(`检测到 ${mergedRegions.length} 个水印区域 (${classification.primaryType})`);
  onProgress(0.4);

  if (detectOnly) {
    return {
      success: true,
      regions: mergedRegions,
      classification,
      frameCount: framePaths.length,
    };
  }

  // === Step 4: 视频修复 ===
  onStatus('AI 正在修复视频...');
  onProgress(0.45);

  if (!mergedRegions.length) {
    // 无水印，直接复制
    onStatus('未检测到水印，直接复制原视频');
    const outputPath = FileSystem.cacheDirectory + 'no_watermark.mp4';
    await FileSystem.copyAsync({ from: videoPath, to: outputPath });
    onProgress(1.0);
    return {
      success: true,
      regions: [],
      outputPath,
      copied: true,
    };
  }

  const outputPath = FileSystem.cacheDirectory + 'watermark_removed.mp4';

  await VideoProcessor.removeWatermarks(
    videoPath,
    outputPath,
    mergedRegions,
    {
      onProgress: (p) => onProgress(0.45 + p * 0.5),
    }
  );

  onProgress(0.95);
  onStatus('保存中...');

  return {
    success: true,
    regions: mergedRegions,
    classification,
    outputPath,
    frameCount: framePaths.length,
  };
}

/**
 * 保存到相册/相册
 */
export async function saveToGallery(videoPath) {
  const destDir = FileSystem.documentDirectory || FileSystem.cacheDirectory;
  const timestamp = Date.now();
  const destPath = `${destDir}watermark_removed_${timestamp}.mp4`;

  await FileSystem.copyAsync({
    from: videoPath,
    to: destPath,
  });

  return destPath;
}

/**
 * 获取模型信息
 */
export function getModelInfo() {
  return modelInfo;
}

export default {
  init,
  process,
  saveToGallery,
  getModelInfo,
};
