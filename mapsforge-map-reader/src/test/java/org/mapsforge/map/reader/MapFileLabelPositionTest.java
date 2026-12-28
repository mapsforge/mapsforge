/*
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
package org.mapsforge.map.reader;

import org.junit.Assert;
import org.junit.Test;
import org.mapsforge.core.model.LatLong;
import org.mapsforge.core.model.Tile;
import org.mapsforge.core.util.MercatorProjection;
import org.mapsforge.map.datastore.MapReadResult;
import org.mapsforge.map.datastore.Way;

import java.io.File;

/**
 * The map contains a U-shaped building with a stored label position. The building crosses the border between two
 * base tiles, so that the lower tile has only the ends of the two wings, i.e. one way with two way data blocks.
 */
public class MapFileLabelPositionTest {
    private static final File MAP_FILE = new File("src/test/resources/label_position/output.map");

    // inside the wider (eastern) wing
    private static final LatLong LABEL_POSITION = new LatLong(-0.0003, 0.0113);
    private static final byte ZOOM_LEVEL = 15;

    private static void checkLabelPositions(MapFile mapFile, double latitude, double longitude, int expectedWays) {
        int tileX = MercatorProjection.longitudeToTileX(longitude, ZOOM_LEVEL);
        int tileY = MercatorProjection.latitudeToTileY(latitude, ZOOM_LEVEL);
        MapReadResult mapReadResult = mapFile.readMapData(new Tile(tileX, tileY, ZOOM_LEVEL, 256));

        Assert.assertEquals(expectedWays, mapReadResult.ways.size());
        for (Way way : mapReadResult.ways) {
            Assert.assertEquals(LABEL_POSITION.latitude, way.labelPosition.latitude, 0.000002);
            Assert.assertEquals(LABEL_POSITION.longitude, way.labelPosition.longitude, 0.000002);
        }
    }

    @Test
    public void singleWayDataBlockTest() {
        MapFile mapFile = new MapFile(MAP_FILE);
        checkLabelPositions(mapFile, 0.0001, 0.0101, 1);
        mapFile.close();
    }

    @Test
    public void multipleWayDataBlocksTest() {
        MapFile mapFile = new MapFile(MAP_FILE);
        checkLabelPositions(mapFile, -0.0001, 0.0101, 2);
        // the first block is outside of this tile
        checkLabelPositions(mapFile, -0.0001, 0.0113, 1);
        mapFile.close();
    }
}
