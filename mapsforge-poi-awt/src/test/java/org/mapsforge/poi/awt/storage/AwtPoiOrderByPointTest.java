/*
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
package org.mapsforge.poi.awt.storage;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mapsforge.core.model.LatLong;
import org.mapsforge.core.model.Tag;
import org.mapsforge.poi.storage.DbConstants;
import org.mapsforge.poi.storage.PoiCategory;
import org.mapsforge.poi.storage.PoiPersistenceManager;
import org.mapsforge.poi.storage.PointOfInterest;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class AwtPoiOrderByPointTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private PoiPersistenceManager create(PointOfInterest... pois) throws Exception {
        File file = new File(folder.getRoot(), "test.poi");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute(DbConstants.CREATE_CATEGORIES_STATEMENT);
            statement.execute(DbConstants.CREATE_DATA_STATEMENT);
            statement.execute(DbConstants.CREATE_DATA_FTS_STATEMENT);
            statement.execute(DbConstants.CREATE_CATEGORY_MAP_STATEMENT);
            statement.execute(DbConstants.CREATE_INDEX_STATEMENT);
            statement.execute(DbConstants.CREATE_METADATA_STATEMENT);
            statement.execute("INSERT INTO poi_categories VALUES (0, 'root', NULL);");
            statement.execute("INSERT INTO metadata VALUES ('" + DbConstants.METADATA_VERSION + "', '5');");
        }
        PoiPersistenceManager manager = new AwtPoiPersistenceManager(file.getAbsolutePath(), false);
        manager.insertPointsOfInterest(Arrays.asList(pois));
        return manager;
    }

    private static PointOfInterest poi(long id, double latitude, double longitude) {
        return new PointOfInterest(id, latitude, longitude,
                Collections.singleton(new Tag("name", "poi" + id)), Collections.<PoiCategory>emptySet());
    }

    private static List<Long> nearest(PoiPersistenceManager manager, LatLong point, int limit) {
        List<Long> ids = new ArrayList<>();
        for (PointOfInterest poi : manager.findNearPosition(point, 5000, null, null, false, point, limit, false)) {
            ids.add(poi.getId());
        }
        return ids;
    }

    @Test
    public void orderByPointAtHighLatitude() throws Exception {
        LatLong oslo = new LatLong(60, 10);
        // 1 is about 1113 m north of the point, 2 is about 835 m east of it
        PoiPersistenceManager manager = create(poi(1, 60.010, 10), poi(2, 60, 10.015));
        try {
            Assert.assertEquals(Collections.singletonList(2L), nearest(manager, oslo, 1));
            Assert.assertEquals(Arrays.asList(2L, 1L), nearest(manager, oslo, 10));
        } finally {
            manager.close();
        }
    }

    @Test
    public void orderByPointKeepsCloserNorthernPoiFirst() throws Exception {
        LatLong point = new LatLong(-60, -10);
        // 1 is about 890 m north of the point, 2 is about 1002 m east of it
        PoiPersistenceManager manager = create(poi(1, -59.992, -10), poi(2, -60, -9.982));
        try {
            Assert.assertEquals(Arrays.asList(1L, 2L), nearest(manager, point, 10));
        } finally {
            manager.close();
        }
    }

    @Test
    public void orderByPointAtEquator() throws Exception {
        LatLong point = new LatLong(0, 0);
        PoiPersistenceManager manager = create(poi(1, 0.010, 0), poi(2, 0, 0.009));
        try {
            Assert.assertEquals(Arrays.asList(2L, 1L), nearest(manager, point, 10));
        } finally {
            manager.close();
        }
    }
}
