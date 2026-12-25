package local.duetkey;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * 照着 Duet 小窗画的样子，尺寸按原图逐像素量的（浅色主题）。只是一张画，按钮点不到。
 * 出现时画“正在连接”那一刻；关闭时画连上以后的样子，少了那行字，所以矮一截。
 */
final class SheetFace extends Drawable {
    static final float HEIGHT_DP = 638 / 3.5f;

    /** 出现时。 */
    static final int OPENING = 0;
    /** 按返回、点外面等方式关闭时：输入栏还是通话中的样子。 */
    static final int CLOSING = 1;
    /** 点 × 后：输入栏已经变回打字的样子，圆正在淡去。 */
    static final int HUNG_UP = 2;
    private static final float CONNECTED_TOP = 64 / 3.5f;
    private static final int WAVE_DOTS = 15;

    private static final float CORNER = 28f;
    /** 上半部分有一圈极细的描边，到输入栏上方为止。 */
    private static final float OUTLINE_BOTTOM = 428 / 3.5f;
    private static final int OUTLINE_COLOR = 0xFFEDEDEB;

    private static final float BAR_RADIUS = 26f;
    private static final float FIELD_CORNER = 25f;
    private static final float BAR_Y = HEIGHT_DP - BAR_RADIUS;
    private static final int BAR_OUTLINE_COLOR = 0xFFE6E6E6;
    private static final int BAR_SHADOW_COLOR = 0x14000000;

    private static final float ORB_Y = 255 / 3.5f;
    private static final float ORB_RADIUS = 80 / 3.5f;
    private static final int ORB_COLOR = 0xFFEBC9B7;
    private static final int INK = 0xFF0B0B0B;
    private static final int LABEL_COLOR = 0xFF52514E;
    /** Duet 刚弹好时圆上是一条横线，随后才变成圆点和声波。 */
    private static final float WAVE_HALF = 155 / 3.5f;
    private static final float WAVE_WIDTH = 9.5f / 3.5f;
    /** 省略号自己画：系统会按中文习惯把它放在字的中间，Duet 的在底部。 */
    private static final float[] ELLIPSIS_X = {75 / 3.5f, 90 / 3.5f, 105.5f / 3.5f};
    private static final float ELLIPSIS_Y = 101.5f / 3.5f;
    private static final float ELLIPSIS_RADIUS = 2.8f / 3.5f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path sheet = new Path();
    private final RectF rect = new RectF();
    private final float density;
    private final float fontScale;
    private int mode = OPENING;
    private boolean tall = true;

    SheetFace(float density, float fontScale) {
        this.density = density;
        this.fontScale = fontScale;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        shadowed.setColor(0xFFFFFFFF);
    }

    /** tall：还显示着“正在连接”，小窗高一截。 */
    void setMode(int mode, boolean tall) {
        if (this.mode == mode && this.tall == tall) return;
        this.mode = mode;
        this.tall = tall;
        invalidateSelf();
    }

    /** 只有离线比对（face-test）用；应用里用系统默认字体。 */
    void setTypeface(android.graphics.Typeface typeface) {
        text.setTypeface(typeface);
    }

    @Override
    public void draw(Canvas canvas) {
        float w = getBounds().width() / density;
        float mid = w / 2f;
        float hair = 1f / density;
        canvas.save();
        canvas.scale(density, density);

        float top = tall ? 0f : CONNECTED_TOP;
        sheet.reset();
        rect.set(0, top, w, HEIGHT_DP);
        sheet.addRoundRect(rect, new float[] {CORNER, CORNER, CORNER, CORNER, 0, 0, 0, 0}, Path.Direction.CW);
        fill.setColor(TriggerActivity.SHEET_COLOR);
        canvas.drawPath(sheet, fill);

        canvas.save();
        canvas.clipRect(0, top, w, OUTLINE_BOTTOM);
        line.setStrokeWidth(hair);
        line.setColor(OUTLINE_COLOR);
        rect.set(hair / 2, top + hair / 2, w - hair / 2, HEIGHT_DP + CORNER);
        canvas.drawRoundRect(rect, CORNER, CORNER, line);
        canvas.restore();

        if (mode == OPENING) drawOpening(canvas, mid);
        else drawDots(canvas, mid);
        if (mode == HUNG_UP) drawTypingBar(canvas, w, hair);
        else drawCallBar(canvas, w, hair);
        canvas.restore();
    }

    private void drawOpening(Canvas canvas, float mid) {
        text.setTextSize(13f * fontScale);
        text.setColor(LABEL_COLOR);
        canvas.drawText("正在连接", mid - 112.25f / 3.5f, 104 / 3.5f, text);
        fill.setColor(LABEL_COLOR);
        for (float x : ELLIPSIS_X) canvas.drawCircle(mid + x, ELLIPSIS_Y, ELLIPSIS_RADIUS, fill);

        fill.setColor(ORB_COLOR);
        canvas.drawCircle(mid, ORB_Y, ORB_RADIUS, fill);
        line.setColor(INK);
        line.setStrokeWidth(WAVE_WIDTH);
        canvas.drawLine(mid - WAVE_HALF, ORB_Y, mid + WAVE_HALF, ORB_Y, line);
    }

    /** 没有声音时，圆上是一排圆点。 */
    private void drawDots(Canvas canvas, float mid) {
        boolean fading = mode == HUNG_UP;
        fill.setColor(fading ? 0xFFF5EBE7 : ORB_COLOR);
        canvas.drawCircle(mid, ORB_Y, ORB_RADIUS, fill);
        fill.setColor(fading ? 0xFFC9C6C4 : INK);
        float gap = (fading ? 17f : 20.2f) / 3.5f;
        for (int i = 0; i < WAVE_DOTS; i++) {
            canvas.drawCircle(mid + (i - WAVE_DOTS / 2) * gap, ORB_Y, 5.8f / 3.5f, fill);
        }
    }

    private void drawCallBar(Canvas canvas, float w, float hair) {
        float closeX = w - 147 / 3.5f;
        float micX = closeX - 60f;
        pill(canvas, 16f, micX - BAR_RADIUS - 8f, FIELD_CORNER, hair);
        pill(canvas, micX - BAR_RADIUS, micX + BAR_RADIUS, BAR_RADIUS, hair);
        pill(canvas, closeX - BAR_RADIUS, closeX + BAR_RADIUS, BAR_RADIUS, hair);

        line.setColor(mode == OPENING ? 0xFFAAAAAA : INK);
        line.setStrokeWidth(1.4f);
        float plusX = 42f;
        canvas.drawLine(plusX - 7.8f, BAR_Y, plusX + 7.8f, BAR_Y, line);
        canvas.drawLine(plusX, BAR_Y - 7.8f, plusX, BAR_Y + 7.8f, line);

        text.setTextSize(17f * fontScale);
        text.setColor(0xFF878781);
        canvas.drawText("消息", 76f, 569 / 3.5f, text);

        line.setColor(INK);
        line.setStrokeWidth(1.2f);
        // 麦克风：话筒、托弧、支杆。
        rect.set(micX - 3.4f, BAR_Y - 7.4f, micX + 3.4f, BAR_Y + 1.7f);
        canvas.drawRoundRect(rect, 3.4f, 3.4f, line);
        rect.set(micX - 6.4f, BAR_Y - 7.8f, micX + 6.4f, BAR_Y + 5f);
        canvas.drawArc(rect, 0f, 180f, false, line);
        canvas.drawLine(micX, BAR_Y + 5f, micX, BAR_Y + 7.1f, line);

        canvas.drawLine(closeX - 5.3f, BAR_Y - 5.3f, closeX + 5.3f, BAR_Y + 5.3f, line);
        canvas.drawLine(closeX - 5.3f, BAR_Y + 5.3f, closeX + 5.3f, BAR_Y - 5.3f, line);
    }

    private void drawTypingBar(Canvas canvas, float w, float hair) {
        pill(canvas, 16f, w - 16f, FIELD_CORNER, hair);
        line.setColor(INK);
        line.setStrokeWidth(1.4f);
        float plusX = 42f;
        canvas.drawLine(plusX - 7.8f, BAR_Y, plusX + 7.8f, BAR_Y, line);
        canvas.drawLine(plusX, BAR_Y - 7.8f, plusX, BAR_Y + 7.8f, line);

        text.setTextSize(17f * fontScale);
        text.setColor(0xFF878781);
        canvas.drawText("给 Claude Duet 发消息", 76f, 569 / 3.5f, text);

        float micX = w - 86f;
        rect.set(micX - 4.3f, BAR_Y - 9.4f, micX + 4.3f, BAR_Y + 2.2f);
        canvas.drawRoundRect(rect, 4.3f, 4.3f, line);
        rect.set(micX - 8.4f, BAR_Y - 11f, micX + 8.4f, BAR_Y + 5.8f);
        canvas.drawArc(rect, 0f, 180f, false, line);
        canvas.drawLine(micX, BAR_Y + 5.8f, micX, BAR_Y + 8.8f, line);

        float buttonX = w - 147 / 3.5f;
        fill.setColor(INK);
        canvas.drawCircle(buttonX, BAR_Y, 18f, fill);
        line.setColor(0xFFFFFFFF);
        for (int i = -2; i <= 2; i++) {
            float half = (i == 0 ? 22f : Math.abs(i) == 1 ? 9f : 1.5f) / 3.5f;
            float x = buttonX + i * 12f / 3.5f;
            canvas.drawLine(x, BAR_Y - half, x, BAR_Y + half, line);
        }
    }

    private void pill(Canvas canvas, float left, float right, float corner, float hair) {
        rect.set(left, BAR_Y - BAR_RADIUS, right, BAR_Y + BAR_RADIUS);
        shadowed.setShadowLayer(3.5f, 0f, 4f, BAR_SHADOW_COLOR);
        canvas.drawRoundRect(rect, corner, corner, shadowed);
        rect.inset(hair / 2, hair / 2);
        line.setStrokeWidth(hair);
        line.setColor(BAR_OUTLINE_COLOR);
        canvas.drawRoundRect(rect, corner, corner, line);
    }

    /** 淡入淡出由外面的 View 做，这两项用不到。 */
    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}