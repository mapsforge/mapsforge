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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Compares {@link TagMap} with {@link HashMap}: after every operation both must have the same entries in the same
 * iteration order.
 */
public class TagMapTest {
    private static final Object[] VALUES = {null, "a", "b", (byte) 1, (short) 2, 3, 4.5f};

    /**
     * @return keys with at most 8 in one bin of a 64 bin HashMap table, so that HashMap never turns a bin into a tree,
     * which TagMap doesn't simulate: small and large (above 127) ids, negative ones and many that are equal modulo 16
     * and 32, which makes bins with 8 entries in tables of 16 and 32 bins
     */
    private static short[] keyPool(Random random) {
        List<Short> keys = new ArrayList<>();
        int[] perBin = new int[64];
        // ids equal modulo 16, 8 of each modulo 64
        for (int bin : new int[]{3, 19, 35, 51, 7, 39}) {
            for (int i = 0; i < 8; i++) {
                keys.add((short) (bin + 64 * i));
                perBin[bin]++;
            }
        }
        while (keys.size() < 200) {
            short key = (short) (random.nextBoolean() ? random.nextInt(300) : random.nextInt(65536));
            int h = Short.hashCode(key);
            int bin = (h ^ (h >>> 16)) & 63;
            if (!keys.contains(key) && perBin[bin] < 8) {
                keys.add(key);
                perBin[bin]++;
            }
        }
        short[] pool = new short[keys.size()];
        for (int i = 0; i < pool.length; i++) {
            pool[i] = keys.get(i);
        }
        return pool;
    }

    private static void assertSameMap(String step, Map<Short, Object> expected, TagMap actual, short[] pool) {
        final List<Short> expectedKeys = new ArrayList<>();
        final List<Object> expectedValues = new ArrayList<>();
        expected.forEach((key, value) -> {
            expectedKeys.add(key);
            expectedValues.add(value);
        });
        final List<Short> actualKeys = new ArrayList<>();
        final List<Object> actualValues = new ArrayList<>();
        actual.forEach((key, value) -> {
            actualKeys.add(key);
            actualValues.add(value);
        });
        Assert.assertEquals(step, expectedKeys, actualKeys);
        Assert.assertEquals(step, expectedValues, actualValues);

        List<Short> entryKeys = new ArrayList<>();
        for (Map.Entry<Short, Object> entry : actual.entrySet()) {
            entryKeys.add(entry.getKey());
        }
        Assert.assertEquals(step, expectedKeys, entryKeys);

        Assert.assertEquals(step, expected.size(), actual.size());
        Assert.assertEquals(step, expected.isEmpty(), actual.isEmpty());
        Assert.assertEquals(step, expected, actual);
        Assert.assertEquals(step, actual, expected);
        Assert.assertEquals(step, expected.hashCode(), actual.hashCode());
        for (short key : pool) {
            Assert.assertEquals(step, expected.containsKey(key), actual.containsKey(key));
            Assert.assertEquals(step, expected.get(key), actual.get(key));
        }
        Assert.assertFalse(actual.containsKey("1"));
        Assert.assertNull(actual.get(1));
    }

    private static Object randomValue(Random random) {
        return VALUES[random.nextInt(VALUES.length)];
    }

    private static Map<Short, Object> randomSource(Random random, short[] pool, int size, boolean tagMap) {
        Map<Short, Object> source = tagMap ? new TagMap() : new HashMap<Short, Object>();
        while (source.size() < size) {
            source.put(pool[random.nextInt(pool.length)], randomValue(random));
        }
        return source;
    }

    private static short existingKey(Random random, Map<Short, Object> map, short[] pool) {
        if (map.isEmpty()) {
            return pool[random.nextInt(pool.length)];
        }
        List<Short> keys = new ArrayList<>(map.keySet());
        return keys.get(random.nextInt(keys.size()));
    }

    @Test
    public void testRandomOperations() {
        Random random = new Random(20261203);
        short[] pool = keyPool(random);
        for (int run = 0; run < 3000; run++) {
            Map<Short, Object> expected = new HashMap<>();
            TagMap actual = new TagMap();
            // some runs grow to more than 48 entries, past the resizes at 12, 24 and 48
            int maxSize = random.nextInt(4) == 0 ? 60 : 20;
            int operations = random.nextInt(120);
            for (int op = 0; op < operations; op++) {
                String step = "run " + run + " op " + op;
                switch (random.nextInt(12)) {
                    case 0:
                    case 1:
                    case 2:
                    case 3: {
                        if (expected.size() >= maxSize) {
                            short key = existingKey(random, expected, pool);
                            Assert.assertEquals(step, expected.remove(key), actual.remove(key));
                            break;
                        }
                        short key = pool[random.nextInt(pool.length)];
                        Object value = randomValue(random);
                        Assert.assertEquals(step, expected.put(key, value), actual.putTag(key, value));
                        break;
                    }
                    case 4: {
                        // new value for an existing key
                        short key = existingKey(random, expected, pool);
                        Object value = randomValue(random);
                        Assert.assertEquals(step, expected.put(key, value), actual.put(Short.valueOf(key), value));
                        break;
                    }
                    case 5:
                    case 6: {
                        short key = random.nextBoolean() ? existingKey(random, expected, pool)
                                : pool[random.nextInt(pool.length)];
                        Assert.assertEquals(step, expected.remove(key), actual.remove(key));
                        break;
                    }
                    case 7:
                    case 8: {
                        // putAll into a map with or without a table, from a HashMap or a TagMap
                        int size = random.nextInt(random.nextBoolean() ? 8 : 30);
                        Map<Short, Object> source = randomSource(random, pool, size, random.nextBoolean());
                        expected.putAll(source);
                        actual.putAll(source);
                        break;
                    }
                    case 9: {
                        // start again without a table, as the tag map of a way without known tags
                        expected = new HashMap<>();
                        actual = new TagMap();
                        break;
                    }
                    case 10: {
                        // the table of a cleared map keeps its size
                        expected.clear();
                        actual.clear();
                        break;
                    }
                    case 11: {
                        Iterator<Map.Entry<Short, Object>> expectedIterator = expected.entrySet().iterator();
                        Iterator<Map.Entry<Short, Object>> actualIterator = actual.entrySet().iterator();
                        Object value = randomValue(random);
                        while (expectedIterator.hasNext()) {
                            Map.Entry<Short, Object> expectedEntry = expectedIterator.next();
                            Map.Entry<Short, Object> actualEntry = actualIterator.next();
                            Assert.assertEquals(step, expectedEntry, actualEntry);
                            int what = random.nextInt(4);
                            if (what == 0) {
                                expectedIterator.remove();
                                actualIterator.remove();
                            } else if (what == 1) {
                                Assert.assertEquals(step, expectedEntry.setValue(value), actualEntry.setValue(value));
                            }
                        }
                        Assert.assertFalse(step, actualIterator.hasNext());
                        break;
                    }
                    default:
                        throw new IllegalStateException();
                }
                assertSameMap(step, expected, actual, pool);
            }
        }
    }

    @Test
    public void testPutAll() {
        Random random = new Random(3);
        short[] pool = keyPool(random);
        for (int existing = -1; existing <= 14; existing++) {
            for (int size = 0; size <= 50; size++) {
                for (boolean tagMapSource : new boolean[]{false, true}) {
                    String step = "existing " + existing + " size " + size + " " + tagMapSource;
                    Map<Short, Object> expected = new HashMap<>();
                    TagMap actual = new TagMap();
                    // -1: no table; 0: a table without entries
                    for (int i = 0; i < Math.max(existing, 1) && existing >= 0; i++) {
                        short key = pool[random.nextInt(pool.length)];
                        expected.put(key, "x");
                        actual.putTag(key, "x");
                    }
                    if (existing == 0) {
                        expected.clear();
                        actual.clear();
                    }
                    Map<Short, Object> source = randomSource(random, pool, size, tagMapSource);
                    expected.putAll(source);
                    actual.putAll(source);
                    assertSameMap(step, expected, actual, pool);
                    // the capacity after putAll() decides the order of the entries added later
                    for (int i = 0; i < 20; i++) {
                        short key = pool[random.nextInt(pool.length)];
                        expected.put(key, "y");
                        actual.putTag(key, "y");
                        assertSameMap(step + " put " + i, expected, actual, pool);
                    }
                }
            }
        }
    }

    @Test
    public void testFullBins() {
        // 8 entries in a bin of a 16 and of a 32 bin table make HashMap double the table instead of making a tree
        short[] pool = keyPool(new Random(5));
        Map<Short, Object> expected = new HashMap<>();
        TagMap actual = new TagMap();
        for (int i = 0; i < 8; i++) {
            for (int bin : new int[]{3, 19, 35, 51}) {
                short key = (short) (bin + 64 * i);
                expected.put(key, i);
                actual.putTag(key, i);
                assertSameMap("key " + key, expected, actual, pool);
            }
        }
    }

    @Test
    public void testPutAllResizesFirst() {
        // putAll() into a map with a table first doubles the table until it can hold the size of the given map:
        // here 16 -> 32 bins, so the 9th of the keys that are equal modulo 32 finds 8 entries in its bin of a 32 bin
        // table, which doubles it again to 64. Added one by one, it would find 8 entries in a 16 bin table, which
        // ends with 32 bins.
        Map<Short, Object> source = new HashMap<>();
        for (int i = 0; i < 9; i++) {
            source.put((short) (3 + 32 * i), i);
        }
        for (short key = 10; key < 14; key++) {
            source.put(key, "s");
        }
        short[] keys = new short[source.size() + 2];
        int k = 0;
        for (short key : source.keySet()) {
            keys[k++] = key;
        }
        keys[k++] = 20;
        keys[k] = 21;

        Map<Short, Object> expected = new HashMap<>();
        TagMap actual = new TagMap();
        expected.put((short) 20, "t");
        actual.putTag((short) 20, "t");
        expected.putAll(source);
        actual.putAll(source);
        assertSameMap("putAll", expected, actual, keys);
        expected.put((short) 21, "u");
        actual.putTag((short) 21, "u");
        assertSameMap("put", expected, actual, keys);
    }

    @Test
    public void testPresizedCapacity() {
        // HashMap.putAll() into a HashMap without a table, JDK 19 and later
        int[] ceil = {1, 2, 4, 4, 8, 8, 8, 16, 16, 16, 16, 16, 16, 32};
        // older JDKs
        int[] plusOne = {1, 2, 4, 8, 8, 8, 16, 16, 16, 16, 16, 16, 32, 32};
        for (int size = 1; size < ceil.length; size++) {
            Assert.assertEquals("size " + size, ceil[size], TagMap.presizedCapacity(size, true));
            Assert.assertEquals("size " + size, plusOne[size], TagMap.presizedCapacity(size, false));
        }
    }

    @Test
    public void testBoxedKeys() {
        TagMap map = new TagMap();
        map.putTag((short) 1000, "a");
        map.putTag((short) -1000, "b");
        final List<Short> first = new ArrayList<>();
        map.forEach((key, value) -> first.add(key));
        final List<Short> second = new ArrayList<>();
        map.forEach((key, value) -> second.add(key));
        Assert.assertEquals(2, first.size());
        for (int i = 0; i < first.size(); i++) {
            Assert.assertSame(first.get(i), second.get(i));
        }
    }
}
