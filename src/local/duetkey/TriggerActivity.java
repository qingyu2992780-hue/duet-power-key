package local.duetkey;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

/**
 * 透明中转页。拿到焦点（小V面板已让开）后依次尝试，前一个没反应才用下一个：
 * 1. 请系统唤出默认助手，即 Duet 的底部小窗（Duet 要有“后台弹出界面”权限）；
 * 2. 点 Duet 的“语音对话”小组件，全屏进语音；
 * 3. 打开 Duet 应用。
 *
 * Duet 打开后它继续垫在小窗下面：小窗要是直接关回桌面，桌面会放一段“缩回图标”的动画。
 * 小窗关掉、它重新露出来时，或者用户切到别处时，它就结束自己。
 */
public class TriggerActivity extends Activity {
    private static final String DUET = "com.anthropic.aibo";
    /** 只有发过“返回”才需要等它落地，免得把刚弹出的 Duet 关掉。 */
    private static final long SETTLE_AFTER_BACK_MS = 40;
    private static final long CHECK_DELAY_MS = 900;
    /** 从 Duet 盖上来算起：小窗约 0.4 秒后不再透明，缝在 0.42~0.6 秒之间。太早垫会透出一块色带。 */
    private static final long SEAM_FROM_MS = 340;
    private static final long SEAM_UNTIL_MS = 900;
    /** Duet 浅色主题的小窗颜色。它的主题是自己设的，不跟随系统的深色模式；改成深色主题的话这里要跟着改。 */
    static final int SHEET_COLOR = 0xFFF9F9F7;
    /** 缝在离屏幕底边约 60dp 处，上下多盖一些。 */
    private static final int BACKING_BOTTOM_DP = 40;
    private static final int BACKING_DP = 60;
    /** 系统约定的唤起方式编号：长按电源键。 */
    private static final int POWER_BUTTON_LONG_PRESS = 6;

    /** 供同进程的 PowerMenuService 读写，都只在主线程。 */
    static boolean alive;
    static boolean gotFocus;
    static boolean backUsed;
    /** 正垫在小窗下面。alive 在退场后还会留一会儿，不能用来判断这个。 */
    static boolean underDuet;
    /** Duet 盖上来时调用一次。 */
    static Runnable onDuetOpening;
    /** 小窗关掉、这里重新露出来时调用一次。 */
    static Runnable onDuetClosed;
    private static WeakReference<TriggerActivity> current = new WeakReference<>(null);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private VoiceWidget voice;
    private boolean reported;
    private boolean leaving;
    /** 小窗没出来，改用了全屏的办法：关闭时没有卡片可滑。 */
    private boolean fallback;
    private FrameLayout root;
    private View backing;

    static void cancel() {
        TriggerActivity a = current.get();
        if (a != null) a.finish();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = new WeakReference<>(this);
        alive = true;
        gotFocus = false;

        root = new FrameLayout(this);
        setContentView(root);
        voice = new VoiceWidget(this);
        voice.attach(root);
    }

    /** 小窗还开着时又长按了一次：从头来过。 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        hideBacking();
        underDuet = false;
        fallback = false;
        reported = false;
        leaving = false;
        gotFocus = false;
    }

    /**
     * 小窗关掉、这里重新露出来时退场。先退到后面再结束：直接结束的话，桌面和壁纸会一起缩小再弹回来，
     * 时间长近一倍。桌面自己仍会轻轻弹一下；想完全避开得先知道下面是不是桌面，普通应用查不到。
     */
    private void leave() {
        if (leaving) return;
        leaving = true;
        underDuet = false;
        hideBacking();
        Log.i(PowerMenuService.TAG, "leaving");
        if (onDuetClosed != null && !fallback) onDuetClosed.run();
        moveTaskToBack(true);
        finish();
    }

    /**
     * 小窗弹到最高处时，输入栏上方会裂开 1 像素的缝，约 0.1 秒，透出后面的画面，看着像一条细黑线。
     * 趁那时在小窗后面垫一块同色的底；小窗比这块底大，平时看不到它。
     */
    private void showBacking() {
        float dp = getResources().getDisplayMetrics().density;
        backing = new View(this);
        backing.setBackgroundColor(SHEET_COLOR);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.round(BACKING_DP * dp), Gravity.BOTTOM);
        lp.bottomMargin = Math.round(BACKING_BOTTOM_DP * dp);
        root.addView(backing, lp);
    }

    private void hideBacking() {
        handler.removeCallbacksAndMessages(null);
        if (backing != null) root.removeView(backing);
        backing = null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (reported) leave();
    }

    @Override
    protected void onStop() {
        super.onStop();
        underDuet = false;
        if (reported) finish();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && reported) {
            leave();
        } else if (hasFocus && !gotFocus) {
            gotFocus = true;
            // post：等首次布局完成，小组件的点击事件才就绪。
            handler.postDelayed(this::requestAssistant, backUsed ? SETTLE_AFTER_BACK_MS : 0);
        } else if (!hasFocus && gotFocus && !reported) {
            reported = true;
            underDuet = true;
            Log.i(PowerMenuService.TAG, "Duet opening");
            if (onDuetOpening != null) onDuetOpening.run();
            handler.removeCallbacksAndMessages(null);
            handler.postDelayed(this::showBacking, SEAM_FROM_MS);
            handler.postDelayed(this::hideBacking, SEAM_UNTIL_MS);
        }
    }

    /** 走到这里说明小窗没出来；出来了的话，焦点变化时已取消后续步骤。 */
    private void clickWidget() {
        fallback = true;
        boolean clicked = false;
        try {
            clicked = voice.click();
        } catch (RuntimeException e) {
            Log.w(PowerMenuService.TAG, "voice widget click failed", e);
        }
        Log.i(PowerMenuService.TAG, "voice widget clicked=" + clicked);
        if (clicked) {
            handler.postDelayed(this::openApp, CHECK_DELAY_MS);
        } else {
            openApp();
        }
    }

    /**
     * 和系统“助手键”走同一个入口。showAssist() 虽然公开，但 Duet 收到后只打开主界面；
     * launchAssist 不在公开接口里，系统升级后可能失效，失效时改用小组件。
     */
    private void requestAssistant() {
        boolean requested = false;
        try {
            Bundle args = new Bundle();
            args.putInt("invocation_type", POWER_BUTTON_LONG_PRESS);
            args.putLong(Intent.EXTRA_TIME, SystemClock.uptimeMillis());
            SearchManager search = getSystemService(SearchManager.class);
            SearchManager.class.getMethod("launchAssist", Bundle.class).invoke(search, args);
            requested = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(PowerMenuService.TAG, "launchAssist failed", e);
        }
        Log.i(PowerMenuService.TAG, "assistant requested=" + requested);
        if (requested) {
            handler.postDelayed(this::clickWidget, CHECK_DELAY_MS);
        } else {
            clickWidget();
        }
    }

    private void openApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(DUET);
        if (launch != null) {
            Log.i(PowerMenuService.TAG, "opening Duet app");
            startActivity(launch);
        } else {
            Log.w(PowerMenuService.TAG, "Duet is not installed");
            finish();
        }
    }

    /** 多发的“返回”到这里为止。 */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
    }

    @Override
    @SuppressWarnings("deprecation")
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        voice.detach();
        if (current.get() == this) {
            alive = false;
            underDuet = false;
            current.clear();
        }
        super.onDestroy();
    }
}
