/**
 * src/WMDetectorNative.js
 * TensorFlow Lite 原生模块的 JS 包装层
 * 
 * 提供统一的 JS API 调用底层 ONNX/TFLite 模型
 */

import { NativeModules, Platform } from 'react-native';

const { WMDetectorModule } = NativeModules;

/**
 * 检查模型是否可用
 */
export async function isModelAvailable() {
  try {
    if (!WMDetectorModule) {
      console.warn('WMDetectorModule 未找到，使用 JS 降级方案');
      return false;
    }
    return await WMDetectorModule.isModelAvailable();
  } catch {
    return false;
  }
}

/**
 * 在单张图片上运行水印检测
 * @param {string} imagePath - 图片文件路径 (file://...)
 * @returns {Promise<Array>} 检测到的水印框 [{x, y, w, h, confidence, label}]
 */
export async function detect(imagePath) {
  if (!WMDetectorModule) {
    throw new Error('WMDetectorModule 不可用');
  }
  return await WMDetectorModule.detectWatermarks(imagePath);
}

/**
 * 在多张图片上运行批量检测
 * @param {string[]} imagePaths - 图片路径数组
 * @param {Function} onProgress - 进度回调 (ratio: 0-1)
 * @returns {Promise<Array[]>} 每张图的检测结果
 */
export async function batchDetect(imagePaths, onProgress) {
  const results = [];
  for (let i = 0; i < imagePaths.length; i++) {
    const boxes = await detect(imagePaths[i]);
    results.push(boxes);
    if (onProgress) {
      onProgress((i + 1) / imagePaths.length);
    }
  }
  return results;
}

/**
 * 获取检测模块信息
 */
export async function getModelInfo() {
  if (!WMDetectorModule) {
    return { available: false, model: 'none' };
  }
  try {
    return await WMDetectorModule.getModelInfo();
  } catch {
    return { available: false, error: 'failed' };
  }
}

export default { isModelAvailable, detect, batchDetect, getModelInfo };
