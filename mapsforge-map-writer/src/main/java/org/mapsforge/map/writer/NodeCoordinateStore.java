/*
 * Copyright 2026 Kuang-che Wu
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

import java.util.Arrays;

import gnu.trove.map.hash.TLongLongHashMap;

/**
 * Maps node ids to a long value (the packed coordinates of a node).
 * <p>
 * As long as the ids are added in strictly increasing order, as in PBF files that are sorted by id, the entries are
 * appended to chunked arrays, which need 16 bytes per node, while a hash map needs about twice as much and even more
 * while it grows. When an id is added that is not larger than the previous one, all entries are moved to a hash map,
 * which is used from then on.
 * <p>
 * A lookup first looks next to the last id that was found, as the nodes of a way often have consecutive ids, and
 * otherwise searches all entries by binary search. Each id is stored next to its value, so finding the id also brings
 * its value into the cache.
 * <p>
 * Not thread safe, not even for concurrent lookups, which remember the last position.
 */
final class NodeCoordinateStore {
    // chunks of 2^14 entries are arrays of 256 KB, which G1 never allocates as humongous objects (it does so for
    // arrays of half a region or more, and regions have at least 1 MB)
    private static final int CHUNK_BITS = 14;
    private static final int CHUNK_SIZE = 1 << CHUNK_BITS;
    private static final int CHUNK_MASK = CHUNK_SIZE - 1;

    private final long noValue;

    // used while the ids are added in increasing order: chunks of entries, each an id followed by its value, so
    // that the value is in the same cache line as the id that was found
    private long[][] entries = new long[16][];
    private long size;
    private long firstId;
    private long lastId;
    // the position of the last id found by get(), -1 if there is none
    private long lastFound = -1;

    // used after an id was added out of order
    private TLongLongHashMap map;

    /**
     * @param noValue the value returned by {@link #get(long)} for an unknown id
     */
    NodeCoordinateStore(long noValue) {
        this.noValue = noValue;
    }

    /**
     * @param id the node id
     * @return the value stored for the id or the no value given to the constructor if there is none
     */
    long get(long id) {
        if (this.map != null) {
            return this.map.get(id);
        }
        if (this.size == 0 || id < this.firstId || id > this.lastId) {
            return this.noValue;
        }
        // the nodes of a way often have consecutive ids: first look next to the last id that was found
        long last = this.lastFound;
        if (last >= 0) {
            if (last + 1 < this.size && idAt(last + 1) == id) {
                this.lastFound = last + 1;
                return valueAt(last + 1);
            }
            if (last > 0 && idAt(last - 1) == id) {
                this.lastFound = last - 1;
                return valueAt(last - 1);
            }
        }
        long low = 0;
        long high = this.size - 1;
        while (low <= high) {
            long mid = (low + high) >>> 1;
            long midId = idAt(mid);
            if (midId < id) {
                low = mid + 1;
            } else if (midId > id) {
                high = mid - 1;
            } else {
                this.lastFound = mid;
                return valueAt(mid);
            }
        }
        return this.noValue;
    }

    private long idAt(long position) {
        return this.entries[(int) (position >>> CHUNK_BITS)][(int) (position & CHUNK_MASK) << 1];
    }

    private long valueAt(long position) {
        return this.entries[(int) (position >>> CHUNK_BITS)][((int) (position & CHUNK_MASK) << 1) + 1];
    }

    /**
     * @return a description of the store for the log
     */
    String statistics() {
        if (this.map != null) {
            return this.map.size() + " nodes in a hash map (the ids were not increasing)";
        }
        return this.size + " nodes in sorted arrays";
    }

    /**
     * Stores a value for an id, replacing a previous value for the same id.
     *
     * @param id    the node id
     * @param value the value
     */
    void put(long id, long value) {
        if (this.map == null && this.size > 0 && id <= this.lastId) {
            moveToMap();
        }
        if (this.map != null) {
            this.map.put(id, value);
            return;
        }
        if (this.size == 0) {
            this.firstId = id;
        }
        int chunk = (int) (this.size >>> CHUNK_BITS);
        int offset = (int) (this.size & CHUNK_MASK);
        if (offset == 0) {
            if (chunk == this.entries.length) {
                this.entries = Arrays.copyOf(this.entries, chunk * 2);
            }
            this.entries[chunk] = new long[2 * CHUNK_SIZE];
        }
        this.entries[chunk][offset << 1] = id;
        this.entries[chunk][(offset << 1) + 1] = value;
        this.lastId = id;
        this.size++;
    }

    /**
     * @return the number of entries
     */
    long size() {
        return this.map != null ? this.map.size() : this.size;
    }

    private void moveToMap() {
        this.map = new TLongLongHashMap((int) Math.min(Integer.MAX_VALUE / 2, Math.max(10, this.size * 2)), 0.75f,
                this.noValue, this.noValue);
        for (long i = 0; i < this.size; i++) {
            this.map.put(idAt(i), valueAt(i));
        }
        this.entries = null;
        this.size = 0;
    }
}
