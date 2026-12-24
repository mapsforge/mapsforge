/*
 * Copyright 2026 Claniel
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
package org.mapsforge.map.elevation;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mapsforge.core.graphics.HillshadingBitmap;
import org.mapsforge.map.elevation.ElevationAPI.Mode;
import org.mapsforge.map.layer.hills.DemFolderFS;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * The HGT files of these tests contain an inclined plane, so the elevation of every point is known,
 * and it differs by hundreds of meters if a wrong file is used.
 */
public class ElevationAPITest {

    private static final int AXIS_LEN = 120;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private ElevationAPI elevationAPI;

    private static double plane(double lat, double lon) {
        return 1200 * (lat - 45) + 240 * (lon - 6);
    }

    private void writeHgtFile(int lat, int lon, int axisLen) throws IOException {
        final File file = folder.newFile(String.format("N%02dE%03d.hgt", lat, lon));

        try (DataOutputStream output = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            for (int row = 0; row <= axisLen; row++) {
                for (int col = 0; col <= axisLen; col++) {
                    output.writeShort((int) Math.round(plane(lat + 1 - (double) row / axisLen, lon + (double) col / axisLen)));
                }
            }
        }
    }

    private void assertPlane(double lat, double lon, double delta) {
        for (Mode mode : Mode.values()) {
            Assert.assertEquals(mode + " " + lat + "," + lon, plane(lat, lon), elevationAPI.getElevation(lat, lon, mode), delta);
        }
    }

    @Before
    public void setUp() throws IOException {
        writeHgtFile(45, 6, AXIS_LEN);
        writeHgtFile(45, 7, AXIS_LEN);
        writeHgtFile(46, 6, AXIS_LEN);
        writeHgtFile(46, 7, AXIS_LEN);
        // Three times the resolution of the others
        writeHgtFile(46, 8, 3 * AXIS_LEN);

        elevationAPI = new ElevationAPI(new DemFolderFS(folder.getRoot()));
    }

    @Test
    public void testPointsInSeveralFiles() {
        final List<double[]> points = Arrays.asList(
                new double[]{45.4, 6.3}, new double[]{46.4, 6.3}, new double[]{46.4, 7.3}, new double[]{45.4, 7.3}, new double[]{45.4, 6.3});

        final double[] pointsArray = new double[2 * points.size()];
        final double[] expected = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            pointsArray[2 * i] = points.get(i)[0];
            pointsArray[2 * i + 1] = points.get(i)[1];
            expected[i] = plane(points.get(i)[0], points.get(i)[1]);
        }

        for (Mode mode : Mode.values()) {
            final double[] output = new double[points.size()];

            Assert.assertEquals(points.size(), elevationAPI.getElevation(points, output, mode));
            Assert.assertArrayEquals(expected, output, 0.001);

            Arrays.fill(output, 0);

            Assert.assertEquals(points.size(), elevationAPI.getElevation(pointsArray, output, mode));
            Assert.assertArrayEquals(expected, output, 0.001);
        }
    }

    @Test
    public void testPointsWithMissingFile() {
        final double[] output = new double[3];

        Assert.assertEquals(2, elevationAPI.getElevation(new double[]{45.4, 6.3, 47.4, 6.3, 46.4, 6.3}, output));
        Assert.assertArrayEquals(new double[]{plane(45.4, 6.3), ElevationAPI.INVALID_VALUE, plane(46.4, 6.3)}, output, 0.001);
    }

    @Test
    public void testPointsNearFileBorder() {
        final double[] offsets = {-2.4, -1.6, -1, -0.7, -0.2, 0, 0.2, 0.7, 1, 1.6, 2.4};

        for (double offset : offsets) {
            // North-south and west-east neighbors
            assertPlane(46 + offset / AXIS_LEN, 6.3, 0.001);
            assertPlane(45.4, 7 + offset / AXIS_LEN, 0.001);

            // Around the corner of four files
            for (double offsetLon : offsets) {
                assertPlane(46 + offset / AXIS_LEN, 7 + offsetLon / AXIS_LEN, 0.001);
            }
        }
    }

    @Test
    public void testPointsNearFileWithDifferentResolution() {
        for (double offset : new double[]{-1.6, -1, -0.7, -0.2}) {
            assertPlane(46.4, 8 + offset / AXIS_LEN, 0.001);
        }

        // The nearest data point to the north-west is used here
        for (double offset : new double[]{0, 0.1, 0.2, 0.3}) {
            assertPlane(46.4, 8 + offset / AXIS_LEN, 1200. / AXIS_LEN);
        }
    }

    @Test
    public void testBitmapSizeAndArea() throws Exception {
        final HillshadingBitmap bitmap = elevationAPI.elevationCache.getHillshadingBitmap(46, 7, 0, 0, 0, 0);

        // The cache limits its memory with this size
        Assert.assertEquals(AXIS_LEN * AXIS_LEN * ElevationAlgorithm.OUTPUT_ELEMENT_SIZE, bitmap.getSizeBytes());
        Assert.assertEquals(46, bitmap.getAreaRect().minLatitude, 0);
        Assert.assertEquals(7, bitmap.getAreaRect().minLongitude, 0);
    }
}
