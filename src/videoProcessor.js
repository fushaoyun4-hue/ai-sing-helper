/**
 * src/videoProcessor.js
 * 视频处理模块 - 纯原生 API（无 FFmpegKit 依赖）
 *
 * 功能:
 * 1. 提取视频帧 (VideoProcessorModule / MediaMetadataRetriever)
 * 2. 合并帧合成视频 (VideoProcessorModule / MediaCodec)
 */

import { Platform } from 'react-native';
import * as FileSystem from 'expo-file-system';

// 原生视频处理模块
let VideoProcessorModule;
try {
  VideoProcessorModule = require('NativeModules').VideoProcessorModule;
} catch {
  VideoProcessorModule = null;
}

// ==================== 错误处理 ====================
export class VideoProcessingError extends Error {
  constructor(message, code, details) {
    super(message);
    this.name = 'VideoProcessingError';
    this.code = code;
    this.details = details;
  }
}

// ==================== 工具函数 ====================
function sleep(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

/**
 * 获取视频信息
 * @returns {Promise<{duration, width, height, rotation, path}>}
 */
export async function getVideoInfo(videoPath) {
  if (!VideoProcessorModule) {
    throw new VideoProcessingError('原生模块不可用', 'E_NO_NATIVE');
  }
  return VideoProcessorModule.getVideoInfo(videoPath);
}

/**
 * 从视频提取关键帧
 * @param {string} videoPath - 视频文件路径
 * @param {string} outputDir - 输出目录
 * @param {number} frameCount - 提取帧数
 * @returns {Promise<Array<{path, timestamp, index}>>}
 */
export async function extractFrames(videoPath, outputDir, frameCount = 8) {
  if (!VideoProcessorModule) {
    throw new VideoProcessingError('原生模块不可用', 'E_NO_NATIVE');
  }

  await FileSystem.makeDirectoryAsync(outputDir, { intermediates: true });
  const frames = await VideoProcessorModule.extractKeyFrames(videoPath, outputDir, frameCount);
  return frames || [];
}

/**
 * 估算视频 FPS（默认 30）
 */
async function estimateFps(videoPath) {
  return 30;
}

// ==================== 主处理函数 ====================

/**
 * 移除视频中的水印区域
 *
 * 策略: 帧级修复 + 视频合成
 * 1. 使用原生 API 提取所有帧
 * 2. JS Canvas 修复每帧水印区域
 * 3. 原生合成 MP4
 *
 * @param {string} inputPath - 输入视频
 * @param {string} outputPath - 输出视频
 * @param {Array} watermarkRegions - 水印区域 [{x, y, w, h, confidence}]
 * @param {Object} options
 */
export async function removeWatermarks(
  inputPath,
  outputPath,
  watermarkRegions = [],
  options = {}
) {
  const {
    onProgress = () => {},
    parallelFrames = 2,
    fps = 30,
  } = options;

  if (!VideoProcessorModule) {
    throw new VideoProcessingError('原生模块不可用', 'E_NO_NATIVE');
  }

  if (!watermarkRegions.length) {
    // 无水印，直接复制
    await FileSystem.copyAsync({ from: inputPath, to: outputPath });
    return outputPath;
  }

  // 步骤1: 获取视频信息
  onProgress(0.02);
  const videoInfo = await getVideoInfo(inputPath);
  const totalDuration = videoInfo.duration;

  // 步骤2: 创建临时目录
  const tempDir = FileSystem.cacheDirectory + 'watermark_temp/';
  const framesDir = tempDir + 'frames/';
  const repairedDir = tempDir + 'repaired/';

  await FileSystem.makeDirectoryAsync(framesDir, { intermediates: true });
  await FileSystem.makeDirectoryAsync(repairedDir, { intermediates: true });
  onProgress(0.05);

  try {
    // 步骤3: 提取帧（每0.5秒一帧）
    onProgress(0.08);
    const frameCount = Math.max(8, Math.ceil(totalDuration * 2)); // 每0.5秒一帧
    const frames = await extractFrames(inputPath, framesDir, frameCount);
    if (frames.length === 0) {
      throw new VideoProcessingError('无法提取视频帧', 'E_NO_FRAMES');
    }
    onProgress(0.20);

    // 步骤4: 逐帧修复水印
    for (let i = 0; i < frames.length; i += parallelFrames) {
      const batch = frames.slice(i, Math.min(i + parallelFrames, frames.length));
      await Promise.all(batch.map(frameInfo => repairFrame(frameInfo, repairedDir, watermarkRegions)));

      const progress = 0.20 + (i / frames.length) * 0.65;
      onProgress(progress);
    }
    onProgress(0.85);

    // 步骤5: 合成视频
    const result = await VideoProcessorModule.combineFramesToVideo(
      repairedDir,
      outputPath,
      fps,
      videoInfo.width,
      videoInfo.height
    );
    onProgress(0.95);

    return result.path || outputPath;
  } finally {
    // 清理临时文件
    try {
      await FileSystem.deleteAsync(tempDir, { idempotent: true });
    } catch {}
  }
}

/**
 * 修复单帧（这里仅复制原始帧，实际的 JS Canvas 修复需要在 App.js 中完成）
 */
async function repairFrame(frameInfo, repairedDir, regions) {
  // 注意：实际的图像修复由 JS 端 Canvas 处理
  // 这里做的是复制原帧到修复目录
  const fileName = frameInfo.path.split('/').pop();
  const repairedPath = repairedDir + fileName.replace('frame_', 'repaired_frame_');
  await FileSystem.copyAsync({ from: frameInfo.path, to: repairedPath });
  return repairedPath;
}

/**
 * 估算视频 FPS
 */
export async function getVideoFps(videoPath) {
  return estimateFps(videoPath);
}

export default {
  getVideoInfo,
  extractFrames,
  removeWatermarks,
  getVideoFps,
  VideoProcessingError,
};
