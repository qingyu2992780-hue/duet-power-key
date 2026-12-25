package local.duetkey;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

/**
 * Duet 的语音页不对外开放，但它自带“语音对话”小组件。
 * 这里像桌面一样托管这个小组件，再替用户点它。需要用户在系统弹窗里同意一次。
 */
final class VoiceWidget {
    static final int REQUEST_BIND = 1;

    private static final String DUET = "com.anthropic.aibo";
    private static final String PROVIDER_SUFFIX = ".AiboConverseWidget";
    private static final int HOST_ID = 1;
    private static final String KEY_ID = "voice_widget_id";

    private final Context context;
    private final AppWidgetManager manager;
    private final AppWidgetHost host;
    private AppWidgetHostView view;

    VoiceWidget(Context context) {
        this.context = context;
        manager = AppWidgetManager.getInstance(context);
        host = new AppWidgetHost(context, HOST_ID);
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences("duetkey", Context.MODE_PRIVATE);
    }

    private AppWidgetProviderInfo findProvider() {
        for (AppWidgetProviderInfo info : manager.getInstalledProvidersForPackage(DUET, null)) {
            if (info.provider.getClassName().endsWith(PROVIDER_SUFFIX)) return info;
        }
        return null;
    }

    /** 已绑定且仍有效时返回小组件信息，否则返回 null。 */
    private AppWidgetProviderInfo boundInfo() {
        int id = prefs().getInt(KEY_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        return id == AppWidgetManager.INVALID_APPWIDGET_ID ? null : manager.getAppWidgetInfo(id);
    }

    boolean isReady() {
        return boundInfo() != null;
    }

    /** 申请绑定。返回 false 表示这台手机上的 Duet 没有这个小组件。 */
    boolean setUp(Activity activity) {
        if (isReady()) return true;
        AppWidgetProviderInfo info = findProvider();
        if (info == null) return false;
        host.deleteHost();
        int id = host.allocateAppWidgetId();
        if (manager.bindAppWidgetIdIfAllowed(id, info.provider)) {
            onBound(id);
        } else {
            activity.startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider), REQUEST_BIND);
        }
        return true;
    }

    void onBindResult(int resultCode, Intent data) {
        int id = data == null ? AppWidgetManager.INVALID_APPWIDGET_ID
                : data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if (resultCode == Activity.RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            onBound(id);
        } else {
            host.deleteHost();
        }
    }

    private void onBound(int id) {
        prefs().edit().putInt(KEY_ID, id).apply();
        Log.i(PowerMenuService.TAG, "voice widget bound");
    }

    /** 把小组件放进看不见的容器里，提前准备好。 */
    void attach(ViewGroup parent) {
        AppWidgetProviderInfo info = boundInfo();
        if (info == null) return;
        try {
            host.startListening();
            int id = prefs().getInt(KEY_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            view = host.createView(context, id, info);
            view.setAlpha(0f);
            parent.addView(view, new ViewGroup.LayoutParams(
                    Math.max(info.minWidth, 1), Math.max(info.minHeight, 1)));
        } catch (RuntimeException e) {
            Log.w(PowerMenuService.TAG, "voice widget unavailable", e);
            view = null;
        }
    }

    void detach() {
        view = null;
        try {
            host.stopListening();
        } catch (RuntimeException e) {
            Log.w(PowerMenuService.TAG, "stopListening failed", e);
        }
    }

    /** 点一下小组件。返回 false 表示没有可点的内容，应改用别的方式。 */
    boolean click() {
        View target = view == null ? null : findClickable(view);
        return target != null && target.performClick();
    }

    private static View findClickable(View v) {
        if (v.hasOnClickListeners()) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findClickable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
