package local.duetkey;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RuntimeShader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.animation.PathInterpolator;

/**
 * 炫彩光：沿屏幕边缘整圈柔和地亮起；Duet 小窗出来后收窄并慢慢呼吸，几秒后变细变淡。
 * 用的是无障碍服务自带的悬浮层，不需要悬浮窗权限；不接收触摸和按键，下面的应用照常能用。
 */
final class Cover {
    private static final long FADE_IN_MS = 100;
    private static final long GROW_MS = 700;
    private static final long NARROW_AFTER_MS = 300;
    private static final long NARROW_MS = 700;
    /** Duet 连上时不会通知别的应用，按平常约 7 秒估计。 */
    private static final long CALM_AFTER_MS = 7000;
    private static final long CALM_MS = 1500;
    private static final long FADE_OUT_MS = 450;
    /** Duet 一直没出来时，到时间一定撤掉。 */
    private static final long MAX_OPENING_MS = 6000;

    private final AccessibilityService service;
    private final WindowManager windows;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SheetStub stub;
    private LightView view;

    Cover(AccessibilityService service) {
        this.service = service;
        windows = service.getSystemService(WindowManager.class);
        stub = new SheetStub(service);
    }

    void show() {
        remove();
        stub.show();
        LayoutParams lp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_NOT_TOUCHABLE
                        | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.windowAnimations = 0;
        lp.setTitle("DuetKeyCover");

        LightView v;
        try {
            v = new LightView(service);
            windows.addView(v, lp);
        } catch (RuntimeException e) {
            Log.w(PowerMenuService.TAG, "cover not shown", e);
            return;
        }
        view = v;
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(FADE_IN_MS);
        handler.postDelayed(this::remove, MAX_OPENING_MS);
    }

    /** Duet 出来后调用：光先收窄、再变淡，留到收音结束。 */
    void settle() {
        stub.handOver();
        if (view == null) return;
        handler.removeCallbacksAndMessages(null);
        LightView v = view;
        handler.postDelayed(v::narrow, NARROW_AFTER_MS);
        handler.postDelayed(v::calmDown, CALM_AFTER_MS);
    }

    /** 小窗关闭：卡片接住它滑下去。光由 fadeAway 淡出。 */
    void slideAway(boolean hungUp) {
        stub.slideAway(hungUp);
    }

    void fadeAway() {
        stub.sink();
        LightView v = view;
        if (v == null) return;
        v.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction(() -> {
            if (v == view) remove();
        });
    }

    void destroy() {
        remove();
        stub.destroy();
    }

    void remove() {
        stub.hide();
        handler.removeCallbacksAndMessages(null);
        LightView v = view;
        view = null;
        if (v == null) return;
        v.animate().cancel();
        try {
            windows.removeViewImmediate(v);
        } catch (RuntimeException e) {
            Log.w(PowerMenuService.TAG, "cover already gone", e);
        }
    }

    private static final class LightView extends View {
        /** 收窄后不必满帧，约 30 帧更省电。 */
        private static final long SETTLED_FRAME_MS = 33;

        /**
         * 颜色按“沿边框走了多远”来分，所以四边和四角都均匀；亮度只看离屏幕边缘多远，
         * 圆角以外也是最亮，角落不会缺一块。
         */
        private static final String LIGHT = ""
                + "uniform float2 size;\n"
                + "uniform float corner;\n"    // 屏幕真实圆角
                + "uniform float dp;\n"
                + "uniform float time;\n"
                + "uniform float grow;\n"      // 0~1，整圈亮起的进度
                + "uniform float opening;\n"   // 1 = 正在打开，0 = 已收窄
                + "uniform float calm;\n"      // 0 = 呼吸，1 = 变细变淡
                + "const float HALF_PI = 1.5707963;\n"
                + "float3 pick(float i) {\n"
                + "  if (i < 0.5) return float3(0.27, 0.54, 1.00);\n"
                + "  if (i < 1.5) return float3(0.43, 0.40, 1.00);\n"
                + "  if (i < 2.5) return float3(0.68, 0.38, 1.00);\n"
                + "  return float3(0.96, 0.45, 0.76);\n"
                + "}\n"
                + "float3 palette(float u) {\n"
                + "  float x = fract(u) * 4.0;\n"
                + "  float i = floor(x);\n"
                + "  return mix(pick(i), pick(mod(i + 1.0, 4.0)), smoothstep(0.0, 1.0, x - i));\n"
                + "}\n"
                // 从左上角圆弧末端起，顺时针走到离 p 最近的边框点的距离，换算成 0~1。
                + "float around(float2 p, float r) {\n"
                + "  float w = size.x - 2.0 * r;\n"
                + "  float h = size.y - 2.0 * r;\n"
                + "  float arc = HALF_PI * r;\n"
                + "  float total = 2.0 * (w + h) + 4.0 * arc;\n"
                + "  bool left = p.x < r;\n"
                + "  bool right = p.x > size.x - r;\n"
                + "  bool top = p.y < r;\n"
                + "  bool bottom = p.y > size.y - r;\n"
                + "  float s;\n"
                + "  if (top && right) s = w + r * atan(p.x - size.x + r + 0.001, r - p.y);\n"
                + "  else if (bottom && right) s = w + arc + h + r * atan(p.y - size.y + r, p.x - size.x + r + 0.001);\n"
                + "  else if (bottom && left) s = 2.0 * w + 2.0 * arc + h + r * atan(r - p.x, p.y - size.y + r + 0.001);\n"
                + "  else if (top && left) s = 2.0 * (w + h) + 3.0 * arc + r * atan(r - p.y, r - p.x + 0.001);\n"
                + "  else {\n"
                + "    float dl = p.x;\n"
                + "    float dr = size.x - p.x;\n"
                + "    float dt = p.y;\n"
                + "    float db = size.y - p.y;\n"
                + "    float m = min(min(dl, dr), min(dt, db));\n"
                + "    if (m == dt) s = p.x - r;\n"
                + "    else if (m == dr) s = w + arc + p.y - r;\n"
                + "    else if (m == db) s = w + 2.0 * arc + h + size.x - r - p.x;\n"
                + "    else s = 2.0 * w + 3.0 * arc + h + size.y - r - p.y;\n"
                + "  }\n"
                + "  return s / total;\n"
                + "}\n"
                + "half4 main(float2 p) {\n"
                + "  float2 q = abs(p - size * 0.5) - (size * 0.5 - corner);\n"
                + "  float inside = corner - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);\n"
                + "  float e = max(inside, 0.0) / dp;\n"
                + "  if (e > 120.0) return half4(0.0);\n"
                + "  float r = max(corner, 60.0 * dp);\n"
                + "  float u = around(p, r);\n"
                + "  float wave = 1.0 + 0.08 * sin(6.2831853 * 3.0 * u - time * 1.5)\n"
                + "                   + 0.05 * sin(6.2831853 * 5.0 * u + time * 1.0);\n"
                + "  float breath = 1.0 + (1.0 - calm) * 0.16 * sin(time * 2.4);\n"
                + "  float width = wave * breath * mix(1.0, 0.72, calm) * mix(0.3, 1.0, grow);\n"
                + "  float line = 0.90 * exp(-e / (2.4 * width));\n"
                + "  float glow = mix(0.58, 0.42, calm) * exp(-e / (12.0 * width));\n"
                // 刚亮起时更宽更亮。弹出瞬间的黑框是系统的 AssistDisclosure 提示，画在最上层，光盖不住它。
                + "  float band = 0.35 * opening * exp(-e / (16.0 * mix(0.3, 1.0, grow)));\n"
                + "  float a = (1.0 - (1.0 - line) * (1.0 - glow) * (1.0 - band)) * grow;\n"
                + "  float3 c = mix(palette(u - time * 0.06), float3(1.0), 0.18 * line);\n"
                + "  return half4(half3(c * a), half(a));\n"
                + "}\n";

        private final RuntimeShader light = new RuntimeShader(LIGHT);
        private final Paint paint = new Paint();
        private final long start = SystemClock.uptimeMillis();
        private final ValueAnimator growing = ValueAnimator.ofFloat(0f, 1f);
        private ValueAnimator narrowing;
        private ValueAnimator calming;
        private float grow;
        private float opening = 1f;
        private float calm;

        LightView(AccessibilityService service) {
            super(service);
            light.setFloatUniform("dp", getResources().getDisplayMetrics().density);
            light.setFloatUniform("corner", 0f);
            paint.setShader(light);
            growing.setDuration(GROW_MS);
            growing.setInterpolator(new PathInterpolator(0.3f, 0f, 0.3f, 1f));
            growing.addUpdateListener(a -> grow = (float) a.getAnimatedValue());
        }

        void narrow() {
            narrowing = ValueAnimator.ofFloat(opening, 0f);
            narrowing.setDuration(NARROW_MS);
            narrowing.setInterpolator(new PathInterpolator(0.3f, 0f, 0.1f, 1f));
            narrowing.addUpdateListener(a -> opening = (float) a.getAnimatedValue());
            narrowing.start();
        }

        void calmDown() {
            calming = ValueAnimator.ofFloat(calm, 1f);
            calming.setDuration(CALM_MS);
            calming.addUpdateListener(a -> calm = (float) a.getAnimatedValue());
            calming.start();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            growing.start();
        }

        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets insets) {
            RoundedCorner c = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT);
            if (c != null) light.setFloatUniform("corner", c.getRadius());
            return super.onApplyWindowInsets(insets);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            light.setFloatUniform("size", w, h);
        }

        @Override
        protected void onDetachedFromWindow() {
            growing.cancel();
            if (narrowing != null) narrowing.cancel();
            if (calming != null) calming.cancel();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            light.setFloatUniform("time", (SystemClock.uptimeMillis() - start) / 1000f);
            light.setFloatUniform("grow", grow);
            light.setFloatUniform("opening", opening);
            light.setFloatUniform("calm", calm);
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);

            if (opening <= 0f) postInvalidateDelayed(SETTLED_FRAME_MS);
            else postInvalidateOnAnimation();
        }
    }
}