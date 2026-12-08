package com.fantan.game;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.text.TextPaint;
import android.text.TextUtils;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class StandingsShare {
    private StandingsShare() {}

    static Uri build(Context context, int round, JSONArray standings) throws IOException {
        File folder = new File(context.getCacheDir(), "standings");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create image folder");
        File[] cached = folder.listFiles();
        if (cached != null) {
            long cutoff = System.currentTimeMillis() - 86_400_000L;
            for (File old : cached) if (old.lastModified() < cutoff) old.delete();
        }
        File file = new File(folder, UUID.randomUUID() + ".png");
        Bitmap bitmap = Bitmap.createBitmap(720, 220 + standings.length() * 74, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            Drawable felt = LobbyArt.matchFelt(2f, true);
            felt.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            canvas.drawColor(LobbyArt.BLACK);
            felt.draw(canvas);
            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(49);
            paint.setColor(LobbyArt.INK);
            canvas.drawText("贴7 · 整场战绩", 48, 96, paint);
            paint.setTextSize(26);
            paint.setColor(LobbyArt.GOLD);
            canvas.drawText("共完成 " + round + " 局", 50, 147, paint);
            for (int i = 0; i < standings.length(); i++) {
                JSONObject row = standings.optJSONObject(i);
                int rank = row.optInt("rank"), score = row.optInt("total");
                int y = 174 + i * 74;
                paint.setColor(rank == 1 ? 0xff682733 : 0xff153329);
                canvas.drawRoundRect(new RectF(46, y, 674, y + 62), 13, 13, paint);
                paint.setTextSize(25);
                paint.setColor(LobbyArt.GOLD);
                canvas.drawText("第 " + rank + " 名", 66, y + 39, paint);
                paint.setColor(LobbyArt.INK);
                String name = TextUtils.ellipsize(row.optString("name"), paint, 310, TextUtils.TruncateAt.END).toString();
                canvas.drawText(name, 186, y + 39, paint);
                paint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText((score > 0 ? "+" : "") + score + " 点", 652, y + 39, paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
            try (FileOutputStream output = new FileOutputStream(file)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("PNG encoding failed");
            }
        } finally {
            bitmap.recycle();
        }
        return Uri.parse("content://" + context.getPackageName() + ".standings/" + file.getName());
    }

    static Intent chooser(Context context, Uri image) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("image/png");
        share.putExtra(Intent.EXTRA_STREAM, image);
        share.setClipData(ClipData.newUri(context.getContentResolver(), "贴7 战绩", image));
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(share, "分享战绩图");
    }
}
