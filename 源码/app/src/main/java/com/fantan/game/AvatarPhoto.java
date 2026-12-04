package com.fantan.game;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class AvatarPhoto {
    private static final int SIDE = 96;

    private AvatarPhoto() {}

    static String importPhoto(ContentResolver resolver, Uri uri) throws IOException {
        Bitmap source;
        if (Build.VERSION.SDK_INT >= 28) {
            source = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri), (decoder, info, data) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                float scale = Math.min(1f, 384f / Math.max(width, height));
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
            });
        } else {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream input = resolver.openInputStream(uri)) {
                BitmapFactory.decodeStream(input, null, options);
            }
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 384) {
                options.inSampleSize *= 2;
            }
            try (InputStream input = resolver.openInputStream(uri)) {
                source = BitmapFactory.decodeStream(input, null, options);
            }
        }
        if (source == null) throw new IOException("无法读取图片");
        int side = Math.min(source.getWidth(), source.getHeight());
        Bitmap crop = Bitmap.createBitmap(source, (source.getWidth() - side) / 2,
                (source.getHeight() - side) / 2, side, side);
        Bitmap thumbnail = Bitmap.createScaledBitmap(crop, SIDE, SIDE, true);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            for (int quality = 82; quality >= 32; quality -= 10) {
                output.reset();
                if (!thumbnail.compress(Bitmap.CompressFormat.JPEG, quality, output)) break;
                String encoded = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
                if (encoded.length() <= Room.MAX_AVATAR_TEXT) return encoded;
            }
            throw new IOException("无法压缩头像");
        } finally {
            if (thumbnail != crop) thumbnail.recycle();
            if (crop != source) crop.recycle();
            source.recycle();
        }
    }

    static Bitmap decodeThumbnail(String photo) {
        if (photo.isEmpty() || photo.length() > Room.MAX_AVATAR_TEXT) return null;
        try {
            byte[] bytes = Base64.decode(photo, Base64.DEFAULT);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth != SIDE || bounds.outHeight != SIDE || !"image/jpeg".equals(bounds.outMimeType)) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
