/*
 * Copyright 2010, 2011, 2012 mapsforge.org
 * Copyright 2014 Ludwig M Brinckmann
 * Copyright 2016 ksaihtam
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License along with
 * this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.mapsforge.map.android.graphics;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import org.mapsforge.core.graphics.CorruptedInputStreamException;
import org.mapsforge.core.graphics.TileBitmap;
import org.mapsforge.core.util.IOUtils;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.SoftReference;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * On Android, managing and recycling the memory for bitmaps is important, but varies significantly between versions:
 * before Honeycomb (3.0), bitmaps require a call to recycle() to clear the memory, for higher versions it is possible
 * to reuse the bitmap storage as long as it fits exactly. For older Android versions, bitmaps are recycled when no in
 * use any more. For new Android versions, the bitmap memory gets stored as a SoftReference, so that the memory can get
 * reclaimed if the GC so decides. For every new TileBitmap, it is attempted to reuse one of the older bitmaps from the
 * cache, only if that fails, a new bitmap is allocated.
 */

public class AndroidTileBitmap extends AndroidBitmap implements TileBitmap {
    private static final Logger LOGGER = Logger.getLogger(AndroidTileBitmap.class.getName());
    private static final Map<Integer, Set<SoftReference<Bitmap>>> reusableTileBitmaps = new HashMap<Integer, Set<SoftReference<Bitmap>>>();

    private static AtomicInteger tileInstances;

    // For modern Android versions, bitmap storage can be recycled. To support different tile
    // sizes we have a hashmap that contains the caches by size/config

    static {
        if (AndroidGraphicFactory.DEBUG_BITMAPS) {
            tileInstances = new AtomicInteger();
        }
    }

    /**
     * The config is used instead of {@link Bitmap#hasAlpha()}, as the latter depends on the content: an opaque image
     * decoded for a transparent layer has no alpha, but its memory can be reused for any other tile of that layer.
     */
    private static int composeHash(int tileSize, Bitmap.Config config) {
        return tileSize + (config.ordinal() << 24);
    }

    private static Bitmap.Config getConfig(boolean isTransparent) {
        return isTransparent ? AndroidGraphicFactory.TRANSPARENT_BITMAP
                : AndroidGraphicFactory.INSTANCE.getNonTransparentBitmapConfig();
    }

    /**
     * @return an empty bitmap in the same state as a newly created one, or null if there is none to be reused.
     */
    private static android.graphics.Bitmap getTileBitmapFromReusableSet(int tileSize, Bitmap.Config config) {
        int hash = composeHash(tileSize, config);

        synchronized (reusableTileBitmaps) {
            Set<SoftReference<Bitmap>> subSet = reusableTileBitmaps.get(hash);
            if (subSet == null) {
                return null;
            }
            android.graphics.Bitmap bitmap = null;
            final Iterator<SoftReference<android.graphics.Bitmap>> iterator = subSet.iterator();
            android.graphics.Bitmap candidate;
            while (iterator.hasNext()) {
                candidate = iterator.next().get();
                if (null != candidate && candidate.isMutable()) {
                    bitmap = candidate;
                    bitmap.setHasAlpha(true);
                    bitmap.eraseColor(android.graphics.Color.TRANSPARENT);
                    // Remove from reusable set so it can't be used again.
                    iterator.remove();
                    break;
                } else {
                    // Remove from the set if the reference has been cleared.
                    iterator.remove();
                }
            }
            return bitmap;
        }
    }

    private long expiration = 0;
    private long timestamp = System.currentTimeMillis();

    /*
     * THIS CAN THROW AN IllegalArgumentException or SocketTimeoutException The inputStream can be corrupt for various
     * reasons (slow download or slow access to file system) and will then raise an exception. This exception must be
     * caught by client classes. We do not catch it here to allow proper handling in the higher levels (like redownload
     * or reload from file storage).
     */
    AndroidTileBitmap(InputStream inputStream, int tileSize, boolean isTransparent) {
        super();
        try {
            if (AndroidGraphicFactory.DEBUG_BITMAPS) {
                tileInstances.incrementAndGet();
            }
            // the stream needs to be read twice: size first, then content
            final InputStream resettableStream = inputStream.markSupported() ? inputStream : new BufferedInputStream(inputStream);
            this.bitmap = BitmapFactory.decodeStream(resettableStream, null,
                    createTileBitmapFactoryOptions(resettableStream, isTransparent));
            // somehow on Android the decode stream can succeed, but the bitmap remains invalid.
            // Asking for the width forces the bitmap to be fully loaded and a NullPointerException
            // is triggered if the stream is not readable,
            // so that it can be handled at this point, rather than later
            // during bitmap painting
            this.bitmap.getWidth(); //NOSONAR
        } catch (Exception e) {
            // this is really stupid, the runtime system actually throws a SocketTimeoutException,
            // but we cannot catch it, because it is not declared, so we needed to catch the base
            // class exception
            LOGGER.info("TILEBITMAP ERROR " + e.toString());
            this.bitmap = null; // need to null out to avoid recycling
            IOUtils.closeQuietly(inputStream); // seems to improve memory usage
            this.destroy();
            throw new CorruptedInputStreamException("Corrupted bitmap input stream", e);
        }
    }

    AndroidTileBitmap(int tileSize, boolean isTransparent) {
        super();
        final Bitmap.Config config = getConfig(isTransparent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB) {
            this.bitmap = getTileBitmapFromReusableSet(tileSize, config);
        }
        if (this.bitmap == null) {
            this.bitmap = AndroidBitmap.createAndroidBitmap(tileSize, tileSize, config);
        }
        if (AndroidGraphicFactory.DEBUG_BITMAPS) {
            tileInstances.incrementAndGet();
        }
    }

    @Override
    public long getTimestamp() {
        return timestamp;
    }

    @Override
    public boolean isExpired() {
        if (expiration == 0)
            return false;
        return (expiration <= System.currentTimeMillis());
    }

    @Override
    public void setExpiration(long expiration) {
        this.expiration = expiration;
    }

    @Override
    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    /**
     * Scales into a reused bitmap if possible, and offers the original for reuse.
     */
    @Override
    public void scaleTo(int width, int height) {
        final Bitmap original = this.bitmap;
        if (original.getWidth() == width && original.getHeight() == height) {
            return;
        }
        final Bitmap.Config config = original.getConfig();
        Bitmap scaled = width == height && config != null ? getTileBitmapFromReusableSet(width, config) : null;
        if (scaled == null) {
            scaled = Bitmap.createScaledBitmap(original, width, height, true);
        } else {
            scaled.setHasAlpha(original.hasAlpha());
            new Canvas(scaled).drawBitmap(original, null, new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        destroyBitmap();
        this.bitmap = scaled;
    }

    @Override
    protected void destroy() {
        super.destroy();
        if (AndroidGraphicFactory.DEBUG_BITMAPS) {
            int i = tileInstances.decrementAndGet();
            LOGGER.info("TILEBITMAP COUNT " + Integer.toString(i));
        }
    }

    @Override
    protected void destroyBitmap() {
        if (this.bitmap != null) {
            // bitmap can be null if there is an error creating it
            final Bitmap.Config config = this.bitmap.getConfig();
            if (config == null || !this.bitmap.isMutable() || getWidth() != getHeight()) {
                // can never be reused, leave it to the garbage collector
                this.bitmap = null;
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB) {
                final int tileSize = this.getHeight();
                synchronized (reusableTileBitmaps) {
                    int hash = composeHash(tileSize, config);
                    if (!reusableTileBitmaps.containsKey(hash)) {
                        // if the set specific to the tile size does not exist, create it. It will
                        // never be destroyed, but the contained bitmaps will be recycled if memory
                        // gets tight.
                        reusableTileBitmaps.put(hash, new HashSet<SoftReference<Bitmap>>());
                    }
                    Set<SoftReference<Bitmap>> sizeSpecificSet = reusableTileBitmaps.get(hash);
                    sizeSpecificSet.add(new SoftReference<Bitmap>(this.bitmap));
                }
            } else {
                this.bitmap.recycle();
            }
            this.bitmap = null;
        }
    }

    /**
     * An image can only be decoded into a bitmap which is large enough, and its size may differ from the tile size
     * (it gets scaled later on), so determine size and config of the image first. The stream is reset afterwards.
     */
    private static BitmapFactory.Options createTileBitmapFactoryOptions(InputStream inputStream, boolean isTransparent) throws IOException {
        final BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = getConfig(isTransparent);

        options.inJustDecodeBounds = true;
        inputStream.mark(Integer.MAX_VALUE);
        BitmapFactory.decodeStream(inputStream, null, options);
        inputStream.reset();
        options.inJustDecodeBounds = false;

        options.inMutable = true; // otherwise the bitmap could not be reused later on
        // images having an alpha channel are not decoded to the preferred config if that does not support alpha
        final Bitmap.Config config = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? options.outConfig : options.inPreferredConfig;
        if (config != null && options.outWidth > 0 && options.outWidth == options.outHeight) {
            options.inSampleSize = 1; // not really sure why this is required, but otherwise decoding fails
            options.inBitmap = getTileBitmapFromReusableSet(options.outWidth, config);
        }
        return options;
    }
}
