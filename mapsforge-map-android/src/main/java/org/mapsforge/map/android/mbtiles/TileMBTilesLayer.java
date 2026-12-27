/*
 * Copyright 2025 cpesch
 * Copyright 2025-2026 moving-bits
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
package org.mapsforge.map.android.mbtiles;

import org.mapsforge.core.graphics.Canvas;
import org.mapsforge.core.graphics.GraphicFactory;
import org.mapsforge.core.graphics.TileBitmap;
import org.mapsforge.core.model.BoundingBox;
import org.mapsforge.core.model.Point;
import org.mapsforge.core.model.Rotation;
import org.mapsforge.core.model.Tile;
import org.mapsforge.map.layer.TileLayer;
import org.mapsforge.map.layer.cache.TileCache;
import org.mapsforge.map.model.DisplayModel;
import org.mapsforge.map.model.MapViewPosition;
import org.mapsforge.map.model.common.Observer;

import java.util.logging.Level;
import java.util.logging.Logger;

public class TileMBTilesLayer extends TileLayer<MBTilesRendererJob> implements Observer {
    private static final Logger LOGGER = Logger.getLogger(TileMBTilesLayer.class.getName());

    private final MBTilesRenderer renderer;
    private MBTilesMapWorkerPool mapWorkerPool;
    private int zoomLevelMin = 0;
    private int zoomLevelMax = Byte.MAX_VALUE;

    public TileMBTilesLayer(final TileCache tileCache, final MapViewPosition mapViewPosition, final boolean isTransparent,
                            final MBTilesFile file, final GraphicFactory graphicFactory) {
        super(tileCache, mapViewPosition, graphicFactory.createMatrix(), isTransparent);
        this.renderer = new MBTilesRenderer(file, graphicFactory);
        initZoomLevels(file);
    }

    /**
     * Reads the zoom levels supported by the file. If they cannot be determined, zoom levels are not restricted.
     */
    private void initZoomLevels(final MBTilesFile file) {
        try {
            final Integer max = file.getZoomLevelMax();
            if (max != null) {
                this.zoomLevelMin = file.getZoomLevelMin();
                this.zoomLevelMax = max;
            }
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Could not read zoom levels of MBTiles file", e);
        }
    }

    /**
     * Outside of the zoom levels supported by the file there is nothing to draw. Without this check an empty bitmap
     * would be created and cached for every tile position.
     */
    @Override
    public void draw(final BoundingBox boundingBox, final byte zoomLevel, final Canvas canvas, final Point topLeftPoint, final Rotation rotation) {
        if (zoomLevel < this.zoomLevelMin || zoomLevel > this.zoomLevelMax) {
            if (!this.isTransparent) {
                canvas.resetClip();
                canvas.fillColor(this.displayModel.getBackgroundColor());
            }
            return;
        }
        super.draw(boundingBox, zoomLevel, canvas, topLeftPoint, rotation);
    }

    public synchronized void setDisplayModel(final DisplayModel displayModel) {
        super.setDisplayModel(displayModel);
        if (displayModel != null) {
            if (this.mapWorkerPool == null) {
                this.mapWorkerPool = new MBTilesMapWorkerPool(this.tileCache, this.jobQueue, this.renderer, this);
            }
            this.mapWorkerPool.start();
        } else if (this.mapWorkerPool != null) {
            // if we do not have a displayModel any more we can stop rendering.
            this.mapWorkerPool.stop();
        }
    }

    protected MBTilesRendererJob createJob(final Tile tile) {
        return new MBTilesRendererJob(tile, renderer, this.isTransparent);
    }

    /**
     * Whether the tile is stale and should be refreshed.
     * <br />
     * This method is called from {@link TileLayer#draw(BoundingBox, byte, Canvas, Point, Rotation)} to determine whether the tile needs to
     * be refreshed.
     * <br />
     * A tile is considered stale if the timestamp of the layer's {@link #renderer} is more recent than the
     * {@code bitmap}'s {@link TileBitmap#getTimestamp()}.
     * <br />
     * When a tile has become stale, the layer will first display the tile referenced by {@code bitmap} and attempt to
     * obtain a fresh copy in the background. When a fresh copy becomes available, the layer will replace is and update
     * the cache. If a fresh copy cannot be obtained for whatever reason, the stale tile will continue to be used until
     * another {@code #draw(BoundingBox, byte, Canvas, Point)} operation requests it again.
     *
     * @param tile   A tile.
     * @param bitmap The bitmap for {@code tile} currently held in the layer's cache.
     */
    @Override
    protected boolean isTileStale(final Tile tile, final TileBitmap bitmap) {
        return this.renderer.getDataTimestamp(tile) > bitmap.getTimestamp();
    }

    @Override
    protected void onAdd() {
        this.mapWorkerPool.start();
        if (tileCache != null) {
            tileCache.addObserver(this);
        }
        super.onAdd();
    }

    @Override
    protected void onRemove() {
        this.mapWorkerPool.stop();
        if (tileCache != null) {
            tileCache.removeObserver(this);
        }
        super.onRemove();
    }

    @Override
    public void onChange() {
        this.requestRedraw();
    }

    @Override
    public void onDestroy() {
        renderer.getMBTilesFile().close();
        super.onDestroy();
    }
}
