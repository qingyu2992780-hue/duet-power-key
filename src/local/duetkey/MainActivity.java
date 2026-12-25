package local.duetkey;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 说明和三个按钮：开无障碍、开直接语音、测试。 */
public class MainActivity extends Activity {
    private VoiceWidget voice;
    private Button voiceButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        voice = new VoiceWidget(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(pad, pad, pad, pad);

        TextView text = new TextView(this);
        text.setTextSize(17);
        text.setText("长按电源键 → 弹出 Claude Duet 小窗，直接说话\n\n"
                + "收起小窗接着聊：沿屏幕最下方的横条往右滑（在桌面时往上滑），光会一直亮着。\n结束：点小窗里的 ×、按“返回”或点小窗外面；收起后下拉通知栏点“挂断”。\n"
                + "想关机：一直按住约 2.5 秒，会出现关机菜单。\n"
                + "锁屏时不起作用，长按出来的仍是小V。\n\n"
                + "停用：关掉无障碍里的“Duet 电源键”，或直接卸载。\n");
        root.addView(text);

        addButton(root, "1. 去打开无障碍权限", () ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        voiceButton = addButton(root, "", this::setUpVoice);
        addButton(root, "3. 测试打开 Duet", () ->
                startActivity(new Intent(this, TriggerActivity.class)));

        setContentView(root);
    }

    private Button addButton(LinearLayout root, String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
        return b;
    }

    private void setUpVoice() {
        if (!voice.setUp(this)) {
            Toast.makeText(this, "没找到 Duet 的“语音对话”小组件", Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        voiceButton.setText(voice.isReady() ? "2. 直接语音：已开启" : "2. 开启直接语音");
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VoiceWidget.REQUEST_BIND) {
            voice.onBindResult(resultCode, data);
            refresh();
        }
    }
}
