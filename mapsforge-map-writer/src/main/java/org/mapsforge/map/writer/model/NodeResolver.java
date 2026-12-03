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
package org.mapsforge.map.writer.model;

/**
 * Resolves node entities.
 */
public interface NodeResolver {
    /**
     * Returned by {@link #getNodeCoordinates(long)} for an unknown node. As packed coordinates it would be a latitude
     * of about -2147 degrees.
     */
    long NO_COORDINATES = Long.MIN_VALUE;

    /**
     * Resolves the node entity with the given id.
     *
     * @param id the id of the node entity
     * @return a node entity if existent, null otherwise
     */
    TDNode getNode(long id);

    /**
     * Resolves the coordinates of the node with the given id. Ways keep only the coordinates of their nodes, so
     * resolvers that have them should override this to avoid creating a {@link TDNode}.
     *
     * @param id the id of the node entity
     * @return the coordinates of the node packed with {@link TDWay#packCoordinates(int, int)} if existent,
     * {@link #NO_COORDINATES} otherwise
     */
    default long getNodeCoordinates(long id) {
        TDNode node = getNode(id);
        if (node == null) {
            return NO_COORDINATES;
        }
        return TDWay.packCoordinates(node.getLatitude(), node.getLongitude());
    }
}
