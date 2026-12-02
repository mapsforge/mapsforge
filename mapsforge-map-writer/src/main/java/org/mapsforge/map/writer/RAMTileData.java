/*
 * Copyright 2010, 2011, 2012, 2013 mapsforge.org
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

import org.mapsforge.map.writer.model.TDNode;
import org.mapsforge.map.writer.model.TDWay;
import org.mapsforge.map.writer.model.TileData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class RAMTileData extends TileData {
    // The POIs and ways are collected in lists, which need much less memory than hash sets. They are
    // returned in the iteration order of a HashSet to which they were added in the same order, as when
    // they were stored in a HashSet, so such a set is created when they are requested.
    private final List<TDNode> pois;
    private final List<TDWay> ways;

    RAMTileData() {
        super();
        this.pois = new ArrayList<>();
        this.ways = new ArrayList<>();
    }

    /**
     * @param elements the elements in the order in which they were added
     * @return a HashSet with the elements, added one by one in the same order
     */
    private static <T> Set<T> toHashSet(List<T> elements) {
        // don't use new HashSet<>(elements): the initial capacity would differ and so could the iteration order
        Set<T> set = new HashSet<>();
        for (T element : elements) {
            set.add(element);
        }
        return set;
    }

    @Override
    public final void addPOI(TDNode poi) {
        this.pois.add(poi);
    }

    @Override
    public final void addWay(TDWay way) {
        this.ways.add(way);
    }

    @Override
    public final Map<Byte, List<TDNode>> poisByZoomlevel(byte minValidZoomlevel, byte maxValidZoomlevel) {
        HashMap<Byte, List<TDNode>> poisByZoomlevel = new HashMap<>();
        for (TDNode poi : toHashSet(this.pois)) {
            byte zoomlevel = poi.getZoomAppear();
            if (zoomlevel > maxValidZoomlevel) {
                continue;
            }
            if (zoomlevel < minValidZoomlevel) {
                zoomlevel = minValidZoomlevel;
            }
            List<TDNode> group = poisByZoomlevel.get(Byte.valueOf(zoomlevel));
            if (group == null) {
                group = new ArrayList<>();
            }
            group.add(poi);
            poisByZoomlevel.put(Byte.valueOf(zoomlevel), group);
        }

        return poisByZoomlevel;
    }

    @Override
    public final Map<Byte, List<TDWay>> waysByZoomlevel(byte minValidZoomlevel, byte maxValidZoomlevel) {
        HashMap<Byte, List<TDWay>> waysByZoomlevel = new HashMap<>();
        for (TDWay way : toHashSet(this.ways)) {
            byte zoomlevel = way.getMinimumZoomLevel();
            if (zoomlevel > maxValidZoomlevel) {
                continue;
            }
            if (zoomlevel < minValidZoomlevel) {
                zoomlevel = minValidZoomlevel;
            }
            List<TDWay> group = waysByZoomlevel.get(Byte.valueOf(zoomlevel));
            if (group == null) {
                group = new ArrayList<>();
            }
            group.add(way);
            waysByZoomlevel.put(Byte.valueOf(zoomlevel), group);
        }

        return waysByZoomlevel;
    }
}
