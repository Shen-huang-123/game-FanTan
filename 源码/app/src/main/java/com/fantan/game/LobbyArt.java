package com.fantan.game;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

final class LobbyArt {
    static final int INK = 0xfffff0d8;
    static final int GOLD = 0xffd9b77c;
    static final int GREEN = 0xff10271f;
    static final int BLACK = 0xff080f0d;
    private static final int RED = 0xffa52b38;
    private static final float FELT_START = .515f;

    enum Symbol { CARDS, HOST, JOIN, EDIT, BACK }

    private LobbyArt() {}

    static Drawable illustration(float density, Bitmap artwork) {
        int sourceHeight = Math.round(artwork.getHeight() * FELT_START);
        Rect source = new Rect(0, 0, artwork.getWidth(), sourceHeight);
        return drawn(density, (canvas, paint, width, height) -> {
            float scale = Math.min(width / artwork.getWidth(), height / sourceHeight);
            float left = (width - artwork.getWidth() * scale) / 2;
            float top = (height - sourceHeight * scale) / 2;
            paint.setFilterBitmap(true);
            canvas.drawBitmap(artwork, source, new RectF(left, top, width - left, height - top), paint);
        });
    }

    static Drawable backdrop(float density, Bitmap artwork, float controlTop) {
        int split = Math.round(artwork.getHeight() * FELT_START);
        Rect illustration = new Rect(0, 0, artwork.getWidth(), split);
        Rect felt = new Rect(0, split, artwork.getWidth(), artwork.getHeight());
        return drawn(density, (canvas, paint, width, height) -> {
            paint.setFilterBitmap(true);
            canvas.drawBitmap(artwork, illustration, new RectF(0, 0, width, controlTop), paint);
            canvas.drawBitmap(artwork, felt, new RectF(0, controlTop, width, height), paint);
        });
    }

    static int roomHeaderHeight(Bitmap artwork, int width) {
        return Math.round(artwork.getHeight() * .31f * width / artwork.getWidth());
    }

    static Drawable roomBackdrop(float density, Bitmap artwork, float headerHeight) {
        return sceneBackdrop(density, artwork, headerHeight, .31f);
    }

    static Drawable sceneBackdrop(float density, Bitmap artwork, float headerHeight, float sceneFraction) {
        return sceneBackdrop(density, artwork, headerHeight, sceneFraction, 0x68080f0d);
    }

    static Drawable sceneBackdrop(float density, Bitmap artwork, float headerHeight, float sceneFraction, int shade) {
        int split = Math.round(artwork.getHeight() * sceneFraction);
        Rect scene = new Rect(0, 0, artwork.getWidth(), split);
        Rect felt = new Rect(0, split, artwork.getWidth(), artwork.getHeight());
        return drawn(density, (canvas, paint, width, height) -> {
            paint.setShader(null);
            paint.setAlpha(255);
            paint.setFilterBitmap(true);
            canvas.drawBitmap(artwork, scene, new RectF(0, 0, width, headerHeight), paint);
            canvas.drawBitmap(artwork, felt, new RectF(0, headerHeight, width, height), paint);
            fill(paint, vertical(headerHeight, shade, shade & 0x00ffffff));
            canvas.drawRect(0, 0, width, headerHeight, paint);
        });
    }

    static Drawable matchFelt(float density, boolean lanes) {
        return drawn(density, (canvas, paint, width, height) -> {
            Path edge = bezel(new RectF(1, 1, width - 1, height - 1), 13);
            fill(paint, vertical(height, 0xff153e32, 0xff09291f));
            canvas.drawPath(edge, paint);
            if (lanes) {
                canvas.save();
                canvas.clipPath(edge);
                drawFeltPattern(canvas, paint, width, height);
                canvas.restore();
            }
            stroke(paint, vertical(height, 0xffffdda2, 0xff8b693b, 0xffe3b873), 1.5f);
            canvas.drawPath(edge, paint);
            stroke(paint, vertical(height, 0x85d9b77c, 0x22d9b77c, 0x85d9b77c), .65f);
            canvas.drawPath(bezel(new RectF(4, 4, width - 4, height - 4), 10), paint);
            color(paint, 0x24d9b77c);
            paint.setStrokeWidth(.6f);
            if (lanes) for (int i = 1; i < 4; i++) {
                float y = 7 + (height - 14) * i / 4;
                canvas.drawLine(12, y, width - 12, y, paint);
            }
            for (float x : new float[]{8, width - 8}) {
                for (float y : new float[]{8, height - 8}) diamond(canvas, paint, x, y, 2.6f, GOLD);
            }
        });
    }

    private static void drawFeltPattern(Canvas canvas, Paint paint, float width, float height) {
        fill(paint, new RadialGradient(width * .51f, height * .46f, width * .59f,
                new int[]{0x354c926d, 0x0010251c}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, width, height, paint);
        color(paint, 0x1891bf9f);
        paint.setStrokeWidth(.45f);
        paint.setStyle(Paint.Style.STROKE);
        for (int y = 8; y < height; y += 14) {
            for (int x = 8 + y % 4 * 3; x < width; x += 14) {
                canvas.drawOval(x - 3, y - 1, x + 3, y + 1, paint);
                canvas.drawOval(x - 1, y - 3, x + 1, y + 3, paint);
            }
        }
        for (int i = 0; i < 4; i++) {
            canvas.save();
            canvas.translate(i % 2 == 0 ? 5 : width - 5, i < 2 ? 5 : height - 5);
            canvas.scale(i % 2 == 0 ? 1 : -1, i < 2 ? 1 : -1);
            stroke(paint, vertical(23, 0xfff1ce8e, 0x658f6538), 1.15f);
            Path flourish = new Path();
            flourish.moveTo(0, 22);
            flourish.cubicTo(4, 14, 8, 6, 23, 0);
            flourish.moveTo(3, 15);
            flourish.cubicTo(10, 13, 11, 6, 12, 3);
            canvas.drawPath(flourish, paint);
            canvas.restore();
        }
    }

    static Drawable matchSeat(float density, boolean active) {
        return drawn(density, (canvas, paint, width, height) -> {
            Path outline = ornamentalBezel(new RectF(1, 1, width - 1, height - 1), 9);
            fill(paint, active ? vertical(height, 0xff70333a, 0xff461824, 0xff271017)
                    : vertical(height, 0xff254535, 0xff112d25, 0xff091d18));
            canvas.drawPath(outline, paint);
            canvas.save();
            canvas.clipPath(outline);
            fill(paint, new RadialGradient(width / 2, 15, Math.max(1, width * .75f),
                    new int[]{active ? 0x56ffc477 : 0x357cc49f, 0x007cc49f}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, paint);
            canvas.restore();
            stroke(paint, vertical(height, active ? 0xffffe5aa : 0xffc7a471,
                    active ? 0xffbd7e51 : 0xff665838, active ? 0xfff9c071 : 0xff9d8054), active ? 1.45f : 1);
            canvas.drawPath(outline, paint);
            stroke(paint, vertical(height, 0x85ffe2aa, 0x18ffe2aa, 0x52ffe2aa), .65f);
            canvas.drawPath(bezel(new RectF(4, 4, width - 4, height - 4), 6), paint);
            diamond(canvas, paint, width / 2, 4, active ? 3 : 2, active ? 0xffffe3aa : GOLD);
        });
    }

    static Drawable matchSlot(float density, boolean legal) {
        return drawn(density, (canvas, paint, width, height) -> {
            RectF edge = new RectF(1, 1, width - 1, height - 1);
            fill(paint, legal ? vertical(height, 0xff926b36, 0xff41351d)
                    : vertical(height, 0xff245645, 0xff102c23));
            canvas.drawRoundRect(edge, 5, 5, paint);
            stroke(paint, vertical(height, legal ? 0xffffdd90 : 0xffbba16f,
                    legal ? 0xffe4ac52 : 0xff4a6347), legal ? 1.3f : .85f);
            canvas.drawRoundRect(edge, 5, 5, paint);
            diamond(canvas, paint, width / 2, height - 5, 1.55f, legal ? INK : 0x8bd9b77c);
        });
    }

    static Drawable handMark(float density, boolean placeable, boolean drawn) {
        return drawn(density, (canvas, paint, width, height) -> {
            if (placeable) diamond(canvas, paint, 7, 7, 3.25f, 0xff17775c);
            if (drawn) {
                color(paint, 0xff943748);
                canvas.drawRoundRect(new RectF(width - 17, 3, width - 3, 15), 3, 3, paint);
                color(paint, INK);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(8);
                canvas.drawText("新", width - 10, 12, paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
        });
    }

    static Drawable matchButton(float density, boolean primary) {
        return drawn(density, (canvas, paint, width, height) -> {
            RectF outline = new RectF(1, 2, width - 1, height - 3);
            float radius = height * .45f;
            fill(paint, primary ? vertical(height, 0xffbc3e39, 0xff802025, 0xff450f17)
                    : vertical(height, 0xff245942, 0xff123b2a, 0xff071f18));
            canvas.drawRoundRect(outline, radius, radius, paint);
            stroke(paint, vertical(height, 0xffffe2a7, 0xff906039, 0xffefb978), 1.6f);
            canvas.drawRoundRect(outline, radius, radius, paint);
            outline.inset(3, 3);
            stroke(paint, vertical(height, 0xaaffdfaa, 0x28ffdca0, 0x90ffd27e), .85f);
            canvas.drawRoundRect(outline, radius, radius, paint);
            diamond(canvas, paint, 10, height / 2, 2.6f, GOLD);
            diamond(canvas, paint, width - 10, height / 2, 2.6f, GOLD);
        });
    }

    static Drawable matchToolbarButton(float density, boolean active) {
        return drawn(density, (canvas, paint, width, height) -> {
            RectF edge = new RectF(1, 4, width - 1, height - 4);
            fill(paint, vertical(height, active ? 0x917b2634 : 0x680d241d,
                    active ? 0x84391420 : 0x8007100d));
            canvas.drawRoundRect(edge, 16, 16, paint);
            stroke(paint, vertical(height, 0xd9f5d098, 0x887e6240), .85f);
            canvas.drawRoundRect(edge, 16, 16, paint);
        });
    }

    static Drawable claimBurst(float density, boolean fourth) {
        return drawn(density, (canvas, paint, width, height) -> {
            float x = width / 2, y = height / 2;
            int light = fourth ? 0xffee9fdb : 0xffffc679;
            fill(paint, new RadialGradient(x, y, width / 2,
                    new int[]{light, light & 0x00ffffff}, null, Shader.TileMode.CLAMP));
            paint.setAlpha(115);
            canvas.drawOval(0, 0, width, height, paint);
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI * i / 4;
                float sparkX = x + (float) Math.cos(angle) * (width / 2 - 9);
                float sparkY = y + (float) Math.sin(angle) * (height / 2 - 9);
                diamond(canvas, paint, sparkX, sparkY, i % 2 == 0 ? 4 : 2.5f, light);
            }
            Path plaque = ornamentalBezel(new RectF(18, 17, width - 18, height - 17), 15);
            fill(paint, fourth ? vertical(height, 0xff673b60, 0xff3d1b38, 0xff211120)
                    : vertical(height, 0xff89522c, 0xff5b281a, 0xff2f1712));
            canvas.drawPath(plaque, paint);
            stroke(paint, vertical(height, 0xfffff1ce, light, 0xff8e6847), 1.6f);
            canvas.drawPath(plaque, paint);
            stroke(paint, vertical(height, 0xafffecbc, 0x386a383d), .6f);
            canvas.drawPath(ornamentalBezel(new RectF(22, 21, width - 22, height - 21), 13), paint);
        });
    }

    static Drawable heading(float density) {
        return heading(density, 0);
    }

    static Drawable heading(float density, float textWidth) {
        return drawn(density, (canvas, paint, width, height) -> {
            float center = width / 2, y = height / 2;
            if (textWidth == 0 && center < 78) return;
            float halfWidth = Math.min(center - 4, Math.max(64, textWidth / 2 + 28));
            if (halfWidth < 22) return;
            float left = center - halfWidth, right = center + halfWidth;
            if (left > 8) {
                stroke(paint, new LinearGradient(8, 0, width - 8, 0,
                        new int[]{0x00d9b77c, 0xaae2c89b, 0x00d9b77c}, null, Shader.TileMode.CLAMP), .8f);
                canvas.drawLine(8, y, left, y, paint);
                canvas.drawLine(right, y, width - 8, y, paint);
            }
            Path plaque = ornamentalBezel(new RectF(left, 3, right, height - 3), 10);
            fill(paint, vertical(height, 0xff8d4930, 0xff502317, 0xff371810));
            canvas.drawPath(plaque, paint);
            stroke(paint, vertical(height, 0xffffd9a0, 0xffb78347, 0xfffae1aa), 1.2f);
            canvas.drawPath(plaque, paint);
            diamond(canvas, paint, left + 15, y, 3.2f, GOLD);
            diamond(canvas, paint, right - 15, y, 3.2f, GOLD);
        });
    }

    static Drawable seat(float density, boolean selected) {
        return drawn(density, (canvas, paint, width, height) -> {
            if (selected) {
                fill(paint, new RadialGradient(width / 2, height / 2, Math.max(width, height) * .61f,
                        new int[]{0x9ce2a66c, 0x00e2a66c}, null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, width, height, paint);
            }
            Path chip = bezel(new RectF(2, 4, width - 2, height - 2), 7);
            fill(paint, selected ? vertical(height, RED, 0xff771e2a, 0xff44151c)
                    : vertical(height, 0xff274638, GREEN, 0xff0b1a15));
            canvas.drawPath(chip, paint);
            stroke(paint, selected ? vertical(height, 0xffffe7ae, GOLD, 0xfff7c781)
                    : vertical(height, 0xff927750, 0xff524e35, 0xff927750), selected ? 1.3f : .8f);
            canvas.drawPath(chip, paint);
            diamond(canvas, paint, width / 2, height - 8, 2.3f, selected ? 0xffffe1a4 : 0xff806a47);
            if (selected) {
                float x = width / 2;
                Path crown = new Path();
                crown.moveTo(x - 7, 1.6f);
                crown.lineTo(x - 3, 3.5f);
                crown.lineTo(x, .3f);
                crown.lineTo(x + 3, 3.5f);
                crown.lineTo(x + 7, 1.6f);
                crown.lineTo(x + 4.6f, 7.2f);
                crown.lineTo(x - 4.6f, 7.2f);
                crown.close();
                fill(paint, vertical(8, 0xfffff2cc, 0xffdc9649));
                canvas.drawPath(crown, paint);
            }
        });
    }

    static Drawable button(float density, boolean primary) {
        return drawn(density, (canvas, paint, width, height) -> {
            Path outer = ornamentalBezel(new RectF(1, 1, width - 1, height - 1), primary ? 19 : 15);
            fill(paint, primary ? vertical(height, 0xffd14d5a, RED, 0xff681c29, 0xff411018)
                    : vertical(height, 0xff294d3b, 0xff173728, 0xff10231a));
            canvas.drawPath(outer, paint);
            if (primary) {
                canvas.save();
                canvas.clipPath(outer);
                Path fold = new Path();
                fold.moveTo(0, 0);
                fold.lineTo(width, 0);
                fold.lineTo(width, height * .25f);
                fold.cubicTo(width * .64f, height * .64f, width * .24f, height * .16f, 0, height * .48f);
                fold.close();
                fill(paint, vertical(height, 0x38ffd4bc, 0x00ffd4bc));
                canvas.drawPath(fold, paint);
                fill(paint, new RadialGradient(width * .46f, 2, width * .58f,
                        new int[]{0x38ffd28a, 0x00ffd28a}, null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, width, height, paint);
                canvas.restore();
            }
            stroke(paint, primary ? vertical(height, 0xffffe8b4, 0xffb38349, 0xffefc687)
                    : vertical(height, 0xff9a8156, 0xff64583e, 0xff92774d), primary ? 1.6f : .9f);
            canvas.drawPath(outer, paint);
            if (primary) {
                color(paint, 0x52ffdeb5);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(.7f);
                canvas.drawPath(ornamentalBezel(new RectF(4, 4, width - 4, height - 4), 15), paint);
            }
            color(paint, primary ? 0x80f2c888 : 0x65d9b77c);
            paint.setStrokeWidth(.7f);
            canvas.drawLine(46, height * .23f, 46, height * .77f, paint);
            diamond(canvas, paint, width - 13, height / 2, primary ? 3 : 2.25f, primary ? GOLD : 0xff7d704e);
        });
    }

    static Drawable roomPlate(float density, boolean highlighted) {
        return drawn(density, (canvas, paint, width, height) -> {
            Path plate = ornamentalBezel(new RectF(1, 1, width - 1, height - 1), 15);
            fill(paint, highlighted ? vertical(height, 0xff732d39, 0xff4a1824, 0xff2d1119)
                    : vertical(height, 0xff234337, 0xff122c25, 0xff0c1b17));
            canvas.drawPath(plate, paint);
            stroke(paint, vertical(height, highlighted ? 0xffffd89b : 0xffc3a572,
                    0xff806039, highlighted ? 0xffedb96f : 0xffa48758), highlighted ? 1.4f : .95f);
            canvas.drawPath(plate, paint);
            color(paint, 0x35ffe0ac);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(.7f);
            canvas.drawPath(ornamentalBezel(new RectF(4, 4, width - 4, height - 4), 13), paint);
        });
    }

    static Drawable profile(float density) {
        return drawn(density, (canvas, paint, width, height) -> {
            Path plate = bezel(new RectF(.6f, .6f, width - .6f, height - .6f), 10);
            fill(paint, vertical(height, 0xff353222, 0xff172b22, BLACK));
            canvas.drawPath(plate, paint);
            stroke(paint, vertical(height, 0xffbc9b64, 0xff686043, 0xff9b7c50), .9f);
            canvas.drawPath(plate, paint);
            diamond(canvas, paint, 10, height / 2, 2.4f, GOLD);
            diamond(canvas, paint, width - 10, height / 2, 2.4f, GOLD);
        });
    }

    static Drawable icon(float density, Symbol symbol) {
        return drawn(density, (canvas, paint, width, height) -> {
            canvas.save();
            canvas.scale(width / 24, height / 24);
            color(paint, GOLD);
            paint.setStrokeWidth(1.45f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            switch (symbol) {
                case BACK:
                    canvas.drawLine(5, 12, 20, 12, paint);
                    canvas.drawLine(5, 12, 11, 6, paint);
                    canvas.drawLine(5, 12, 11, 18, paint);
                    break;
                case CARDS:
                    canvas.save();
                    canvas.rotate(-21, 9, 12);
                    canvas.drawRoundRect(4, 3, 14, 19, 1.6f, 1.6f, paint);
                    canvas.restore();
                    canvas.rotate(12, 14, 13);
                    color(paint, 0xffffe0a3);
                    canvas.drawRoundRect(10, 4, 21, 21, 1.8f, 1.8f, paint);
                    diamond(canvas, paint, 15.5f, 12.5f, 2.6f, 0xff8c2935);
                    break;
                case HOST:
                    canvas.drawRoundRect(9, 3, 15, 9, 1, 1, paint);
                    canvas.drawRoundRect(3, 15, 9, 21, 1, 1, paint);
                    canvas.drawRoundRect(15, 15, 21, 21, 1, 1, paint);
                    canvas.drawLine(12, 9, 12, 12, paint);
                    canvas.drawLine(6, 12, 18, 12, paint);
                    canvas.drawLine(6, 12, 6, 15, paint);
                    canvas.drawLine(18, 12, 18, 15, paint);
                    break;
                case JOIN:
                    canvas.drawCircle(10, 7, 3.2f, paint);
                    canvas.drawArc(3, 12, 17, 24, 180, 180, false, paint);
                    canvas.drawLine(17, 12, 22, 12, paint);
                    canvas.drawLine(19.5f, 9.5f, 19.5f, 14.5f, paint);
                    break;
                case EDIT:
                    Path pen = new Path();
                    pen.moveTo(4, 20);
                    pen.lineTo(5.5f, 14.2f);
                    pen.lineTo(16.8f, 3);
                    pen.lineTo(21, 7.2f);
                    pen.lineTo(9.8f, 18.5f);
                    pen.close();
                    canvas.drawPath(pen, paint);
                    canvas.drawLine(14.2f, 5.6f, 18.4f, 9.8f, paint);
                    break;
            }
            canvas.restore();
        });
    }

    private static LinearGradient vertical(float height, int... colors) {
        return new LinearGradient(0, 0, 0, height, colors, null, Shader.TileMode.CLAMP);
    }

    private static void fill(Paint paint, Shader shader) {
        paint.setColor(0xffffffff);
        paint.setShader(shader);
        paint.setStyle(Paint.Style.FILL);
    }

    private static void stroke(Paint paint, Shader shader, float width) {
        fill(paint, shader);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
    }

    private static void color(Paint paint, int value) {
        paint.setShader(null);
        paint.setColor(value);
        paint.setStyle(Paint.Style.FILL);
    }

    private static Path bezel(RectF bounds, float corner) {
        float l = bounds.left, r = bounds.right, t = bounds.top, b = bounds.bottom;
        Path outline = new Path();
        outline.moveTo(l + corner, t);
        outline.lineTo(r - corner, t);
        outline.quadTo(r - corner * .3f, t, r, t + corner);
        outline.lineTo(r, b - corner);
        outline.quadTo(r - corner * .3f, b, r - corner, b);
        outline.lineTo(l + corner, b);
        outline.quadTo(l + corner * .3f, b, l, b - corner);
        outline.lineTo(l, t + corner);
        outline.quadTo(l + corner * .3f, t, l + corner, t);
        outline.close();
        return outline;
    }

    private static Path ornamentalBezel(RectF bounds, float shoulder) {
        float l = bounds.left, r = bounds.right, t = bounds.top, b = bounds.bottom;
        float mid = bounds.centerY();
        Path outline = new Path();
        outline.moveTo(l + shoulder, t);
        outline.lineTo(r - shoulder, t);
        outline.cubicTo(r - shoulder * .38f, t, r - shoulder * .45f, mid - 4.2f, r, mid);
        outline.cubicTo(r - shoulder * .45f, mid + 4.2f, r - shoulder * .38f, b, r - shoulder, b);
        outline.lineTo(l + shoulder, b);
        outline.cubicTo(l + shoulder * .38f, b, l + shoulder * .45f, mid + 4.2f, l, mid);
        outline.cubicTo(l + shoulder * .45f, mid - 4.2f, l + shoulder * .38f, t, l + shoulder, t);
        outline.close();
        return outline;
    }

    private static void diamond(Canvas canvas, Paint paint, float x, float y, float size, int value) {
        color(paint, value);
        Path mark = new Path();
        mark.moveTo(x, y - size);
        mark.lineTo(x + size, y);
        mark.lineTo(x, y + size);
        mark.lineTo(x - size, y);
        mark.close();
        canvas.drawPath(mark, paint);
    }

    private interface Surface {
        void draw(Canvas canvas, Paint paint, float width, float height);
    }

    private static Drawable drawn(float density, Surface surface) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas canvas) {
                Rect bounds = getBounds();
                if (bounds.isEmpty()) return;
                canvas.save();
                canvas.translate(bounds.left, bounds.top);
                canvas.scale(density, density);
                surface.draw(canvas, paint, bounds.width() / density, bounds.height() / density);
                canvas.restore();
            }
            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(ColorFilter filter) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }
}
