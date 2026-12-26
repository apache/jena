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

package org.apache.jena.tdb2.solver.skipscan;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

@Suite
@SelectClasses({
    TestFindBestIndex.class
    , TestTransformDistinctPlacement.class
    , TestOpExecutorTDB2SkipScan.class
    , TestAggregatorsSkipScan.class
    , Test01_DistinctPlacementProjection.class
    , Test02_InputBindingDropped.class
    , Test03_CacheKeySubstitution.class
    , Test04_NodeIdMaxUpperBound.class
    , Test05_EqualityLinkArrayOverflow.class
    , Test07_ResidualConditionsUnreachable.class
    , Test08_PatternQueryCacheKey.class
    , Test09_NonRecordIndexGuard.class
    , Test11_KeyPrefixLengthValidation.class
    , Test12_PrefixIteratorRange.class
    , Test13_OpExtSkipScanContract.class
    , Test14_AddResourceObjectsAsSubjects.class
    , TestSkipScanGateFilterUnderBind.class
    , TestSkipScanGraphContext.class
    , TestSkipScanTripleTerms.class
    , TestSkipScanExecutionContext.class
})
public class TS_TDB_SkipScan {
}
