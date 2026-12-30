package com.jieli.bt.sdk.tool.streaming;

import android.graphics.Rect;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;

/**
 * YuvFrameProcessor
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * note: CameraX YUV_420_888 帧的拷贝、旋转、镜像、裁剪缩放
 * <p>
 * 摄像头推流原先把 YUV 帧转成 RGBA Bitmap，再逐帧做旋转/裁剪/缩放，最后 getPixels 转回 YUV420，
 * 单帧 CPU 开销 20~40ms。这里直接在 YUV 平面上做「拷贝 → 反向映射采样」，
 * 省掉两次色彩转换和多次 Bitmap 分配，输出可直接喂给 MediaCodec。
 * </p>
 */
public class YuvFrameProcessor {

    /**
     * 黑边的 Y 值（limited range 16 对应 RGB 黑）
     */
    private static final byte BLACK_Y = 16;
    /**
     * 黑边的色度值（128 为中性）
     */
    private static final byte BLACK_UV = (byte) 128;

    /**
     * 把 ImageProxy 的 YUV_420_888 数据拷贝成紧凑 I420
     * <p>
     * CameraX 的 Y/U/V plane 可能带 rowStride 对齐和 pixelStride 交错（NV12/NV21），
     * 这里统一拉平成 I420（Y 全尺寸 + U/V 各 1/4），后续处理不用再关心步长。
     * 必须在 {@code image.close()} 之前调用。
     * </p>
     *
     * @param image     CameraX 图像
     * @param reusable  可复用的帧（尺寸一致时复用其数组，减少 GC），可为 null
     * @return 紧凑 I420 帧
     */
    @NonNull
    public static I420Frame copyToI420(@NonNull ImageProxy image, @Nullable I420Frame reusable) {
        // 按 cropRect 取有效区域：部分设备会给出带黑边的 sensor 输出，直接按整幅读会把黑边带进去
        Rect cropRect = image.getCropRect();
        int startX = Math.max(0, cropRect.left);
        int startY = Math.max(0, cropRect.top);
        int width = Math.max(2, cropRect.width() & ~1);
        int height = Math.max(2, cropRect.height() & ~1);
        int chromaWidth = width / 2;
        int chromaHeight = height / 2;
        byte[] y;
        byte[] u;
        byte[] v;
        I420Frame frame;
        if (null != reusable && reusable.width == width && reusable.height == height) {
            frame = reusable;
            y = reusable.y;
            u = reusable.u;
            v = reusable.v;
        } else {
            y = new byte[width * height];
            u = new byte[chromaWidth * chromaHeight];
            v = new byte[chromaWidth * chromaHeight];
            frame = new I420Frame(y, u, v, width, height);
        }
        ImageProxy.PlaneProxy[] planes = image.getPlanes();
        copyPlane(planes[0], startX, startY, width, height, y);
        copyPlane(planes[1], startX / 2, startY / 2, chromaWidth, chromaHeight, u);
        copyPlane(planes[2], startX / 2, startY / 2, chromaWidth, chromaHeight, v);
        return frame;
    }

    /**
     * 旋转/镜像/裁剪缩放到编码尺寸，输出 MediaCodec 需要的 YUV420（NV12 或 I420）
     * <p>
     * 采用反向映射（遍历目标像素求源坐标）：旋转和裁剪是整数重排，缩放为最近邻采样。
     * 映射按列/行预计算成表，循环内不再做方法调用和除法；UV 每 2x2 块复用 Y 的映射结果。
     * </p>
     *
     * @param source         源 I420 帧
     * @param rotationDegrees 顺时针旋转角度（0/90/180/270）
     * @param mirror         是否水平镜像（前置摄像头，在旋转后坐标系翻转）
     * @param targetWidth    输出宽
     * @param targetHeight   输出高
     * @param displayEffect  fill / center / center_crop
     * @param isSemiPlanar   true 输出 NV12（UV 交错），false 输出 I420
     * @param reusableBuffer 可复用的输出缓冲（长度足够时复用），可为 null
     * @return 编码器输入数据
     */
    @NonNull
    public static byte[] transformToEncoderYuv(@NonNull I420Frame source, int rotationDegrees, boolean mirror,
                                               int targetWidth, int targetHeight, @NonNull String displayEffect,
                                               boolean isSemiPlanar, @Nullable byte[] reusableBuffer) {
        int width = Math.max(2, targetWidth & ~1);
        int height = Math.max(2, targetHeight & ~1);
        int rotation = ((rotationDegrees % 360) + 360) % 360;
        boolean isQuarterTurn = rotation == 90 || rotation == 270;
        int rotatedWidth = isQuarterTurn ? source.height : source.width;
        int rotatedHeight = isQuarterTurn ? source.width : source.height;

        Layout layout = calculateLayout(rotatedWidth, rotatedHeight, width, height, displayEffect);

        int ySize = width * height;
        int chromaWidth = width / 2;
        int chromaHeight = height / 2;
        int chromaSize = chromaWidth * chromaHeight;
        int totalSize = ySize + chromaSize * 2;
        // 长度必须精确一致才能复用：编码器按数组长度入队，多出的字节会被当成码流数据
        byte[] out = (null != reusableBuffer && reusableBuffer.length == totalSize)
                ? reusableBuffer : new byte[totalSize];

        // 预计算映射表：旋转后坐标（含镜像；-1 表示 center 模式的黑边）
        int[] rxTable = new int[width];
        for (int dx = 0; dx < width; dx++) {
            int rx = layout.rotatedX(dx);
            if (rx >= 0 && mirror) {
                rx = rotatedWidth - 1 - rx;
            }
            rxTable[dx] = rx;
        }
        int[] ryTable = new int[height];
        for (int dy = 0; dy < height; dy++) {
            ryTable[dy] = layout.rotatedY(dy);
        }

        // Y 平面
        final byte[] srcY = source.y;
        final int srcWidth = source.width;
        final int srcHeight = source.height;
        int outIndex = 0;
        for (int dy = 0; dy < height; dy++) {
            final int ry = ryTable[dy];
            for (int dx = 0; dx < width; dx++, outIndex++) {
                final int rx = rxTable[dx];
                if (rx < 0 || ry < 0) {
                    out[outIndex] = BLACK_Y;
                    continue;
                }
                final int sx = mapSourceX(rotation, rx, ry, srcWidth);
                final int sy = mapSourceY(rotation, rx, ry, srcHeight);
                out[outIndex] = srcY[sy * srcWidth + sx];
            }
        }

        // UV 平面：每个 2x2 目标块复用 Y 的映射表（取块左上像素）
        final byte[] srcU = source.u;
        final byte[] srcV = source.v;
        final int sourceChromaWidth = srcWidth / 2;
        for (int cy = 0; cy < chromaHeight; cy++) {
            final int ry = ryTable[cy * 2];
            final int rowBase = cy * chromaWidth;
            for (int cx = 0; cx < chromaWidth; cx++) {
                final int rx = rxTable[cx * 2];
                byte u = BLACK_UV;
                byte v = BLACK_UV;
                if (rx >= 0 && ry >= 0) {
                    int sx = mapSourceX(rotation, rx, ry, srcWidth);
                    int sy = mapSourceY(rotation, rx, ry, srcHeight);
                    int chromaIndex = (sy >> 1) * sourceChromaWidth + (sx >> 1);
                    u = srcU[chromaIndex];
                    v = srcV[chromaIndex];
                }
                int index = rowBase + cx;
                if (isSemiPlanar) {
                    out[ySize + index * 2] = u;
                    out[ySize + index * 2 + 1] = v;
                } else {
                    out[ySize + index] = u;
                    out[ySize + chromaSize + index] = v;
                }
            }
        }
        return out;
    }

    /**
     * 计算目标像素到旋转后图像坐标的映射
     */
    @NonNull
    private static Layout calculateLayout(int rotatedWidth, int rotatedHeight, int targetWidth, int targetHeight,
                                          @NonNull String displayEffect) {
        if (FFmpegUtil.EFFECT_CENTER.equals(displayEffect)) {
            // 保持比例完整显示，空白处补黑
            int drawWidth;
            int drawHeight;
            if ((long) rotatedWidth * targetHeight <= (long) rotatedHeight * targetWidth) {
                drawWidth = targetWidth;
                drawHeight = (int) ((long) rotatedHeight * targetWidth / rotatedWidth);
            } else {
                drawHeight = targetHeight;
                drawWidth = (int) ((long) rotatedWidth * targetHeight / rotatedHeight);
            }
            int offsetX = (targetWidth - drawWidth) / 2;
            int offsetY = (targetHeight - drawHeight) / 2;
            return new Layout(offsetX, offsetY, Math.max(1, drawWidth), Math.max(1, drawHeight),
                    rotatedWidth, rotatedHeight, targetWidth, targetHeight, true);
        }
        int cropWidth = rotatedWidth;
        int cropHeight = rotatedHeight;
        if (FFmpegUtil.EFFECT_CENTER_CROP.equals(displayEffect)) {
            if ((long) rotatedWidth * targetHeight > (long) rotatedHeight * targetWidth) {
                cropWidth = (int) ((long) rotatedHeight * targetWidth / targetHeight);
            } else if ((long) rotatedWidth * targetHeight < (long) rotatedHeight * targetWidth) {
                cropHeight = (int) ((long) rotatedWidth * targetHeight / targetWidth);
            }
        }
        int cropX = (rotatedWidth - cropWidth) / 2;
        int cropY = (rotatedHeight - cropHeight) / 2;
        return new Layout(cropX, cropY, Math.max(1, cropWidth), Math.max(1, cropHeight),
                rotatedWidth, rotatedHeight, targetWidth, targetHeight, false);
    }

    /**
     * 旋转后坐标 → 源图 X（反向旋转）
     */
    private static int mapSourceX(int rotation, int rx, int ry, int sourceWidth) {
        switch (rotation) {
            case 90:
                return ry;
            case 180:
                return sourceWidth - 1 - rx;
            case 270:
                return sourceWidth - 1 - ry;
            default:
                return rx;
        }
    }

    /**
     * 旋转后坐标 → 源图 Y（反向旋转）
     */
    private static int mapSourceY(int rotation, int rx, int ry, int sourceHeight) {
        switch (rotation) {
            case 90:
                return sourceHeight - 1 - rx;
            case 180:
                return sourceHeight - 1 - ry;
            case 270:
                return rx;
            default:
                return ry;
        }
    }

    /**
     * 拷贝一个 plane 的有效区域到紧凑数组，按 rowStride/pixelStride 逐像素读取
     */
    private static void copyPlane(@NonNull ImageProxy.PlaneProxy plane, int startX, int startY,
                                  int width, int height, @NonNull byte[] out) {
        ByteBuffer buffer = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        int base = buffer.position();
        int index = 0;
        for (int row = 0; row < height; row++) {
            int rowStart = base + (startY + row) * rowStride;
            for (int col = 0; col < width; col++) {
                out[index++] = buffer.get(rowStart + (startX + col) * pixelStride);
            }
        }
    }

    /**
     * I420 帧：Y/U/V 三平面紧凑排列
     */
    public static class I420Frame {
        private final byte[] y;
        private final byte[] u;
        private final byte[] v;
        private final int width;
        private final int height;

        public I420Frame(@NonNull byte[] y, @NonNull byte[] u, @NonNull byte[] v, int width, int height) {
            this.y = y;
            this.u = u;
            this.v = v;
            this.width = width;
            this.height = height;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }
    }

    /**
     * 目标像素到旋转后图像的映射参数
     * <p>
     * region 是旋转后图像上被取用的区域；center 模式的 region 就是绘制区域，
     * 落在区域外的目标像素返回 -1，由调用方补黑。
     * </p>
     */
    private static class Layout {
        private final int regionX;
        private final int regionY;
        private final int regionWidth;
        private final int regionHeight;
        /**
         * 旋转后图像尺寸：center 模式的绘制区域要按它缩放回源坐标
         */
        private final int sourceWidth;
        private final int sourceHeight;
        private final int targetWidth;
        private final int targetHeight;
        private final boolean hasBlackBorder;

        private Layout(int regionX, int regionY, int regionWidth, int regionHeight,
                       int sourceWidth, int sourceHeight, int targetWidth, int targetHeight,
                       boolean hasBlackBorder) {
            this.regionX = regionX;
            this.regionY = regionY;
            this.regionWidth = regionWidth;
            this.regionHeight = regionHeight;
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            this.targetWidth = targetWidth;
            this.targetHeight = targetHeight;
            this.hasBlackBorder = hasBlackBorder;
        }

        private int rotatedX(int dx) {
            if (hasBlackBorder) {
                if (dx < regionX || dx >= regionX + regionWidth) return -1;
                return ((dx - regionX) * sourceWidth) / regionWidth;
            }
            return regionX + (dx * regionWidth) / targetWidth;
        }

        private int rotatedY(int dy) {
            if (hasBlackBorder) {
                if (dy < regionY || dy >= regionY + regionHeight) return -1;
                return ((dy - regionY) * sourceHeight) / regionHeight;
            }
            return regionY + (dy * regionHeight) / targetHeight;
        }
    }
}
