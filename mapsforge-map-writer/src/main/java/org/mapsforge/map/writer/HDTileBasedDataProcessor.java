/*
 * Copyright 2010, 2011, 2012, 2013 mapsforge.org
 * Copyright 2015 lincomatic
 * Copyright 2017-2019 devemux86
 * Copyright 2017-2018 Gustl22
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
package org.mapsforge.map.writer;

import org.mapsforge.map.writer.model.MapWriterConfiguration;
import org.mapsforge.map.writer.model.TDNode;
import org.mapsforge.map.writer.model.TDRelation;
import org.mapsforge.map.writer.model.TDWay;
import org.mapsforge.map.writer.model.TileCoordinate;
import org.mapsforge.map.writer.model.TileData;
import org.mapsforge.map.writer.model.TileInfo;
import org.openstreetmap.osmosis.core.domain.v0_6.Node;
import org.openstreetmap.osmosis.core.domain.v0_6.Relation;
import org.openstreetmap.osmosis.core.domain.v0_6.Way;
import org.openstreetmap.osmosis.core.lifecycle.ReleasableIterator;
import org.openstreetmap.osmosis.core.store.IndexedObjectStore;
import org.openstreetmap.osmosis.core.store.IndexedObjectStoreReader;
import org.openstreetmap.osmosis.core.store.NoSuchIndexElementException;
import org.openstreetmap.osmosis.core.store.SimpleObjectStore;
import org.openstreetmap.osmosis.core.store.SingleClassObjectSerializationFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import gnu.trove.iterator.TLongIterator;
import gnu.trove.list.array.TLongArrayList;
import gnu.trove.map.TLongObjectMap;
import gnu.trove.map.hash.TLongObjectHashMap;
import gnu.trove.set.hash.TLongHashSet;

/**
 * A TileBasedDataStore that uses the hard disk as storage device for temporary data structures.
 */
public final class HDTileBasedDataProcessor extends BaseTileBasedDataProcessor {

    /**
     * Creates a new {@link HDTileBasedDataProcessor}.
     *
     * @param configuration the configuration
     * @return a new instance of a {@link HDTileBasedDataProcessor}
     */
    public static HDTileBasedDataProcessor newInstance(MapWriterConfiguration configuration) {
        return new HDTileBasedDataProcessor(configuration);
    }

    /**
     * Tiles are requested row by row, so a way that crosses tile borders is requested again for the neighboring tiles,
     * also in the next row. Reading a way from the stores takes an index lookup for each of its nodes, so the most
     * recently read ways are kept, up to about this many bytes of heap.
     */
    private static final int WAY_CACHE_MAX_BYTES = 64 * 1024 * 1024;

    final TLongObjectMap<List<TDRelation>> additionalRelationTags;
    final TLongObjectMap<TDWay> virtualWays;
    private final IndexedObjectStore<Node> indexedNodeStore;
    private final IndexedObjectStore<Way> indexedWayStore;

    private IndexedObjectStoreReader<Node> nodeIndexReader;
    private final SimpleObjectStore<Relation> relationStore;

    private final HDTileData[][][] tileData;
    private IndexedObjectStoreReader<Way> wayIndexReader;

    private final SimpleObjectStore<Way> wayStore;

    // prepared ways by id, least recently used first
    private final LinkedHashMap<Long, CachedWay> wayCache = new LinkedHashMap<>(16, 0.75f, true);
    private long wayCacheBytes;

    private HDTileBasedDataProcessor(MapWriterConfiguration configuration) {
        super(configuration);
        this.indexedNodeStore = new IndexedObjectStore<>(new SingleClassObjectSerializationFactory(Node.class),
                "idxNodes");
        this.indexedWayStore = new IndexedObjectStore<>(new SingleClassObjectSerializationFactory(Way.class), "idxWays");
        // indexedRelationStore = new IndexedObjectStore<Relation>(
        // new SingleClassObjectSerializationFactory(
        // Relation.class), "idxWays");
        this.wayStore = new SimpleObjectStore<>(new SingleClassObjectSerializationFactory(Way.class), "heapWays", true);
        this.relationStore = new SimpleObjectStore<>(new SingleClassObjectSerializationFactory(Relation.class),
                "heapRelations", true);

        this.tileData = new HDTileData[this.zoomIntervalConfiguration.getNumberOfZoomIntervals()][][];
        for (int i = 0; i < this.zoomIntervalConfiguration.getNumberOfZoomIntervals(); i++) {
            this.tileData[i] = new HDTileData[this.tileGridLayouts[i].getAmountTilesHorizontal()][this.tileGridLayouts[i]
                    .getAmountTilesVertical()];
        }
        this.virtualWays = new TLongObjectHashMap<>();
        this.additionalRelationTags = new TLongObjectHashMap<>();
    }

    @Override
    public void addNode(Node node) {
        super.addNode(node);
        this.indexedNodeStore.add(node.getId(), node);
        TDNode tdNode = TDNode.fromNode(node, this.preferredLanguages);
        addPOI(tdNode);
    }

    @Override
    public void addRelation(Relation relation) {
        super.addRelation(relation);
        this.relationStore.add(relation);
    }

    @Override
    public void addWay(Way way) {
        super.addWay(way);
        this.wayStore.add(way);
        this.indexedWayStore.add(way.getId(), way);
        this.maxWayID = Math.max(way.getId(), this.maxWayID);
    }

    @Override
    public void close() {
        this.indexedNodeStore.close();
        this.indexedWayStore.close();
        this.wayStore.close();
        this.relationStore.close();
    }

    // TODO add accounting of average number of tiles per way
    @Override
    public void complete() {
        this.indexedNodeStore.complete();
        this.nodeIndexReader = this.indexedNodeStore.createReader();

        this.indexedWayStore.complete();
        this.wayIndexReader = this.indexedWayStore.createReader();

        LOGGER.info("handle coastlines" +
                (this.tagValues ? " and implicit way relations..." : "..."));
        // Prepare implicit way relations
        // (should be done here, before handling ways, although
        // the WayHandler does only process ids in HD Processor)
        long nWays = 0;
        ReleasableIterator<Way> wayReader = this.wayStore.iterate();
        while (wayReader.hasNext()) {
            if (this.progressLogs) {
                if (++nWays % 10000 == 0) {
                    System.out.print("Ways: " + this.nfCounts.format(nWays)
                            + " / " + this.nfCounts.format(getWaysNumber()) + "\r");
                }
            }

            Way way = wayReader.next();
            // reading the nodes of a way takes an index lookup each, so read them only where they are needed
            if (!needsImplicitWayRelationPreparation(way)) {
                continue;
            }
            TDWay tdWay = TDWay.fromWay(way, this, this.preferredLanguages);
            if (tdWay == null) {
                continue;
            }
            prepareImplicitWayRelations(tdWay);
        }

        // handle implicit relations
        handleImplicitWayRelations();

        LOGGER.info("handle relations...");
        ReleasableIterator<Relation> relationReader = this.relationStore.iterate();
        RelationHandler relationHandler = new RelationHandler();
        while (relationReader.hasNext()) {
            Relation entry = relationReader.next();
            TDRelation tdRelation = TDRelation.fromRelation(entry, this, this.preferredLanguages);
            relationHandler.execute(tdRelation);
        }

        LOGGER.info("handle ways...");
        wayReader = this.wayStore.iterate();
        WayHandler wayHandler = new WayHandler();
        while (wayReader.hasNext()) {
            Way way = wayReader.next();
            TDWay tdWay = TDWay.fromWay(way, this, this.preferredLanguages);
            if (tdWay == null) {
                continue;
            }

            // #HDstoreData: handled here only for tag count - handled for writing in method: fromHDTileData()
            List<TDRelation> associatedRelations = this.additionalRelationTags.get(tdWay.getId());
            if (associatedRelations != null) {
                for (TDRelation tileDataRelation : associatedRelations) {
                    tdWay.mergeRelationInformation(tileDataRelation);
                }
            }

            wayHandler.execute(tdWay);
        }

        OSMTagMapping.getInstance().optimizePoiOrdering(this.histogramPoiTags);
        OSMTagMapping.getInstance().optimizeWayOrdering(this.histogramWayTags);
    }

    @Override
    public Set<TDWay> getCoastLines(TileCoordinate tc) {
        if (tc.getZoomlevel() <= TileInfo.TILE_INFO_ZOOMLEVEL) {
            return Collections.emptySet();
        }
        TileCoordinate correspondingOceanTile = tc.translateToZoomLevel(TileInfo.TILE_INFO_ZOOMLEVEL).get(0);

        if (this.wayIndexReader == null) {
            throw new IllegalStateException("way store not accessible, call complete() first");
        }

        TLongHashSet coastlines = this.tilesToCoastlines.get(correspondingOceanTile);
        if (coastlines == null) {
            return Collections.emptySet();
        }

        TLongIterator it = coastlines.iterator();
        HashSet<TDWay> coastlinesAsTDWay = new HashSet<>(coastlines.size());
        while (it.hasNext()) {
            long id = it.next();
            TDWay tdWay = null;
            try {
                tdWay = TDWay.fromWay(this.wayIndexReader.get(id), this, this.preferredLanguages);
            } catch (NoSuchIndexElementException e) {
                LOGGER.finer("coastline way non-existing" + id);
            }
            if (tdWay != null) {
                coastlinesAsTDWay.add(tdWay);
            }
        }
        return coastlinesAsTDWay;
    }

    @Override
    public synchronized List<TDWay> getInnerWaysOfMultipolygon(long outerWayID) {
        TLongArrayList innerwayIDs = this.outerToInnerMapping.get(outerWayID);
        if (innerwayIDs == null) {
            return null;
        }
        return getInnerWaysOfMultipolygon(innerwayIDs.toArray());
    }

    @Override
    public TDNode getNode(long id) {
        if (this.nodeIndexReader == null) {
            throw new IllegalStateException("node store not accessible, call complete() first");
        }

        try {
            return TDNode.fromNode(this.nodeIndexReader.get(id), this.preferredLanguages);
        } catch (NoSuchIndexElementException e) {
            LOGGER.finer("node cannot be found in index: " + id);
            return null;
        }
    }

    @Override
    public TileData getTile(int baseZoomIndex, int tileCoordinateX, int tileCoordinateY) {
        HDTileData hdt = getTileImpl(baseZoomIndex, tileCoordinateX, tileCoordinateY);
        if (hdt == null) {
            return null;
        }

        return fromHDTileData(hdt);
    }

    @Override
    public TDWay getWay(long id) {
        if (this.wayIndexReader == null) {
            throw new IllegalStateException("way store not accessible, call complete() first");
        }

        try {
            return TDWay.fromWay(this.wayIndexReader.get(id), this, this.preferredLanguages);
        } catch (NoSuchIndexElementException e) {
            LOGGER.finer("way cannot be found in index: " + id);
            return null;
        }
    }

    @Override
    protected HDTileData getTileImpl(int zoom, int tileX, int tileY) {
        int tileCoordinateXIndex = tileX - this.tileGridLayouts[zoom].getUpperLeft().getX();
        int tileCoordinateYIndex = tileY - this.tileGridLayouts[zoom].getUpperLeft().getY();
        // check for valid range
        if (tileCoordinateXIndex < 0 || tileCoordinateYIndex < 0 || this.tileData[zoom].length <= tileCoordinateXIndex
                || this.tileData[zoom][tileCoordinateXIndex].length <= tileCoordinateYIndex) {
            return null;
        }

        HDTileData td = this.tileData[zoom][tileCoordinateXIndex][tileCoordinateYIndex];
        if (td == null) {
            td = new HDTileData();
            this.tileData[zoom][tileCoordinateXIndex][tileCoordinateYIndex] = td;
        }

        return td;
    }

    @Override
    protected void handleAdditionalRelationTags(TDWay way, TDRelation relation) {
        List<TDRelation> associatedRelations = this.additionalRelationTags.get(way.getId());
        if (associatedRelations == null) {
            associatedRelations = new ArrayList<>();
            this.additionalRelationTags.put(way.getId(), associatedRelations);
        }
        // Only the relation's tags, name and ref are merged into the way later. Its member ways were
        // read from disk for this relation alone, so do not keep them alive for the rest of the run.
        associatedRelations.add(relation.withoutMemberWays());
    }

    @Override
    protected void handleVirtualInnerWay(TDWay virtualWay) {
        this.virtualWays.put(virtualWay.getId(), virtualWay);
    }

    @Override
    protected void handleVirtualOuterWay(TDWay virtualWay) {
        this.virtualWays.put(virtualWay.getId(), virtualWay);
    }

    private RAMTileData fromHDTileData(HDTileData hdt) {
        final RAMTileData td = new RAMTileData();
        TLongIterator it = hdt.getPois().iterator();
        while (it.hasNext()) {
            td.addPOI(TDNode.fromNode(this.nodeIndexReader.get(it.next()), this.preferredLanguages));
        }

        it = hdt.getWays().iterator();
        while (it.hasNext()) {
            TDWay way = null;
            long id = it.next();

            CachedWay cachedWay = this.wayCache.get(id);
            if (cachedWay != null) {
                td.addWay(cachedWay.toWay());
                continue;
            }

            boolean virtual = false;
            try {
                way = TDWay.fromWay(this.wayIndexReader.get(id), this, this.preferredLanguages);
                td.addWay(way);
            } catch (NoSuchIndexElementException e) {
                // is it a virtual way?
                way = this.virtualWays.get(id);
                if (way != null) {
                    virtual = true;
                    td.addWay(way);
                } else {
                    LOGGER.finer("referenced way non-existing" + id);
                }
            }

            if (way != null) {
                // #HDstoreData: additional processing of data only in HD processor
                addImplicitRelationInformation(way);

                if (this.outerToInnerMapping.contains(way.getId())) {
                    way.setShape(TDWay.MULTI_POLYGON);
                }

                List<TDRelation> associatedRelations = this.additionalRelationTags.get(id);
                if (associatedRelations != null) {
                    for (TDRelation tileDataRelation : associatedRelations) {
                        way.mergeRelationInformation(tileDataRelation);
                    }
                }

                // virtual ways are in memory already
                if (!virtual) {
                    cacheWay(new CachedWay(way));
                }
            }
        }

        return td;
    }

    private void cacheWay(CachedWay way) {
        if (way.getSize() > WAY_CACHE_MAX_BYTES) {
            return;
        }
        this.wayCache.put(way.getId(), way);
        this.wayCacheBytes += way.getSize();
        Iterator<CachedWay> eldest = this.wayCache.values().iterator();
        while (this.wayCacheBytes > WAY_CACHE_MAX_BYTES) {
            this.wayCacheBytes -= eldest.next().getSize();
            eldest.remove();
        }
    }

    /**
     * A prepared way in the way cache. Writing a way uses only the ids and coordinates of its nodes, so the nodes are
     * kept as two longs each instead of as {@link TDNode} objects.
     */
    private static final class CachedWay {
        // the way data, without nodes
        private final TDWay way;
        // for each node, its id and its packed coordinates
        private final long[] nodes;

        CachedWay(TDWay way) {
            this.way = new TDWay(way.getId(), way.getLayer(), way.getName(), way.getHouseNumber(), way.getRef(),
                    way.getTags(), way.getShape(), null);
            TDNode[] wayNodes = way.getWayNodes();
            this.nodes = new long[2 * wayNodes.length];
            for (int i = 0; i < wayNodes.length; i++) {
                this.nodes[2 * i] = wayNodes[i].getId();
                this.nodes[2 * i + 1] = ((long) wayNodes[i].getLatitude() << 32)
                        | (wayNodes[i].getLongitude() & 0xFFFFFFFFL);
            }
        }

        long getId() {
            return this.way.getId();
        }

        int getNodeCount() {
            return this.nodes.length / 2;
        }

        /**
         * @return the estimated heap size in bytes: the two longs per node, plus about 256 bytes for the way itself,
         *         its tags and its cache entry
         */
        long getSize() {
            return 8L * this.nodes.length + 256;
        }

        /**
         * Returns a new way with the cached data. Writing a tile may mark the way it got as invalid for that tile only,
         * so each tile gets its own way.
         */
        TDWay toWay() {
            TDNode[] wayNodes = new TDNode[getNodeCount()];
            for (int i = 0; i < wayNodes.length; i++) {
                long coordinates = this.nodes[2 * i + 1];
                wayNodes[i] = new TDNode(this.nodes[2 * i], (int) (coordinates >> 32), (int) coordinates, (short) 0,
                        (byte) 0, null, null, Collections.emptyMap());
            }
            return new TDWay(this.way.getId(), this.way.getLayer(), this.way.getName(), this.way.getHouseNumber(),
                    this.way.getRef(), this.way.getTags(), this.way.getShape(), wayNodes);
        }
    }

    private List<TDWay> getInnerWaysOfMultipolygon(long[] innerWayIDs) {
        if (innerWayIDs == null) {
            return Collections.emptyList();
        }
        List<TDWay> res = new ArrayList<>();
        for (long id : innerWayIDs) {
            TDWay current = null;
            try {
                current = TDWay.fromWay(this.wayIndexReader.get(id), this, this.preferredLanguages);
            } catch (NoSuchIndexElementException e) {
                current = this.virtualWays.get(id);
                if (current == null) {
                    LOGGER.fine("multipolygon with outer way id " + id + " references non-existing inner way " + id);
                    continue;
                }
            }

            res.add(current);
        }

        return res;
    }
}
