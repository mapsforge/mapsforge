/*
 * Copyright 2010, 2011, 2012, 2013 mapsforge.org
 * Copyright 2015 lincomatic
 * Copyright 2017-2019 Gustl22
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
package org.mapsforge.map.writer.model;

import org.mapsforge.core.util.LatLongUtils;
import org.mapsforge.map.writer.OSMTagMapping;
import org.mapsforge.map.writer.util.GeoUtils;
import org.mapsforge.map.writer.util.OSMUtils;
import org.openstreetmap.osmosis.core.domain.v0_6.Way;
import org.openstreetmap.osmosis.core.domain.v0_6.WayNode;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Represents an OSM way.
 */
public class TDWay {
    // TODO these constants are not necessary anymore
    /**
     * Represents a line.
     */
    public static final byte LINE = 0x0;

    /**
     * A simple closed polygon with holes.
     */
    public static final byte MULTI_POLYGON = 0x2;
    /**
     * A simple closed polygon.
     */
    public static final byte SIMPLE_POLYGON = 0x1;
    private static final Logger LOGGER = Logger.getLogger(TDWay.class.getName());
    private static final long[] NO_WAY_NODES = new long[0];

    /**
     * Packs the coordinates of a way node into one long, as a TDWay keeps them.
     *
     * @param latitude  the latitude in microdegrees
     * @param longitude the longitude in microdegrees
     * @return the latitude in the upper and the longitude in the lower 32 bits
     */
    public static long packCoordinates(int latitude, int longitude) {
        return ((long) latitude << 32) | (longitude & 0xFFFFFFFFL);
    }

    /**
     * @param coordinates coordinates packed with {@link #packCoordinates(int, int)}
     * @return the latitude in microdegrees
     */
    public static int unpackLatitude(long coordinates) {
        return (int) (coordinates >> 32);
    }

    /**
     * @param coordinates coordinates packed with {@link #packCoordinates(int, int)}
     * @return the longitude in microdegrees
     */
    public static int unpackLongitude(long coordinates) {
        return (int) coordinates;
    }

    private static long[] wayNodeIds(TDNode[] wayNodes) {
        if (wayNodes == null) {
            return NO_WAY_NODES;
        }
        long[] ids = new long[wayNodes.length];
        for (int i = 0; i < wayNodes.length; i++) {
            ids[i] = wayNodes[i].getId();
        }
        return ids;
    }

    private static long[] wayNodeCoordinates(TDNode[] wayNodes) {
        if (wayNodes == null) {
            return NO_WAY_NODES;
        }
        long[] coordinates = new long[wayNodes.length];
        for (int i = 0; i < wayNodes.length; i++) {
            coordinates[i] = packCoordinates(wayNodes[i].getLatitude(), wayNodes[i].getLongitude());
        }
        return coordinates;
    }

    /**
     * Creates a new TDWay from an osmosis way entity using the given NodeResolver.
     *
     * @param way                the way
     * @param resolver           the resolver
     * @param preferredLanguages the preferred language(s) or null if no preference
     * @return a new TDWay if it is valid, null otherwise
     */
    public static TDWay fromWay(Way way, NodeResolver resolver, List<String> preferredLanguages) {
        if (way == null)
            return null;

        SpecialTagExtractionResult ster = OSMUtils.extractSpecialFields(way, preferredLanguages);
        Map<Short, Object> knownWayTags = OSMUtils.extractKnownWayTags(way);

        // only ways with at least 2 way nodes are valid ways
        if (way.getWayNodes().size() >= 2) {
            boolean validWay = true;
            // retrieve the coordinates of the way nodes from the data store
            long[] wayNodeIds = new long[way.getWayNodes().size()];
            long[] wayNodeCoordinates = new long[wayNodeIds.length];
            int i = 0;
            for (WayNode waynode : way.getWayNodes()) {
                wayNodeIds[i] = waynode.getNodeId();
                wayNodeCoordinates[i] = resolver.getNodeCoordinates(waynode.getNodeId());
                if (wayNodeCoordinates[i] == NodeResolver.NO_COORDINATES) {
                    validWay = false;
                    LOGGER.finer("unknown way node: " + waynode.getNodeId() + " in way " + way.getId());
                }
                i++;
            }

            // for a valid way all way nodes must be existent in the input data
            if (validWay) {
                // mark the way as polygon if the first and the last way node are the same
                // and if the way has at least 4 way nodes
                byte shape = LINE;
                if (wayNodeIds[0] == wayNodeIds[wayNodeIds.length - 1]) {
                    if (wayNodeIds.length >= GeoUtils.MIN_NODES_POLYGON) {
                        if (OSMUtils.isArea(way)) {
                            shape = SIMPLE_POLYGON;
                        }
                    } else {
                        LOGGER.finer("Found closed polygon with fewer than 4 way nodes. Way-id: " + way.getId());
                        return null;
                    }
                }

                return new TDWay(way.getId(), ster.getLayer(), ster.getName(), ster.getHousenumber(), ster.getRef(),
                        knownWayTags, shape, wayNodeIds, wayNodeCoordinates);
            }
        }

        return null;
    }

    private final String houseNumber;
    private final long id;
    private boolean invalid;
    private final byte layer;
    private String name;
    private String ref;
    private boolean reversedInRelation;
    private byte shape;
    private Map<Short, Object> tags;

    // The ids and the packed coordinates (see packCoordinates()) of the way nodes, instead of a TDNode for each:
    // 16 bytes per way node instead of a 32 byte object and a reference. The arrays are never modified, so ways
    // made from the same nodes may share them.
    private final long[] wayNodeIds;
    private final long[] wayNodeCoordinates;

    /**
     * Constructor.
     *
     * @param id          the id
     * @param layer       the layer
     * @param name        the name if existent
     * @param houseNumber the house number if existent
     * @param ref         the ref if existent
     * @param tags        the tags (tag map contains optional values)
     * @param shape       the shape
     * @param wayNodes    the way nodes (only their ids and coordinates are kept)
     */
    public TDWay(long id, byte layer, String name, String houseNumber, String ref, Map<Short, Object> tags, byte shape,
                 TDNode[] wayNodes) {
        this(id, layer, name, houseNumber, ref, tags, shape, wayNodeIds(wayNodes), wayNodeCoordinates(wayNodes));
    }

    /**
     * Constructor.
     *
     * @param id                 the id
     * @param layer              the layer
     * @param name               the name if existent
     * @param houseNumber        the house number if existent
     * @param ref                the ref if existent
     * @param tags               the tags (tag map contains optional values)
     * @param shape              the shape
     * @param wayNodeIds         the ids of the way nodes
     * @param wayNodeCoordinates the coordinates of the way nodes, packed with {@link #packCoordinates(int, int)};
     *                           both arrays are kept (not copied) and must not be modified afterwards
     */
    public TDWay(long id, byte layer, String name, String houseNumber, String ref, Map<Short, Object> tags, byte shape,
                 long[] wayNodeIds, long[] wayNodeCoordinates) {
        if (wayNodeIds.length != wayNodeCoordinates.length) {
            throw new IllegalArgumentException("different numbers of way node ids and coordinates: "
                    + wayNodeIds.length + " and " + wayNodeCoordinates.length);
        }
        this.id = id;
        this.layer = layer;
        this.name = name;
        this.houseNumber = houseNumber;
        this.ref = ref;
        this.tags = tags;
        this.shape = shape;
        this.wayNodeIds = wayNodeIds;
        this.wayNodeCoordinates = wayNodeCoordinates;
    }

    /**
     * Constructor.
     *
     * @param id          the id
     * @param layer       the layer
     * @param name        the name if existent
     * @param houseNumber the house number if existent
     * @param ref         the ref if existent
     * @param wayNodes    the way nodes (only their ids and coordinates are kept)
     */
    public TDWay(long id, byte layer, String name, String houseNumber, String ref, TDNode[] wayNodes) {
        this(id, layer, name, houseNumber, ref, null, LINE, wayNodes);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null) {
            return false;
        }
        if (getClass() != obj.getClass()) {
            return false;
        }
        TDWay other = (TDWay) obj;
        if (this.id != other.id) {
            return false;
        }
        return true;
    }

    /**
     * @return the house number
     */
    public String getHouseNumber() {
        return this.houseNumber;
    }

    /**
     * @return the id
     */
    public long getId() {
        return this.id;
    }

    /**
     * @return the layer
     */
    public byte getLayer() {
        return this.layer;
    }

    /**
     * @return the zoom level this entity appears first
     */
    public byte getMinimumZoomLevel() {
        return OSMTagMapping.getInstance().getZoomAppearWay(this.tags.keySet());
    }

    /**
     * @return the name
     */
    public String getName() {
        return this.name;
    }

    /**
     * @return the ref
     */
    public String getRef() {
        return this.ref;
    }

    /**
     * @return the shape
     */
    public byte getShape() {
        return this.shape;
    }

    /**
     * @return the tags
     */
    public Map<Short, Object> getTags() {
        return this.tags;
    }

    /**
     * @return the number of way nodes
     */
    public int getWayNodeCount() {
        return this.wayNodeIds.length;
    }

    /**
     * @param index the index of the way node
     * @return the id of the way node
     */
    public long getWayNodeId(int index) {
        return this.wayNodeIds[index];
    }

    /**
     * @param index the index of the way node
     * @return the coordinates of the way node, packed with {@link #packCoordinates(int, int)}
     */
    public long getWayNodeCoordinates(int index) {
        return this.wayNodeCoordinates[index];
    }

    /**
     * @param index the index of the way node
     * @return the latitude of the way node in microdegrees
     */
    public int getWayNodeLatitude(int index) {
        return unpackLatitude(this.wayNodeCoordinates[index]);
    }

    /**
     * @param index the index of the way node
     * @return the longitude of the way node in microdegrees
     */
    public int getWayNodeLongitude(int index) {
        return unpackLongitude(this.wayNodeCoordinates[index]);
    }

    /**
     * Copies the ids and the packed coordinates of the way nodes into the given arrays.
     *
     * @param ids         the array for the ids
     * @param coordinates the array for the coordinates
     * @param offset      the index in both arrays for the first copied way node
     * @param reversed    true to copy the way nodes in reverse order
     */
    public void copyWayNodes(long[] ids, long[] coordinates, int offset, boolean reversed) {
        int n = this.wayNodeIds.length;
        if (reversed) {
            for (int i = 0; i < n; i++) {
                ids[offset + i] = this.wayNodeIds[n - 1 - i];
                coordinates[offset + i] = this.wayNodeCoordinates[n - 1 - i];
            }
        } else {
            System.arraycopy(this.wayNodeIds, 0, ids, offset, n);
            System.arraycopy(this.wayNodeCoordinates, 0, coordinates, offset, n);
        }
    }

    /**
     * Creates TDNode objects for the way nodes. The way keeps only the ids and coordinates of its nodes, so each call
     * creates a new array and a new TDNode for every way node; use {@link #getWayNodeCount()},
     * {@link #getWayNodeId(int)}, {@link #getWayNodeLatitude(int)} and {@link #getWayNodeLongitude(int)} instead
     * where possible.
     *
     * @return new nodes with the ids and coordinates of the way nodes and no other attributes
     */
    public TDNode[] getWayNodes() {
        TDNode[] wayNodes = new TDNode[this.wayNodeIds.length];
        for (int i = 0; i < wayNodes.length; i++) {
            wayNodes[i] = new TDNode(this.wayNodeIds[i], getWayNodeLatitude(i), getWayNodeLongitude(i), (short) 0,
                    (byte) 0, null, null, Collections.<Short, Object>emptyMap());
        }
        return wayNodes;
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + (int) (this.id ^ (this.id >>> 32));
        return result;
    }

    /**
     * @return true, if the way has tags
     */
    public boolean hasTags() {
        return this.tags != null && this.tags.size() > 0;
    }

    /**
     * @return true, if the way represents a coastline
     */
    public boolean isCoastline() {
        List<OSMTag> osmTags = OSMTagMapping.getInstance().getWayTags(this.tags.keySet());
        for (OSMTag tag : osmTags) {
            if (tag.isCoastline()) {
                return true;
            }
        }

        return false;
    }

    /**
     * @return true, if the way has a tag that forces a closed way to be a polygon line (instead of an area)
     */
    public boolean isForcePolygonLine() {
        if (!hasTags()) {
            return false;
        }
        List<OSMTag> osmTags = OSMTagMapping.getInstance().getWayTags(this.tags.keySet());
        for (OSMTag tag : osmTags) {
            if (tag.isForcePolygonLine()) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the invalid
     */
    public boolean isInvalid() {
        return this.invalid;
    }

    /**
     * @return true, if the way represents a part element
     */
    public boolean isPartElement() {
        List<OSMTag> osmTags = OSMTagMapping.getInstance().getWayTags(this.tags.keySet());
        for (OSMTag tag : osmTags) {
            // May add more tags
            if (tag.isBuildingPart()) {
                return true;
            }
        }

        return false;
    }

    /**
     * @return true, if the way is relevant for rendering
     */
    public boolean isRenderRelevant() {
        return hasTags() || getName() != null && !getName().isEmpty() || getRef() != null && !getRef().isEmpty();
    }

    /**
     * @return true, if the way nodes have been reversed with respect to a particular relation
     */
    public boolean isReversedInRelation() {
        return this.reversedInRelation;
    }

    /**
     * @return true, if the way represents a root element
     */
    public boolean isRootElement() {
        List<OSMTag> osmTags = OSMTagMapping.getInstance().getWayTags(this.tags.keySet());
        for (OSMTag tag : osmTags) {
            // May add more tags
            if (tag.isBuilding()) {
                return true;
            }
        }

        return false;
    }

    /**
     * @return true, if the way has at least 4 coordinates and the first and last coordinate are equal
     */
    public boolean isValidClosedLine() {
        return this.wayNodeIds.length >= GeoUtils.MIN_NODES_POLYGON
                && this.wayNodeIds[0] == this.wayNodeIds[this.wayNodeIds.length - 1];
    }

    /**
     * Merges tags from a relation with the tags of this way and puts the result into the way tags of this way.
     *
     * @param relation the relation
     */
    public void mergeRelationInformation(TDRelation relation) {
        if (relation.hasTags()) {
            addTags(relation.getTags());
        }
        if (getName() == null && relation.getName() != null) {
            setName(relation.getName());
        }
        if (getRef() == null && relation.getRef() != null) {
            setRef(relation.getRef());
        }
    }

    /**
     * @param invalid the invalid to set
     */
    public void setInvalid(boolean invalid) {
        this.invalid = invalid;
    }

    /**
     * @param name the name to set
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * @param ref the ref to set
     */
    public void setRef(String ref) {
        this.ref = ref;
    }

    /**
     * @param reversedInRelation set the flag that indicates whether the order of the way nodes are reversed by a particular relation
     */
    public void setReversedInRelation(boolean reversedInRelation) {
        this.reversedInRelation = reversedInRelation;
    }

    /**
     * @param shape the shape to set
     */
    public void setShape(byte shape) {
        this.shape = shape;
    }

    /**
     * @param tags the tags to set
     */
    public void setTags(Map<Short, Object> tags) {
        this.tags = tags;
    }

    @Override
    public String toString() {
        return "TDWay [id=" + this.id
                + (this.wayNodeIds.length > 0 ? (", latitude=" + LatLongUtils.microdegreesToDegrees(getWayNodeLatitude(0))
                + ", longitude=" + LatLongUtils.microdegreesToDegrees(getWayNodeLongitude(0))) : "")
                + ", name=" + this.name + ", tags=" + Arrays.toString(this.tags.keySet().toArray()) + ", polygon=" + this.shape + "]";
    }

    public String toStringDetailed() {
        return "TDWay [id=" + this.id
                + (this.wayNodeIds.length > 0 ? (", latitude=" + LatLongUtils.microdegreesToDegrees(getWayNodeLatitude(0))
                + ", longitude=" + LatLongUtils.microdegreesToDegrees(getWayNodeLongitude(0))) : "")
                + ", name=" + this.name + ", tags=" + OSMUtils.tagsToString(this.tags, true) + ", polygon=" + this.shape + "]";
    }

    private void addTags(Map<Short, Object> addendum) {
        if (this.tags == null) {
            this.tags = addendum;
        } else if (addendum != null) {
            tags.putAll(addendum);
        }
    }
}
