/*
 * Copyright 2010, 2011 mapsforge.org
 * Copyright 2010, 2011 Karsten Groll
 * Copyright 2015-2017 devemux86
 * Copyright 2017 Gustl22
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
package org.mapsforge.poi.storage;

import org.mapsforge.core.model.LatLong;

import java.util.Collection;
import java.util.Iterator;

/**
 * This class generates a prepared SQL query for retrieving POIs filtered by a given
 * {@link PoiCategoryFilter}.
 */
public final class PoiCategoryRangeQueryGenerator {
    private PoiCategoryRangeQueryGenerator() {
        // no-op, for privacy
    }

    /**
     * Gets the SQL query that looks up POI entries.
     * First text search and then spatial search.
     *
     * @param filter       The filter object for determining all wanted categories.
     * @param count        Count of patterns to search in points of interest names (may be 0).
     * @param orderByRank  Ranking results by relevance.
     * @param orderByPoint {@link LatLong} location of the sort.
     * @param limit        Max number of records to be returned.
     * @param version      POI specification version.
     * @return The SQL query.
     */
    public static String getSQLSelectString(PoiCategoryFilter filter, int count, boolean orderByRank, LatLong orderByPoint, int limit, int version) {
        StringBuilder sb = new StringBuilder();
        sb.append(version <= 3 ? DbConstants.FIND_IN_BOX_CLAUSE_SELECT_V3 : (orderByRank ? DbConstants.FIND_IN_BOX_CLAUSE_SELECT_RANK : DbConstants.FIND_IN_BOX_CLAUSE_SELECT));
        if (version <= 3) {
            sb.append(DbConstants.JOIN_CATEGORY_CLAUSE_V3);
            sb.append(DbConstants.JOIN_INDEX_CLAUSE_V3);
        } else {
            sb.append(DbConstants.JOIN_CATEGORY_CLAUSE);
            sb.append(DbConstants.JOIN_INDEX_CLAUSE);
        }
        sb.append("WHERE ");
        if (count > 0) {
            for (int i = 0; i < count; i++) {
                if (count > 1) {
                    sb.append(i == 0 ? "(" : " OR ");
                }
                sb.append(version <= 3 ? DbConstants.FIND_BY_DATA_CLAUSE_V3 : DbConstants.FIND_BY_DATA_CLAUSE);
                if (count > 1 && i == count - 1) {
                    sb.append(")");
                }
            }
            sb.append(" AND ");
        }
        sb.append(getSQLWhereClauseString(filter));
        sb.append(" AND ");
        sb.append(version <= 3 ? DbConstants.FIND_IN_BOX_CLAUSE_WHERE_V3 : DbConstants.FIND_IN_BOX_CLAUSE_WHERE);
        if (orderByPoint != null) {
            appendOrderByDistance(sb, orderByPoint, version);
        } else if (orderByRank) {
            if (version >= 4) {
                sb.append(" ORDER BY poi_data_fts.rank");
            }
        }
        if (limit > 0) {
            sb.append(" LIMIT ?");
        }
        return sb.append(";").toString();
    }

    /**
     * Orders the results by their distance to a point. A degree of longitude is shorter than a degree
     * of latitude by the cosine of the latitude, so the longitude differences are scaled by it.
     */
    static void appendOrderByDistance(StringBuilder sb, LatLong point, int version) {
        String lat = version <= 3 ? "poi_index.lat" : "poi_index.minLat";
        String lon = version <= 3 ? "poi_index.lon" : "poi_index.minLon";
        double cos = Math.cos(Math.toRadians(point.latitude));
        sb.append(" ORDER BY ((").append(point.latitude).append(" - ").append(lat).append(") * (").append(point.latitude).append(" - ").append(lat).append("))")
                .append(" + ((").append(point.longitude).append(" - ").append(lon).append(") * (").append(point.longitude).append(" - ").append(lon).append(") * ").append(cos * cos).append(")");
    }

    /**
     * Gets the WHERE clause for the SQL query that looks up POI entries.
     *
     * @param filter The filter object for determining all wanted categories.
     * @return The WHERE clause.
     */
    private static String getSQLWhereClauseString(PoiCategoryFilter filter) {
        Collection<PoiCategory> superCategories = filter.getAcceptedSuperCategories();

        if (superCategories.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        PoiCategory category = superCategories.iterator().next();
        if (superCategories.size() == 1 && (category.getChildren() == null || category.getChildren().isEmpty())) {
            sb.append(DbConstants.FIND_IN_BOX_CLAUSE_WHERE_CATEGORY_EQUALS).append(category.getID());
        } else {
            sb.append(DbConstants.FIND_IN_BOX_CLAUSE_WHERE_CATEGORY_IN);
            // for each super category
            for (Iterator<PoiCategory> superCatIter = superCategories.iterator(); superCatIter.hasNext(); ) {
                PoiCategory superCat = superCatIter.next();

                // All child categories of the super category, including their children
                Collection<PoiCategory> categories = superCat.deepChildren();
                // Don't forget the super category itself in the search!
                categories.add(superCat);

                // for each category
                for (Iterator<PoiCategory> catIter = categories.iterator(); catIter.hasNext(); ) {
                    PoiCategory cat = catIter.next();
                    sb.append(cat.getID());
                    if (catIter.hasNext()) {
                        sb.append(", ");
                    }
                }

                if (superCatIter.hasNext()) {
                    sb.append(", ");
                }
            }
            sb.append(")");
        }

        return sb.toString();
    }
}
