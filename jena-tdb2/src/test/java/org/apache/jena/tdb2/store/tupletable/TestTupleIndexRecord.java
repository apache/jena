/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 *
 *   SPDX-License-Identifier: Apache-2.0
 */

package org.apache.jena.tdb2.store.tupletable;

import static org.apache.jena.atlas.lib.tuple.TupleFactory.tuple;
import static org.apache.jena.tdb2.store.tupletable.NData.n1;
import static org.apache.jena.tdb2.store.tupletable.NData.n2;
import static org.apache.jena.tdb2.store.tupletable.NData.n3;
import static org.apache.jena.tdb2.store.tupletable.NData.n4;
import static org.apache.jena.tdb2.store.tupletable.NData.n5;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Iterator;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.tuple.Tuple;
import org.apache.jena.atlas.lib.tuple.TupleMap;
import org.apache.jena.dboe.base.file.FileSet;
import org.apache.jena.dboe.base.record.RecordFactory;
import org.apache.jena.dboe.index.IndexParams;
import org.apache.jena.dboe.index.RangeIndex;
import org.apache.jena.tdb2.junit.BuildTestLib;
import org.apache.jena.tdb2.params.StoreParams;
import org.apache.jena.tdb2.store.NodeId;
import org.apache.jena.tdb2.sys.SystemTDB;

public class TestTupleIndexRecord extends AbstractTestTupleIndex
{
    @Override
    protected TupleIndexRecord create(String description)
    {
        return create("SPO", description);
    }

    private static TupleIndexRecord create(String primary, String description)
    {
        int len = primary.length();
        RecordFactory rf = new RecordFactory(len*SystemTDB.SizeOfNodeId, 0);
        IndexParams indexParams = StoreParams.getDftStoreParams();
        RangeIndex rIdx = BuildTestLib.buildRangeIndex(FileSet.mem(), rf, indexParams);
        TupleMap tmap = TupleMap.create(primary, description);
        return new TupleIndexRecord(len, tmap, description, rf, rIdx);
    }

    @Test public void findExactMatch_PSO()
    {
        TupleIndexRecord index = create("SPO", "PSO");
        Tuple<NodeId> natural = tuple(n1, n2, n3);
        index.add(natural);

        Iterator<Tuple<NodeId>> hit = index.find(natural);
        assertTrue(hit.hasNext());
        assertEquals(natural, hit.next());
        assertFalse(hit.hasNext());

        assertFalse(index.find(tuple(n1, n2, n4)).hasNext());
        assertFalse(index.find(tuple(n2, n1, n3)).hasNext());
    }

    @Test public void findExactMatch_POS()
    {
        TupleIndexRecord index = create("SPO", "POS");
        Tuple<NodeId> natural = tuple(n1, n2, n3);
        index.add(natural);

        Iterator<Tuple<NodeId>> hit = index.find(natural);
        assertTrue(hit.hasNext());
        assertEquals(natural, hit.next());
        assertFalse(hit.hasNext());

        assertFalse(index.find(tuple(n1, n2, n4)).hasNext());
        assertFalse(index.find(tuple(n2, n3, n1)).hasNext());
    }

    @Test public void findExactMatch_OSP()
    {
        TupleIndexRecord index = create("SPO", "OSP");
        Tuple<NodeId> natural = tuple(n1, n2, n3);
        index.add(natural);

        Iterator<Tuple<NodeId>> hit = index.find(natural);
        assertTrue(hit.hasNext());
        assertEquals(natural, hit.next());
        assertFalse(hit.hasNext());

        assertFalse(index.find(tuple(n1, n2, n4)).hasNext());
        assertFalse(index.find(tuple(n3, n1, n2)).hasNext());
    }

    @Test public void findExactMatch_GPOS()
    {
        TupleIndexRecord index = create("GSPO", "GPOS");
        Tuple<NodeId> natural = tuple(n1, n2, n3, n4);
        index.add(natural);

        Iterator<Tuple<NodeId>> hit = index.find(natural);
        assertTrue(hit.hasNext());
        assertEquals(natural, hit.next());
        assertFalse(hit.hasNext());

        assertFalse(index.find(tuple(n1, n2, n3, n5)).hasNext());
        assertFalse(index.find(tuple(n1, n3, n4, n2)).hasNext());
    }
}
