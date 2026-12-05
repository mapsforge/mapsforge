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

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * A compact map from tag ids to tag values that iterates in the order of a {@link HashMap}.
 * <p>
 * The tags of all ways, POIs and relations are kept until the map file is written. A HashMap needs a 48 byte object, a
 * table of at least 16 slots (80 bytes) and a 32 byte node for each entry, plus a 16 byte Short for each key above
 * 127. This map keeps the keys in a short[] and the values in an Object[] of the exact size of the map: a 32 byte
 * object and two arrays of 24 bytes for up to two entries (sizes with compressed references).
 * <p>
 * The tags are written in the iteration order of their map, so this map iterates in exactly the order of a HashMap
 * (with the default constructor) that got the same sequence of calls. It keeps the number of bins that the table of
 * that HashMap would have and its entries in the order in which the HashMap iterates them: by bin, and within a bin in
 * the order of the bin's list. As in the HashMap of JDK 25:
 * <ul>
 * <li>The bin of a key is {@code (h ^ (h >>> 16)) & (capacity - 1)} with {@code h = key.hashCode()}.</li>
 * <li>The first put() creates a table of 16 bins, unless the first call is a putAll(), which creates it with
 * {@code tableSizeFor(ceil(s / 0.75))} bins for a map of size s, which can be fewer than 16 (putMapEntries()).
 * This happens when the tags of a multipolygon relation are merged into the empty tag map of an outer way without
 * known tags (TDWay.addTags()). JDKs before 19 used {@code tableSizeFor((int) (s / 0.75f + 1))}; this map uses that
 * if the running JDK does.</li>
 * <li>A new key is appended to the list of its bin; a new value for a key keeps its position; a removed key that is
 * added again is appended again.</li>
 * <li>The capacity doubles when the size exceeds 0.75 times the capacity, and also in putAll() into a map with a table
 * while the size of the given map exceeds this threshold. It never shrinks, not even in remove() or clear().</li>
 * <li>A key added to a bin with 8 or more entries in a table of fewer than 64 bins doubles the capacity too
 * (treeifyBin()).</li>
 * <li>Doubling the capacity splits each bin into two lists that keep their order, so the new order is the old one,
 * sorted stably by the new bins.</li>
 * </ul>
 * In a table of 64 or more bins, a key added to a bin with 8 or more entries makes HashMap turn the bin into a tree,
 * which iterates in another order. This map doesn't simulate trees and logs a warning when a HashMap would create one.
 * It has the order of a HashMap as long as no 9 of its keys are in the same bin of a table of 64 bins at the same
 * time. Tag maps are much smaller: a map file can't hold more than 15 tags of a way or POI.
 * <p>
 * Keys must not be null. The map is not synchronized.
 */
public class TagMap extends AbstractMap<Short, Object> {
    private static final Logger LOGGER = Logger.getLogger(TagMap.class.getName());

    // as in java.util.HashMap
    private static final int DEFAULT_INITIAL_CAPACITY = 16;
    private static final float LOAD_FACTOR = 0.75f;
    private static final int MAXIMUM_CAPACITY = 1 << 30;
    private static final int MIN_TREEIFY_CAPACITY = 64;
    private static final int TREEIFY_THRESHOLD = 8;

    private static final boolean CEIL_PRESIZE = hashMapPresizesWithCeil();

    private static final short[] NO_IDS = new short[0];
    private static final Object[] NO_VALUES = new Object[0];

    // The keys as Short objects, created when first needed, so that forEach() doesn't create one for each key
    // above 127. Threads may race to create the same one; Short is immutable, so any of them can be used.
    private static final Short[] BOXED_IDS = new Short[1 << 16];

    private static boolean treeBinLogged;

    /**
     * Tells whether HashMap.putAll() into a map without a table creates the table for ceil(s / 0.75) entries, as in
     * JDK 19 and later, or for s / 0.75 + 1 entries, as in older JDKs. For 3 entries these are tables of 4 and 8 bins,
     * in which the keys 1, 2 and 4 iterate as 4, 1, 2 and as 1, 2, 4.
     */
    private static boolean hashMapPresizesWithCeil() {
        Map<Short, Object> source = new HashMap<>();
        source.put((short) 1, null);
        source.put((short) 2, null);
        source.put((short) 4, null);
        Map<Short, Object> map = new HashMap<>();
        map.putAll(source);
        return map.keySet().iterator().next() == 4;
    }

    /**
     * @param id a tag id
     * @return the tag id as a Short, the same object for each call with the same id
     */
    static Short box(short id) {
        int index = id & 0xFFFF;
        Short boxed = BOXED_IDS[index];
        if (boxed == null) {
            boxed = Short.valueOf(id);
            BOXED_IDS[index] = boxed;
        }
        return boxed;
    }

    private static int bin(short id, int capacity) {
        // HashMap.hash() of a Short
        int h = Short.hashCode(id);
        return (h ^ (h >>> 16)) & (capacity - 1);
    }

    /**
     * @return the size above which a HashMap table of the given number of bins is resized
     */
    private static int threshold(int capacity) {
        return (int) (capacity * LOAD_FACTOR);
    }

    /**
     * @return the number of bins of a HashMap table created by putAll() of a map of the given size into a HashMap
     * without a table
     */
    static int presizedCapacity(int size, boolean ceil) {
        int t;
        if (ceil) {
            double dt = Math.ceil(size / (double) LOAD_FACTOR);
            t = dt < (double) MAXIMUM_CAPACITY ? (int) dt : MAXIMUM_CAPACITY;
        } else {
            float ft = (float) size / LOAD_FACTOR + 1.0f;
            t = ft < (float) MAXIMUM_CAPACITY ? (int) ft : MAXIMUM_CAPACITY;
        }
        // HashMap.tableSizeFor()
        int n = -1 >>> Integer.numberOfLeadingZeros(t - 1);
        return n < 0 ? 1 : n >= MAXIMUM_CAPACITY ? MAXIMUM_CAPACITY : n + 1;
    }

    private static void logTreeBin() {
        if (!treeBinLogged) {
            treeBinLogged = true;
            LOGGER.warning("a tag map has more than 8 keys in one bin, its order can differ from that of a HashMap");
        }
    }

    // the number of bins of the table of the simulated HashMap, 0 if it has no table yet
    private int capacity;
    // the ids and values of the tags, in iteration order; the arrays have the size of the map
    private short[] tagIds = NO_IDS;
    private Object[] tagValues = NO_VALUES;

    /**
     * Creates an empty map, like {@code new HashMap<>()}.
     */
    public TagMap() {
        super();
    }

    @Override
    public void clear() {
        this.tagIds = NO_IDS;
        this.tagValues = NO_VALUES;
    }

    @Override
    public boolean containsKey(Object key) {
        return key instanceof Short && indexOf((Short) key) >= 0;
    }

    /**
     * Returns a new view of the entries each time. Its iterator creates a new entry for each element; use
     * {@link #forEach(BiConsumer)} where possible.
     */
    @Override
    public Set<Entry<Short, Object>> entrySet() {
        return new AbstractSet<Entry<Short, Object>>() {
            @Override
            public void clear() {
                TagMap.this.clear();
            }

            @Override
            public Iterator<Entry<Short, Object>> iterator() {
                return new EntryIterator();
            }

            @Override
            public int size() {
                return TagMap.this.size();
            }
        };
    }

    /**
     * Calls the action for each entry in iteration order, without creating objects.
     */
    @Override
    public void forEach(BiConsumer<? super Short, ? super Object> action) {
        short[] ids = this.tagIds;
        Object[] values = this.tagValues;
        for (int i = 0; i < ids.length; i++) {
            action.accept(box(ids[i]), values[i]);
        }
    }

    @Override
    public Object get(Object key) {
        if (!(key instanceof Short)) {
            return null;
        }
        int index = indexOf((Short) key);
        return index < 0 ? null : this.tagValues[index];
    }

    @Override
    public Object put(Short key, Object value) {
        return putTag(key.shortValue(), value);
    }

    /**
     * Same as {@link #put(Short, Object)}, without a Short object for the id.
     *
     * @param id    the tag id
     * @param value the tag value
     * @return the previous value of the tag, null if there was none
     */
    public Object putTag(short id, Object value) {
        int index = indexOf(id);
        if (index >= 0) {
            Object previous = this.tagValues[index];
            this.tagValues[index] = value;
            return previous;
        }

        if (this.capacity == 0) {
            this.capacity = DEFAULT_INITIAL_CAPACITY;
        }
        // append the id to its bin: insert it after the entries of all bins up to its own
        int bin = bin(id, this.capacity);
        int size = this.tagIds.length;
        int position = 0;
        int binSize = 0;
        for (; position < size; position++) {
            int b = bin(this.tagIds[position], this.capacity);
            if (b > bin) {
                break;
            }
            if (b == bin) {
                binSize++;
            }
        }
        insert(position, id, value);

        int previousCapacity = this.capacity;
        if (binSize >= TREEIFY_THRESHOLD) {
            if (this.capacity < MIN_TREEIFY_CAPACITY) {
                this.capacity <<= 1;
            } else {
                logTreeBin();
            }
        }
        if (size + 1 > threshold(this.capacity)) {
            this.capacity <<= 1;
        }
        if (this.capacity != previousCapacity) {
            sortByBin();
        }
        return null;
    }

    /**
     * Adds the entries of the given map in its iteration order, sizing the table like HashMap.putAll() does.
     */
    @Override
    public void putAll(Map<? extends Short, ?> map) {
        int s = map.size();
        if (s <= 0) {
            return;
        }
        if (this.capacity == 0) {
            this.capacity = presizedCapacity(s, CEIL_PRESIZE);
        } else {
            int previousCapacity = this.capacity;
            while (s > threshold(this.capacity) && this.capacity < MAXIMUM_CAPACITY) {
                this.capacity <<= 1;
            }
            if (this.capacity != previousCapacity) {
                sortByBin();
            }
        }

        if (map instanceof TagMap) {
            TagMap tagMap = (TagMap) map;
            short[] ids = tagMap.tagIds;
            Object[] values = tagMap.tagValues;
            for (int i = 0; i < ids.length; i++) {
                putTag(ids[i], values[i]);
            }
        } else {
            for (Entry<? extends Short, ?> entry : map.entrySet()) {
                put(entry.getKey(), entry.getValue());
            }
        }
    }

    @Override
    public Object remove(Object key) {
        if (!(key instanceof Short)) {
            return null;
        }
        int index = indexOf((Short) key);
        if (index < 0) {
            return null;
        }
        Object previous = this.tagValues[index];
        removeAt(index);
        return previous;
    }

    @Override
    public int size() {
        return this.tagIds.length;
    }

    private int indexOf(short id) {
        for (int i = 0; i < this.tagIds.length; i++) {
            if (this.tagIds[i] == id) {
                return i;
            }
        }
        return -1;
    }

    private void insert(int index, short id, Object value) {
        int size = this.tagIds.length;
        short[] ids = new short[size + 1];
        Object[] values = new Object[size + 1];
        System.arraycopy(this.tagIds, 0, ids, 0, index);
        System.arraycopy(this.tagValues, 0, values, 0, index);
        ids[index] = id;
        values[index] = value;
        System.arraycopy(this.tagIds, index, ids, index + 1, size - index);
        System.arraycopy(this.tagValues, index, values, index + 1, size - index);
        this.tagIds = ids;
        this.tagValues = values;
    }

    private void removeAt(int index) {
        int size = this.tagIds.length;
        if (size == 1) {
            clear();
            return;
        }
        short[] ids = new short[size - 1];
        Object[] values = new Object[size - 1];
        System.arraycopy(this.tagIds, 0, ids, 0, index);
        System.arraycopy(this.tagValues, 0, values, 0, index);
        System.arraycopy(this.tagIds, index + 1, ids, index, size - index - 1);
        System.arraycopy(this.tagValues, index + 1, values, index, size - index - 1);
        this.tagIds = ids;
        this.tagValues = values;
    }

    /**
     * Sorts the entries stably by their bin, after the capacity changed.
     */
    private void sortByBin() {
        short[] ids = this.tagIds;
        Object[] values = this.tagValues;
        for (int i = 1; i < ids.length; i++) {
            short id = ids[i];
            Object value = values[i];
            int bin = bin(id, this.capacity);
            int j = i - 1;
            while (j >= 0 && bin(ids[j], this.capacity) > bin) {
                ids[j + 1] = ids[j];
                values[j + 1] = values[j];
                j--;
            }
            ids[j + 1] = id;
            values[j + 1] = value;
        }
    }

    private final class EntryIterator implements Iterator<Entry<Short, Object>> {
        // the index of the next entry, and of the last returned one (-1 if there is none or it was removed)
        private int next;
        private int last = -1;

        @Override
        public boolean hasNext() {
            return this.next < TagMap.this.tagIds.length;
        }

        @Override
        public Entry<Short, Object> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            this.last = this.next++;
            return new TagEntry(TagMap.this.tagIds[this.last], TagMap.this.tagValues[this.last]);
        }

        @Override
        public void remove() {
            if (this.last < 0) {
                throw new IllegalStateException();
            }
            removeAt(this.last);
            this.next = this.last;
            this.last = -1;
        }
    }

    private final class TagEntry extends SimpleEntry<Short, Object> {
        private static final long serialVersionUID = 1L;

        TagEntry(short id, Object value) {
            super(box(id), value);
        }

        @Override
        public Object setValue(Object value) {
            int index = indexOf(getKey());
            if (index >= 0) {
                TagMap.this.tagValues[index] = value;
            }
            return super.setValue(value);
        }
    }
}
