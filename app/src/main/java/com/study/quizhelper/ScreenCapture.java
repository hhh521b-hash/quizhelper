package com.study.quizhelper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** MediaProjection 截屏：常驻 VirtualDisplay + ImageReader，每次取最新一帧 */
public class ScreenCapture {

    private final MediaProjection projection;
    private final HandlerThread thread;
    private final Handler handler;

    private VirtualDisplay display;
    private ImageReader reader;
    private int width;
    private int height;
    private boolean started;

    public ScreenCapture(MediaProjection projection) {
        this.projection = projection;
        thread = new HandlerThread("qh-capture");
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    public boolean isStarted() {
        return started;
    }

    public void start(Context ctx, int maxSide) {
        stop();
        DisplayMetrics dm = new DisplayMetrics();
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable ignored) {
        }
        if (dm.widthPixels <= 0 || dm.heightPixels <= 0) {
            dm.widthPixels = 1080;
            dm.heightPixels = 1920;
            dm.densityDpi = 320;
        }

        double scale = Math.min(1.0, (double) maxSide / Math.max(dm.widthPixels, dm.heightPixels));
        width = (int) Math.round(dm.widthPixels * scale);
        height = (int) Math.round(dm.heightPixels * scale);
        if (width % 2 != 0) {
            width--;
        }
        if (height % 2 != 0) {
            height--;
        }
        if (width < 2 || height < 2) {
            width = 540;
            height = 960;
        }

        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay(
                "qh-capture",
                width,
                height,
                dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(),
                null,
                handler);
        started = true;
    }

    public Bitmap grabBitmap() throws Exception {
        if (!started || reader == null) {
            throw new Exception("截屏会话未建立，请重新启动速查");
        }
        Image image = null;
        for (int i = 0; i < 12; i++) {
            image = reader.acquireLatestImage();
            if (image != null) {
                break;
            }
            try {
                Thread.sleep(30);
            } catch (InterruptedException ignored) {
            }
        }
        if (image == null) {
            throw new Exception("没取到屏幕画面（目标页面可能禁止截屏）");
        }
        try {
            return toBitmap(image);
        } finally {
            image.close();
        }
    }

    public byte[] grab(int quality) throws Exception {
        Bitmap bmp = grabBitmap();
        if (bmp == null) {
            throw new Exception("屏幕画面转换失败");
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        } finally {
            bmp.recycle();
        }
        return bos.toByteArray();
    }

    /** 只截取屏幕上的一块（比例坐标 0~1），用于框选识别 */
    public byte[] grabRegion(float l, float t, float r, float b, int quality) throws Exception {
        return grabRegionMask(l, t, r, b, quality, null, null, null, null);
    }

    /** 截取区域并可选地把某块矩形（像素坐标）涂白，避免把悬浮面板本身拍进识别图。
     * maskX/maskY/maskW/maskH 为 null 时不涂白，等价于 grabRegion。 */
    public byte[] grabRegionMask(float l, float t, float r, float b, int quality,
                                 Integer maskX, Integer maskY, Integer maskW, Integer maskH) throws Exception {
        Bitmap full = grabBitmap();
        if (full == null) {
            throw new Exception("屏幕画面转换失败");
        }
        int w = full.getWidth();
        int h = full.getHeight();
        int x = clamp((int) (l * w), 0, w - 8);
        int y = clamp((int) (t * h), 0, h - 8);
        int ww = clamp((int) ((r - l) * w), 8, w - x);
        int hh = clamp((int) ((b - t) * h), 8, h - y);

        Bitmap crop = Bitmap.createBitmap(full, x, y, ww, hh);
        if (crop != full) {
            full.recycle();
        }

        // 把面板所在区域涂白（转成 crop 坐标系），面板本身不再拍进识别图
        if (maskX != null && maskY != null && maskW != null && maskH != null
                && maskW > 0 && maskH > 0) {
            int cx0 = maskX - x;
            int cy0 = maskY - y;
            int cx1 = cx0 + maskW;
            int cy1 = cy0 + maskH;
            if (cx0 < 0) cx0 = 0;
            if (cy0 < 0) cy0 = 0;
            if (cx1 > ww) cx1 = ww;
            if (cy1 > hh) cy1 = hh;
            if (cx0 < cx1 && cy0 < cy1) {
                android.graphics.Canvas c = new android.graphics.Canvas(crop);
                android.graphics.Paint p = new android.graphics.Paint();
                p.setColor(0xFFFFFFFF);
                p.setStyle(android.graphics.Paint.Style.FILL);
                c.drawRect(cx0, cy0, cx1, cy1, p);
            }
        }

        // 选区太大时再压一次，控制上传体积
        if (Math.max(crop.getWidth(), crop.getHeight()) > 900) {
            int tw = (int) (crop.getWidth() * 900.0 / Math.max(crop.getWidth(), crop.getHeight()));
            int th = (int) (crop.getHeight() * 900.0 / Math.max(crop.getWidth(), crop.getHeight()));
            Bitmap scaled = Bitmap.createScaledBitmap(crop, Math.max(8, tw), Math.max(8, th), true);
            if (scaled != crop) {
                crop.recycle();
            }
            crop = scaled;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            crop.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        } finally {
            crop.recycle();
        }
        return bos.toByteArray();
    }

    private static int clamp(int v, int lo, int hi) {
        if (v < lo) {
            return lo;
        }
        return v > hi ? hi : v;
    }

    private Bitmap toBitmap(Image image) {
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int rowPadding = rowStride - pixelStride * image.getWidth();
        int paddedWidth = image.getWidth() + (pixelStride > 0 ? rowPadding / pixelStride : 0);
        if (paddedWidth <= 0) {
            paddedWidth = image.getWidth();
        }
        Bitmap raw = Bitmap.createBitmap(paddedWidth, image.getHeight(), Bitmap.Config.ARGB_8888);
        buffer.rewind();
        raw.copyPixelsFromBuffer(buffer);
        Bitmap real = Bitmap.createBitmap(raw, 0, 0, image.getWidth(), image.getHeight());
        if (real != raw) {
            raw.recycle();
        }
        return real;
    }

    public void stop() {
        started = false;
        if (display != null) {
            try {
                display.release();
            } catch (Throwable ignored) {
            }
            display = null;
        }
        if (reader != null) {
            try {
                reader.close();
            } catch (Throwable ignored) {
            }
            reader = null;
        }
    }

    public void release() {
        stop();
        try {
            thread.quitSafely();
        } catch (Throwable ignored) {
        }
    }
}
