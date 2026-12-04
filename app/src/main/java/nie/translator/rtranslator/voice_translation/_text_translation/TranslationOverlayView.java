package nie.translator.rtranslator.voice_translation._text_translation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * Draws a photo fitted inside the view and covers each recognized line with its translation.
 */
public class TranslationOverlayView extends View {
    private Bitmap bitmap;
    private List<ImageTextRecognizer.TextLine> lines = Collections.emptyList();
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    public TranslationOverlayView(Context context) {
        super(context);
        init();
    }

    public TranslationOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public TranslationOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        cardPaint.setColor(Color.argb(235, 255, 255, 255));
        textPaint.setColor(Color.BLACK);
    }

    public void setPicture(Bitmap bitmap, List<ImageTextRecognizer.TextLine> lines) {
        this.bitmap = bitmap;
        this.lines = lines == null ? Collections.emptyList() : lines;
        invalidate();
    }

    public void refresh() {
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) {
            return;
        }
        float scale = Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
        float drawnWidth = bitmap.getWidth() * scale;
        float drawnHeight = bitmap.getHeight() * scale;
        float left = (getWidth() - drawnWidth) / 2f;
        float top = (getHeight() - drawnHeight) / 2f;
        canvas.drawBitmap(bitmap, null, new RectF(left, top, left + drawnWidth, top + drawnHeight), null);
        for (ImageTextRecognizer.TextLine line : lines) {
            RectF card = new RectF(
                    left + line.bounds.left * scale,
                    top + line.bounds.top * scale,
                    left + line.bounds.right * scale,
                    top + line.bounds.bottom * scale);
            card.inset(-4f, -2f);
            String label = line.translation == null ? line.text : line.translation;
            canvas.drawRoundRect(card, 8f, 8f, cardPaint);
            drawFittedText(canvas, label, card);
        }
    }

    private void drawFittedText(Canvas canvas, String text, RectF card) {
        int width = Math.max(1, (int) (card.width() - 8f));
        float textSize = Math.max(12f, card.height() * 0.65f);
        StaticLayout layout = null;
        for (int attempt = 0; attempt < 8; attempt++) {
            textPaint.setTextSize(textSize);
            layout = StaticLayout.Builder.obtain(text, 0, text.length(), textPaint, width)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();
            if (layout.getHeight() <= card.height() - 4f || textSize <= 12f) {
                break;
            }
            textSize *= 0.82f;
        }
        if (layout == null) {
            return;
        }
        canvas.save();
        canvas.translate(card.left + 4f, card.top + Math.max(0f, (card.height() - layout.getHeight()) / 2f));
        layout.draw(canvas);
        canvas.restore();
    }
}
