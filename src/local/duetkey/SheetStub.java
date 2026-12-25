package local.duetkey;

import android.accessibilityservice.AccessibilityService;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/**
 * 和 Duet 小窗一模一样的卡片，从底部缓缓升起。小V弹出后会从屏幕底部探出输入框和一个圆按钮，约 0.2 秒后才被关掉，
 * 卡片正好盖住它，也填上等 Duet 的约 0.9 秒。真的小窗在卡片后面弹好、位置重合后，卡片淡掉。
 *
 * 临时创建窗口要晚约 3 帧，小V会先露头，所以窗口一直备着，平时整个窗口全透明：不参与显示，也不接收触摸。
 * 窗口和动画都在自己的线程上：主线程那时正忙着启动中转页，放在一起卡片会停顿约 0.08 秒。
 */
final class SheetStub {
    /** 先快后慢：小V的圆按钮约 0.1 秒后到最高处（离底边约 60dp），那之前要盖过它。 */
    private static final long RISE_MS = 750;
    private static final float RISE_EASE = 1.6f;
    /** Duet 小窗约 0.6 秒后才完全停稳，早了文字会有重影。 */
    private static final long FADE_AFTER_MS = 640;
    private static final long FADE_MS = 160;
    /** Duet 没出来时收回去。 */
    private static final long SINK_MS = 250;

    /** 关闭：和升起对称，先慢后快地滑下去。 */
    private static final long SLIDE_MS = 480;
    private static final long CONNECT_MS = 3000;

    private final HandlerThread thread = new HandlerThread("sheet", Process.THREAD_PRIORITY_DISPLAY);
    private final Handler handler;
    private final AccessibilityService service;
    private final WindowManager windows;
    private final LayoutParams lp;
    private final FrameLayout root;
    private final View card;
    private final SheetFace face;
    private final float hiddenY;
    private boolean attached;
    private boolean sliding;
    private long shownAt;

    SheetStub(AccessibilityService service) {
        this.service = service;
        windows = service.getSystemService(WindowManager.class);
        float dp = service.getResources().getDisplayMetrics().density;
        int height = Math.round(SheetFace.HEIGHT_DP * dp);
        hiddenY = height;

        card = new View(service);
        face = new SheetFace(dp, service.getResources().getConfiguration().fontScale);
        card.setBackground(face);
        card.setTranslationY(hiddenY);
        root = new FrameLayout(service);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        lp = new LayoutParams(LayoutParams.MATCH_PARENT, height,
                LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_NOT_TOUCHABLE
                        | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        lp.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.windowAnimations = 0;
        lp.alpha = 0f;
        lp.setTitle("DuetKeySheetStub");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(this::attach);
    }

    void show() {
        handler.post(this::rise);
    }

    /** Duet 出来后调用。 */
    void handOver() {
        handler.post(this::fade);
    }

    /** Duet 没出来，或小窗已经关掉。 */
    void sink() {
        handler.post(this::lower);
    }

    /** Duet 正要关掉：盖住它，再整张滑下去。hungUp：是点 × 关的。 */
    void slideAway(boolean hungUp) {
        handler.post(() -> slide(hungUp ? SheetFace.HUNG_UP : SheetFace.CLOSING));
    }

    void hide() {
        handler.post(() -> {
            // 光先淡完时，别把还没滑完的卡片掐掉。
            if (!sliding) reset();
        });
    }

    void destroy() {
        handler.post(this::detach);
        thread.quitSafely();
    }

    // 以下都在 sheet 线程上。

    private void attach() {
        try {
            windows.addView(root, lp);
            attached = true;
        } catch (RuntimeException e) {
            Log.w(PowerMenuService.TAG, "sheet stub not added", e);
        }
    }

    private void rise() {
        // 横屏时小V和 Duet 的位置都不一样，不盖。
        if (service.getResources().getConfiguration().orientation != Configuration.ORIENTATION_PORTRAIT) return;
        sliding = false;
        card.animate().cancel();
        shownAt = SystemClock.uptimeMillis();
        face.setMode(SheetFace.OPENING, true);
        card.setAlpha(1f);
        card.setTranslationY(hiddenY);
        setWindowAlpha(1f);
        card.animate().translationY(0f).setStartDelay(0).setDuration(RISE_MS)
                .setInterpolator(new DecelerateInterpolator(RISE_EASE));
    }

    private void fade() {
        if (lp.alpha == 0f) return;
        card.animate().alpha(0f).setStartDelay(FADE_AFTER_MS).setDuration(FADE_MS).withEndAction(this::standBy);
    }

    /**
     * 小窗开着时卡片藏在屏幕外待命，窗口保持不透明：关闭时只要重画一帧就能盖上去。
     * 临时改窗口透明度要晚 2~3 帧，按“返回”时 Duet 已经消失，会闪一下。
     */
    private void standBy() {
        card.setTranslationY(hiddenY);
        card.setAlpha(1f);
        face.setMode(SheetFace.CLOSING, stillConnecting());
    }

    /** Duet 连上时不会通知别的应用，只能按时间估计。猜错了也只是顶边差 64 像素。 */
    private boolean stillConnecting() {
        return SystemClock.uptimeMillis() - shownAt < CONNECT_MS;
    }

    private void slide(int mode) {
        if (sliding || service.getResources().getConfiguration().orientation != Configuration.ORIENTATION_PORTRAIT) return;
        sliding = true;
        card.animate().cancel();
        face.setMode(mode, stillConnecting());
        card.setAlpha(1f);
        card.setTranslationY(0f);
        setWindowAlpha(1f);
        card.animate().translationY(hiddenY).setStartDelay(0).setDuration(SLIDE_MS)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 0.8f, 0.6f)).withEndAction(this::reset);
    }

    private void lower() {
        if (lp.alpha == 0f || sliding) return;
        card.animate().cancel();
        card.animate().translationY(hiddenY).setStartDelay(0).setDuration(SINK_MS)
                .setInterpolator(new AccelerateInterpolator()).withEndAction(this::reset);
    }

    private void reset() {
        sliding = false;
        card.animate().cancel();
        setWindowAlpha(0f);
        card.setTranslationY(hiddenY);
    }

    private void detach() {
        card.animate().cancel();
        if (attached) windows.removeViewImmediate(root);
        attached = false;
    }

    private void setWindowAlpha(float alpha) {
        if (!attached || lp.alpha == alpha) return;
        lp.alpha = alpha;
        windows.updateViewLayout(root, lp);
    }
}