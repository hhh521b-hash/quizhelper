package com.study.quizhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * 全屏框选层：拖动画出题目所在区域，点「识别选区」只截这一块。
 * 选区小 → 图片小 → 上传快、识别快，也不会把别的题混进来。
 */
public class SelectionOverlay {

    public interface OnDone {
        void onRegion(float l, float t, float r, float b);

        void onCancel();
    }

    private final Context ctx;
    private final WindowManager wm;
    private FrameLayout root;
    private OnDone cb;

    public SelectionOverlay(Context ctx, WindowManager wm) {
        this.ctx = ctx;
        this.wm = wm;
    }

    public boolean isShowing() {
        return root != null;
    }

    public void show(final OnDone callback) {
        cb = callback;
        final RectView view = new RectView(ctx);

        root = new FrameLayout(ctx);
        root.addView(view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);

        Button ok = new Button(ctx);
        ok.setText("识别选区");
        ok.setTextSize(13);
        Button cancel = new Button(ctx);
        cancel.setText("取消");
        cancel.setTextSize(13);

        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(dp(118), dp(44));
        p1.rightMargin = dp(10);
        bar.addView(ok, p1);
        bar.addView(cancel, new LinearLayout.LayoutParams(dp(76), dp(44)));

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        barLp.bottomMargin = dp(110);
        root.addView(bar, barLp);

        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                RectF r = view.getRect();
                if (r == null || r.width() < dp(60) || r.height() < dp(40)) {
                    view.hint("框太小了，重新拖一个比这大点的框");
                    return;
                }
                float l = clamp(r.left / view.getWidth());
                float t = clamp(r.top / view.getHeight());
                float rr = clamp(r.right / view.getWidth());
                float b = clamp(r.bottom / view.getHeight());
                dismiss();
                if (cb != null) {
                    cb.onRegion(l, t, rr, b);
                }
            }
        });

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
                if (cb != null) {
                    cb.onCancel();
                }
            }
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(root, lp);
        } catch (Throwable t) {
            root = null;
        }
    }

    public void dismiss() {
        if (root == null) {
            return;
        }
        try {
            wm.removeView(root);
        } catch (Throwable ignored) {
        }
        root = null;
    }

    private static float clamp(float v) {
        if (v < 0) {
            return 0;
        }
        return v > 1 ? 1 : v;
    }

    private int dp(int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 自绘遮罩：只把选区外面涂黑，选区保持透明能看清题目 */
    private class RectView extends View {

        private final Paint mask = new Paint();
        private final Paint frame = new Paint();
        private final Paint text = new Paint();
        private float x0, y0, x1, y1;
        private boolean touching;
        private boolean hasRect;
        private String tip = "按住拖出一个框，只框题目那几行";

        RectView(Context c) {
            super(c);
            mask.setColor(0x99000000);
            mask.setStyle(Paint.Style.FILL);
            frame.setColor(0xFFFFFFFF);
            frame.setStrokeWidth(dp(2));
            frame.setStyle(Paint.Style.STROKE);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(dp(13));
            text.setAntiAlias(true);
            setBackgroundColor(Color.TRANSPARENT);
        }

        void hint(String s) {
            tip = s;
            invalidate();
        }

        RectF getRect() {
            if (!hasRect) {
                return null;
            }
            return new RectF(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1));
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            if (!touching && !hasRect) {
                c.drawRect(0, 0, w, h, mask);
                c.drawText(tip, dp(24), h / 2f, text);
                return;
            }
            float l = Math.min(x0, x1);
            float r = Math.max(x0, x1);
            float t = Math.min(y0, y1);
            float b = Math.max(y0, y1);
            c.drawRect(0, 0, w, t, mask);
            c.drawRect(0, b, w, h, mask);
            c.drawRect(0, t, l, b, mask);
            c.drawRect(r, t, w, b, mask);
            c.drawRect(l, t, r, b, frame);
            float ty = t - dp(10);
            if (ty < dp(16)) {
                ty = b + dp(18);
            }
            c.drawText((int) (r - l) + " × " + (int) (b - t), l + dp(4), ty, text);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getX();
                    y0 = e.getY();
                    x1 = x0;
                    y1 = y0;
                    touching = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    x1 = e.getX();
                    y1 = e.getY();
                    hasRect = Math.abs(x1 - x0) > dp(20) && Math.abs(y1 - y0) > dp(20);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    x1 = e.getX();
                    y1 = e.getY();
                    touching = false;
                    hasRect = Math.abs(x1 - x0) > dp(20) && Math.abs(y1 - y0) > dp(20);
                    invalidate();
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }
    }
}
