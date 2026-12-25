package local.duetkey;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

import java.util.List;

/**
 * 小V面板一弹出就关掉它，改为打开 Duet 自带的底部小窗，用户留在原来的画面。
 *
 * 实测按住电源键约 0.5 秒弹小V，约 2.5 秒才弹关机菜单，所以借小V触发才够快；
 * 关机菜单不处理，一直按住仍能关机。
 *
 * 1. 屏幕边缘亮起炫彩光；在面板下面启动透明的 TriggerActivity，再关面板，直到它拿到焦点
 *    （说明面板已让开）。这样多发的“返回”只会落在它上面，不影响用户正在用的应用。
 * 2. TriggerActivity 请系统唤出默认助手，也就是 Duet 的底部小窗。
 * 3. 收音期间光一直亮着，停止后消失。
 *
 * 类名沿用旧版：改名会让系统关掉用户已打开的无障碍权限。
 */
public class PowerMenuService extends AccessibilityService {
    static final String TAG = "DuetKey";

    private static final String ASSISTANT = "com.vivo.ai.copilot";
    /** 语音面板是悬浮窗，上报的是这个类名；小V自己的应用页面上报的是 Activity 名。 */
    private static final String PANEL_CLASS = "android.widget.FrameLayout";
    /** 同一次弹出会连发几个事件，这段时间内只算一次。 */
    private static final long SAME_PANEL_MS = 1500;
    private static final long RETRY_MS = 50;
    /** 面板约 0.16 秒后才拿到焦点，在那之前发“返回”没有用。 */
    private static final long FIRST_BACK_MS = 180;
    private static final long BACK_EVERY_MS = 150;
    private static final long BLOCKED_AFTER_MS = 700;
    private static final long GIVE_UP_MS = 2500;
    private static final long AUDIO_FOCUS_MS = 400;
    /** Duet 打开后这么久还没收音，就把光撤掉。 */
    private static final long NO_VOICE_MS = 4000;
    /** 切换耳机时收音会短暂中断，过一会儿还没恢复才算结束。 */
    private static final long END_CONFIRM_MS = 600;
    /** 点 × 后约 0.13 秒停止收音，约 0.6 秒缩成长条；要赶在中间关掉，又要躲过切换耳机时的短暂中断。 */
    private static final long HANG_UP_CONFIRM_MS = 250;
    /** 收到“返回”后 Duet 一帧就消失，要等卡片先盖上去（约 2~3 帧），不然会闪一下。 */
    private static final long CARD_READY_MS = 50;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastPanelAt = -SAME_PANEL_MS;
    private long nextBackAt;
    private Cover cover;
    private AudioManager audio;
    /** 中转页能启动时才立刻关面板；被系统拦下后置为 false，好让小V还能用。 */
    private boolean launchWorks = true;
    /** 由这里打开的 Duet 正在收音。 */
    private boolean listening;
    private boolean duetOpened;
    /** 小窗已经关掉，只等收音停下。 */
    private boolean duetClosed;

    /** 只能得知“有应用在用语音方式收音”，不知道是谁，也听不到内容；不需要权限。 */
    private final AudioManager.AudioRecordingCallback recordingCallback = new AudioManager.AudioRecordingCallback() {
        @Override
        public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
            if (hasVoice(configs)) {
                voiceStarted();
            } else if (listening && duetClosed) {
                endIfStillSilent();
            } else if (listening) {
                handler.postDelayed(PowerMenuService.this::closeDuetIfHungUp, HANG_UP_CONFIRM_MS);
                handler.postDelayed(PowerMenuService.this::endIfStillSilent, END_CONFIRM_MS);
            }
        }
    };

    /**
     * 供电脑测试：adb shell am broadcast -a local.duetkey.TEST。
     * 发送方要有 DUMP 权限，普通应用拿不到，只有 adb 能用。
     */
    private static final String TEST_ACTION = "local.duetkey.TEST";
    private static final String TEST_PERMISSION = "android.permission.DUMP";
    private final BroadcastReceiver testReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            lastPanelAt = SystemClock.elapsedRealtime();
            Log.i(TAG, "test");
            openDuet(lastPanelAt);
        }
    };

    @Override
    protected void onServiceConnected() {
        cover = new Cover(this);
        audio = getSystemService(AudioManager.class);
        audio.registerAudioRecordingCallback(recordingCallback, handler);
        TriggerActivity.onDuetOpening = this::onDuetOpening;
        TriggerActivity.onDuetClosed = this::onDuetClosed;
        allowKeyboard(true);
        registerReceiver(testReceiver, new IntentFilter(TEST_ACTION), TEST_PERMISSION, handler, RECEIVER_EXPORTED);
    }

    private boolean hasVoice() {
        return hasVoice(audio.getActiveRecordingConfigurations());
    }

    private static boolean hasVoice(List<AudioRecordingConfiguration> configs) {
        for (AudioRecordingConfiguration c : configs) {
            int source = c.getClientAudioSource();
            // Duet 两种都会用；小V用的是 MIC，不会混淆。
            if (source == MediaRecorder.AudioSource.VOICE_COMMUNICATION
                    || source == MediaRecorder.AudioSource.VOICE_RECOGNITION) return true;
        }
        return false;
    }

    private static CharSequence orEmpty(CharSequence s) {
        return s == null ? "" : s;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || !ASSISTANT.contentEquals(orEmpty(event.getPackageName()))
                || !PANEL_CLASS.contentEquals(orEmpty(event.getClassName()))) return;

        long now = SystemClock.elapsedRealtime();
        if (now - lastPanelAt < SAME_PANEL_MS) return;
        lastPanelAt = now;

        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard != null && keyguard.isKeyguardLocked()) {
            Log.i(TAG, "locked: ignore");
            return;
        }
        openDuet(now);
    }

    private void openDuet(long now) {
        // 小V开着“键盘输入”（为了不放它自己的光）时会叫出键盘，关掉它之前先不让键盘弹。
        allowKeyboard(false);

        boolean alreadyTalking = hasVoice();
        nextBackAt = now + FIRST_BACK_MS;
        listening = false;
        duetOpened = false;
        duetClosed = false;
        TriggerActivity.gotFocus = false;
        TriggerActivity.backUsed = false;
        handler.removeCallbacksAndMessages(null);
        Log.i(TAG, "assistant panel -> Duet, alreadyTalking=" + alreadyTalking);
        if (launchWorks) cover.show();
        try {
            startActivity(new Intent(this, TriggerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot start trigger", e);
            allowKeyboard(true);
            cover.fadeAway();
            return;
        }
        if (launchWorks) closeSystemDialogs();
        handler.postDelayed(this::closePanel, RETRY_MS);
        if (!alreadyTalking) takeAudioFocusBriefly();
    }

    /** 小V关掉后还会占着麦克风几秒。短暂拿走音频焦点，请它停止收音。 */
    private void takeAudioFocusBriefly() {
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setOnAudioFocusChangeListener(change -> { }, handler)
                .build();
        audio.requestAudioFocus(request);
        handler.postDelayed(() -> audio.abandonAudioFocusRequest(request), AUDIO_FOCUS_MS);
    }

    private void closePanel() {
        long now = SystemClock.elapsedRealtime();
        long elapsed = now - lastPanelAt;
        if (TriggerActivity.gotFocus) {
            launchWorks = true;
            allowKeyboard(true);
            Log.i(TAG, "panel closed by " + elapsed + "ms, backUsed=" + TriggerActivity.backUsed);
            return;
        }
        if (!TriggerActivity.alive) {
            if (elapsed < BLOCKED_AFTER_MS) {
                handler.postDelayed(this::closePanel, RETRY_MS);
            } else {
                // 被系统拦下（没有“后台弹出界面”权限）：不乱发“返回”。
                launchWorks = false;
                allowKeyboard(true);
                Log.w(TAG, "trigger activity blocked: allow background pop-ups");
                cover.fadeAway();
            }
            return;
        }
        if (elapsed > GIVE_UP_MS) {
            Log.w(TAG, "panel did not close");
            allowKeyboard(true);
            TriggerActivity.cancel();
            cover.fadeAway();
            return;
        }
        // “关闭弹窗”没有副作用，每次都发；不够时再补“返回”。
        closeSystemDialogs();
        if (now >= nextBackAt) {
            nextBackAt = now + BACK_EVERY_MS;
            TriggerActivity.backUsed = true;
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
        handler.postDelayed(this::closePanel, RETRY_MS);
    }

    /** 服务断开时系统也会自动恢复，不会一直弹不出键盘。 */
    private void allowKeyboard(boolean allow) {
        getSoftKeyboardController().setShowMode(allow ? SHOW_MODE_AUTO : SHOW_MODE_HIDDEN);
    }

    private void onDuetOpening() {
        duetOpened = true;
        cover.settle();
        if (hasVoice()) {
            voiceStarted();
            return;
        }
        handler.postDelayed(() -> {
            if (listening || !duetOpened) return;
            Log.i(TAG, "Duet is not listening");
            cover.fadeAway();
        }, NO_VOICE_MS);
    }

    private void voiceStarted() {
        if (!duetOpened || listening) return;
        listening = true;
        Log.i(TAG, "listening after " + (SystemClock.elapsedRealtime() - lastPanelAt) + "ms");
    }

    /**
     * 点 × 时，Duet 先挂断，再缩成底部的长条，停一下才消失。挂断后替用户按一次“返回”，它就整张直接淡掉。
     * 静音和打字都不会停止收音，所以小窗还开着、收音却停了，就是点了 ×。
     * 中转页还垫在下面，多出来的“返回”只会落在它上面。
     */
    private void closeDuetIfHungUp() {
        if (!listening || hasVoice() || !TriggerActivity.underDuet) return;
        Log.i(TAG, "hung up: close Duet");
        cover.slideAway(true);
        handler.postDelayed(() -> {
            if (TriggerActivity.underDuet) performGlobalAction(GLOBAL_ACTION_BACK);
        }, CARD_READY_MS);
        endIfStillSilent();
    }

    /** 点 × 的话卡片已经在滑了，再调用不会重来。 */
    private void onDuetClosed() {
        duetClosed = true;
        cover.slideAway(false);
        if (!hasVoice()) endIfStillSilent();
    }

    private void endIfStillSilent() {
        if (!listening || hasVoice()) return;
        Log.i(TAG, "voice ended");
        listening = false;
        duetOpened = false;
        cover.fadeAway();
    }

    @SuppressWarnings("deprecation")
    private void closeSystemDialogs() {
        try {
            sendBroadcast(new Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS));
        } catch (RuntimeException e) {
            Log.w(TAG, "close dialogs refused", e);
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        TriggerActivity.onDuetOpening = null;
        TriggerActivity.onDuetClosed = null;
        if (audio != null) {
            audio.unregisterAudioRecordingCallback(recordingCallback);
            unregisterReceiver(testReceiver);
        }
        if (cover != null) cover.destroy();
        super.onDestroy();
    }
}
