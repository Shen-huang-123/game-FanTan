package com.fantan.game;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

final class LobbyMotion extends View {
    private static final long FRAME_MS = 33L;
    private static final float[] POSITIONS = {.11f, .23f, .08f, .86f, .93f, .79f, .96f};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path petal = new Path();
    private final float density;
    private RadialGradient warmLight;
    private boolean running;

    LobbyMotion(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        petal.moveTo(0, -5.6f);
        petal.cubicTo(4.7f, -5, 5.5f, .1f, .6f, 4.8f);
        petal.cubicTo(-3.1f, 3.2f, -4.6f, -.6f, 0, -5.6f);
        petal.close();
    }

    @Override protected void onSizeChanged(int width, int height, int previousWidth, int previousHeight) {
        warmLight = new RadialGradient(width * .12f, height * .84f, Math.max(1, width * .23f),
                new int[]{0xfff6b65d, 0x00f6b65d}, null, Shader.TileMode.CLAMP);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateRunning();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateRunning();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        updateRunning();
    }

    private void updateRunning() {
        running = getWindowVisibility() == VISIBLE && hasWindowFocus() && animationsEnabled(getContext());
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!running || !isAttachedToWindow()) return;
        long now = SystemClock.uptimeMillis();
        if (warmLight != null) {
            paint.setShader(warmLight);
            paint.setAlpha(12 + Math.round((float) (1 + Math.sin(now / 1450.0)) * 13));
            canvas.drawRect(0, getHeight() * .60f, getWidth() * .37f, getHeight(), paint);
            paint.setShader(null);
        }

        for (int i = 0; i < POSITIONS.length; i++) {
            int duration = 9000 + i * 710;
            float progress = ((now + 1663L * i) % duration) / (float) duration;
            float x = getWidth() * POSITIONS[i] + (float) Math.sin(progress * 6.28 + i) * 12 * density;
            float y = getHeight() * (.08f + progress * .88f);
            float opacity = Math.min(1, Math.min(progress, 1 - progress) * 8);
            float size = density * (.62f + (i % 4) * .18f);
            paint.setColor(i % 2 == 0 ? 0xffe9a0b2 : 0xffffc3cb);
            paint.setAlpha(Math.round(opacity * (150 + i % 3 * 21)));
            canvas.save();
            canvas.translate(x, y);
            canvas.rotate(i * 47 + progress * (i % 2 == 0 ? 180 : -180));
            canvas.scale(size, size);
            canvas.drawPath(petal, paint);
            canvas.restore();
        }
        postInvalidateDelayed(FRAME_MS);
    }

    static void addPressFeedback(View view) {
        if (!animationsEnabled(view.getContext())) return;
        StateListAnimator states = new StateListAnimator();
        states.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, scale(view, .97f, 90));
        states.addState(new int[0], scale(view, 1, 145));
        view.setStateListAnimator(states);
    }

    private static AnimatorSet scale(View view, float value, long duration) {
        AnimatorSet animation = new AnimatorSet();
        animation.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, value),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, value));
        animation.setDuration(duration);
        animation.setInterpolator(new DecelerateInterpolator());
        return animation;
    }

    private static boolean animationsEnabled(Context context) {
        if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
        return Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1) != 0;
    }
}
