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

import org.junit.Assert;
import org.junit.Test;

import java.util.Random;

import gnu.trove.map.hash.TLongLongHashMap;

/**
 * Compares {@link NodeCoordinateStore} with a {@link TLongLongHashMap}.
 */
public class NodeCoordinateStoreTest {
    private static final long NO_VALUE = Long.MIN_VALUE;

    private final NodeCoordinateStore store = new NodeCoordinateStore(NO_VALUE);
    private final TLongLongHashMap expected = new TLongLongHashMap(10, 0.75f, NO_VALUE, NO_VALUE);
    private final Random random = new Random(1);
    private long minId = Long.MAX_VALUE;
    private long maxId = Long.MIN_VALUE;

    private void put(long id) {
        long value = this.random.nextLong();
        this.store.put(id, value);
        this.expected.put(id, value);
        this.minId = Math.min(this.minId, id);
        this.maxId = Math.max(this.maxId, id);
    }

    private void putAll(long[] ids) {
        for (long id : ids) {
            put(id);
        }
    }

    private void assertGet(long id) {
        Assert.assertEquals("id " + id, this.expected.get(id), this.store.get(id));
    }

    /**
     * Looks up all stored ids, their neighbors and random ids in and around the range of the stored ids.
     */
    private void assertAll() {
        Assert.assertEquals(this.expected.size(), this.store.size());
        for (long id : this.expected.keys()) {
            assertGet(id);
            assertGet(id - 1);
            assertGet(id + 1);
        }
        for (long id : new long[]{0, 1, -1, Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE, Long.MAX_VALUE - 1}) {
            assertGet(id);
        }
        if (this.expected.isEmpty()) {
            return;
        }
        long span = this.maxId - this.minId;
        for (int i = 0; i < 10000; i++) {
            // in the range (an unsigned span) and a bit outside
            long id = this.minId + (span <= 0 ? this.random.nextLong() : (long) (this.random.nextDouble() * span));
            assertGet(id);
            assertGet(this.minId - 1 - this.random.nextInt(100));
            assertGet(this.maxId + 1 + this.random.nextInt(100));
        }
    }

    @Test
    public void emptyStore() {
        assertAll();
    }

    @Test
    public void singleId() {
        put(42);
        assertAll();
    }

    @Test
    public void increasingIds() {
        // more than one chunk, with gaps and negative ids
        long id = -500;
        for (int i = 0; i < 200000; i++) {
            id += 1 + this.random.nextInt(20);
            put(id);
        }
        assertAll();
    }

    @Test
    public void runsWithLargeGaps() {
        // runs of nearly consecutive ids, separated by gaps of up to 2^40, as in extracts of OSM data
        long id = 1;
        for (int run = 0; run < 300; run++) {
            int length = 1 + this.random.nextInt(2000);
            for (int i = 0; i < length; i++) {
                put(id);
                id += this.random.nextInt(10) < 8 ? 1 : 2 + this.random.nextInt(30);
            }
            id += (long) (this.random.nextDouble() * (1L << this.random.nextInt(41)));
        }
        assertAll();
    }

    @Test
    public void extremeIds() {
        // the span of the ids exceeds Long.MAX_VALUE
        putAll(new long[]{Long.MIN_VALUE + 1, -5, 0, 7, Long.MAX_VALUE - 1});
        assertAll();
    }

    @Test
    public void putsAfterGets() {
        // lookups between additions, as with nodes and ways mixed in the input
        long id = 1000;
        for (int i = 0; i < 20000; i++) {
            id += this.random.nextInt(100) == 0 ? (1L << this.random.nextInt(36)) : 1 + this.random.nextInt(4);
            put(id);
            if (i % 50 == 0) {
                assertGet(id);
                assertGet(id - 1);
                assertGet(id + 1);
                assertGet(this.minId + (long) (this.random.nextDouble() * (id - this.minId)));
            }
        }
        assertAll();
    }

    @Test
    public void lookupsNextToTheLastOne() {
        // the lookup next to the last found id must not look beyond the first and last entry (the arrays after the
        // last entry hold zeros)
        putAll(new long[]{-5, 5});
        assertGet(5);
        assertGet(0);
        assertGet(-5);
        assertGet(0);
        assertGet(-6);
        // ways: runs of consecutive ids forwards and backwards, with jumps and unknown ids in between
        for (long id = 10; id < 100000; id += this.random.nextInt(10) == 0 ? 2 + this.random.nextInt(50) : 1) {
            put(id);
        }
        for (int way = 0; way < 20000; way++) {
            long id = this.minId + (long) (this.random.nextDouble() * (this.maxId - this.minId));
            int step = this.random.nextBoolean() ? 1 : -1;
            for (int i = 0; i < 10; i++) {
                assertGet(id);
                id += step;
            }
        }
    }

    @Test
    public void repeatedIds() {
        // an id that is not larger than the last one moves all entries to the hash map
        putAll(new long[]{1, 2, 3, 3, 4});
        assertAll();
    }

    @Test
    public void unsortedIds() {
        for (int i = 0; i < 100000; i++) {
            put(i * 3L);
        }
        for (int i = 0; i < 50000; i++) {
            put(this.random.nextInt(1 << 22));
        }
        assertAll();
        Assert.assertTrue(this.store.statistics().contains("hash map"));
    }
}
