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
package org.mapsforge.map.writer.model;

import org.junit.Assert;
import org.junit.Test;
import org.openstreetmap.osmosis.core.domain.v0_6.CommonEntityData;
import org.openstreetmap.osmosis.core.domain.v0_6.OsmUser;
import org.openstreetmap.osmosis.core.domain.v0_6.Tag;
import org.openstreetmap.osmosis.core.domain.v0_6.Way;
import org.openstreetmap.osmosis.core.domain.v0_6.WayNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TDWayTest {
    // negative and extreme coordinates check that latitude and longitude are packed without mixing their bits
    private static final TDNode[] NODES = {
            node(1, 52000000, 13000000),
            node(-2, -89999999, -179999999),
            node(Long.MAX_VALUE, 90000000, 180000000),
            node(4, 0, -1),
            node(5, -1, 0),
            node(6, Integer.MAX_VALUE, Integer.MIN_VALUE)};

    private static TDNode node(long id, int latitude, int longitude) {
        return new TDNode(id, latitude, longitude, (short) 0, (byte) 0, null, null, Collections.emptyMap());
    }

    private static void assertWayNodes(TDNode[] expected, TDWay way) {
        Assert.assertEquals(expected.length, way.getWayNodeCount());
        for (int i = 0; i < expected.length; i++) {
            Assert.assertEquals(expected[i].getId(), way.getWayNodeId(i));
            Assert.assertEquals(expected[i].getLatitude(), way.getWayNodeLatitude(i));
            Assert.assertEquals(expected[i].getLongitude(), way.getWayNodeLongitude(i));
            Assert.assertEquals(TDWay.packCoordinates(expected[i].getLatitude(), expected[i].getLongitude()),
                    way.getWayNodeCoordinates(i));
        }
    }

    @Test
    public void testPackCoordinates() {
        int[] values = {0, 1, -1, 90000000, -90000000, 180000000, -180000000, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (int latitude : values) {
            for (int longitude : values) {
                long packed = TDWay.packCoordinates(latitude, longitude);
                Assert.assertEquals(latitude, TDWay.unpackLatitude(packed));
                Assert.assertEquals(longitude, TDWay.unpackLongitude(packed));
            }
        }
    }

    @Test
    public void testWayNodes() {
        TDWay way = new TDWay(7, (byte) 0, null, null, null, null, TDWay.LINE, NODES);
        assertWayNodes(NODES, way);

        // getWayNodes() creates new nodes with the same ids and coordinates
        TDNode[] wayNodes = way.getWayNodes();
        Assert.assertNotSame(wayNodes, way.getWayNodes());
        assertWayNodes(wayNodes, way);
        for (TDNode wayNode : wayNodes) {
            Assert.assertFalse(wayNode.isPOI());
        }

        // the array constructor keeps the arrays
        long[] ids = new long[NODES.length + 2];
        long[] coordinates = new long[NODES.length + 2];
        way.copyWayNodes(ids, coordinates, 1, false);
        Assert.assertEquals(0, ids[0]);
        Assert.assertEquals(0, ids[ids.length - 1]);
        long[] forward = new long[NODES.length];
        long[] forwardCoordinates = new long[NODES.length];
        System.arraycopy(ids, 1, forward, 0, NODES.length);
        System.arraycopy(coordinates, 1, forwardCoordinates, 0, NODES.length);
        assertWayNodes(NODES, new TDWay(8, (byte) 0, null, null, null, null, TDWay.LINE, forward, forwardCoordinates));

        TDNode[] reversedNodes = new TDNode[NODES.length];
        for (int i = 0; i < NODES.length; i++) {
            reversedNodes[i] = NODES[NODES.length - 1 - i];
        }
        long[] reversed = new long[NODES.length];
        long[] reversedCoordinates = new long[NODES.length];
        way.copyWayNodes(reversed, reversedCoordinates, 0, true);
        assertWayNodes(reversedNodes,
                new TDWay(9, (byte) 0, null, null, null, null, TDWay.LINE, reversed, reversedCoordinates));
    }

    @Test(expected = IllegalArgumentException.class)
    public void testDifferentArrayLengths() {
        new TDWay(1, (byte) 0, null, null, null, null, TDWay.LINE, new long[2], new long[3]);
    }

    @Test
    public void testIsValidClosedLine() {
        Assert.assertFalse(new TDWay(1, (byte) 0, null, null, null, NODES).isValidClosedLine());
        TDNode[] closed = {NODES[0], NODES[1], NODES[2], NODES[0]};
        Assert.assertTrue(new TDWay(1, (byte) 0, null, null, null, closed).isValidClosedLine());
        TDNode[] tooShort = {NODES[0], NODES[1], NODES[0]};
        Assert.assertFalse(new TDWay(1, (byte) 0, null, null, null, tooShort).isValidClosedLine());
        Assert.assertEquals(0, new TDWay(1, (byte) 0, null, null, null, null).getWayNodeCount());
    }

    private static Way way(long id, long... nodeIds) {
        List<WayNode> wayNodes = new ArrayList<>();
        for (long nodeId : nodeIds) {
            wayNodes.add(new WayNode(nodeId));
        }
        return new Way(new CommonEntityData(id, 1, new Date(0), OsmUser.NONE, 0, Collections.<Tag>emptyList()),
                wayNodes);
    }

    @Test
    public void testFromWay() {
        final Map<Long, TDNode> nodes = new HashMap<>();
        for (TDNode node : NODES) {
            nodes.put(node.getId(), node);
        }
        // a resolver that only resolves nodes and one that only resolves coordinates
        NodeResolver nodeResolver = new NodeResolver() {
            @Override
            public TDNode getNode(long id) {
                return nodes.get(id);
            }
        };
        NodeResolver coordinateResolver = new NodeResolver() {
            @Override
            public TDNode getNode(long id) {
                throw new UnsupportedOperationException();
            }

            @Override
            public long getNodeCoordinates(long id) {
                TDNode node = nodes.get(id);
                return node == null ? NO_COORDINATES : TDWay.packCoordinates(node.getLatitude(), node.getLongitude());
            }
        };

        for (NodeResolver resolver : new NodeResolver[]{nodeResolver, coordinateResolver}) {
            TDWay line = TDWay.fromWay(way(10, 1, -2, Long.MAX_VALUE, 4, 5, 6), resolver, null);
            assertWayNodes(NODES, line);
            Assert.assertEquals(TDWay.LINE, line.getShape());

            TDWay area = TDWay.fromWay(way(11, 1, -2, Long.MAX_VALUE, 1), resolver, null);
            assertWayNodes(new TDNode[]{NODES[0], NODES[1], NODES[2], NODES[0]}, area);
            Assert.assertEquals(TDWay.SIMPLE_POLYGON, area.getShape());

            // unknown node
            Assert.assertNull(TDWay.fromWay(way(12, 1, 3, 4), resolver, null));
            // closed way with fewer than 4 nodes
            Assert.assertNull(TDWay.fromWay(way(13, 1, 4, 1), resolver, null));
            // way with fewer than 2 nodes
            Assert.assertNull(TDWay.fromWay(way(14, 1), resolver, null));
        }
    }
}
