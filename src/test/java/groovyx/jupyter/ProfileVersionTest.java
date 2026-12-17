/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
package groovyx.jupyter;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileVersionTest {

    @Test
    void segmentsCompareAsNumbers() {
        assertTrue(ProfileVersion.compare("4.10.0", "4.2.0") > 0);
        assertTrue(ProfileVersion.compare("10.0", "9.9.9") > 0);
        assertTrue(ProfileVersion.compare("4.3.0", "4.3.1") < 0);
    }

    @Test
    void missingSegmentsCountAsZero() {
        assertEquals(0, ProfileVersion.compare("4.3", "4.3.0"));
        assertTrue(ProfileVersion.compare("4.3", "4.3.1") < 0);
    }

    @Test
    void preReleasesComeBeforeTheirReleaseAndCompareByNumber() {
        assertTrue(ProfileVersion.compare("4.3.0-rc1", "4.3.0") < 0);
        assertTrue(ProfileVersion.compare("4.3.0-rc10", "4.3.0-rc2") > 0);
        assertTrue(ProfileVersion.compare("4.3.0-preview1", "4.2.9") > 0);
    }

    @Test
    void sortsLikeAPersonWould() {
        List<String> versions = new ArrayList<>(List.of("4.10.0", "4.2.0", "4.10.1-rc1", "4.9.1", "4.10.1", "4.2.0-rc1"));
        versions.sort(ProfileVersion.ORDER);
        assertEquals(List.of("4.2.0-rc1", "4.2.0", "4.9.1", "4.10.0", "4.10.1-rc1", "4.10.1"), versions);
    }

    @Test
    void requestsMatchWholeSegments() {
        assertTrue(ProfileVersion.matches("4.3.0", "4.3"));
        assertTrue(ProfileVersion.matches("4.3.2", "4"));
        assertTrue(ProfileVersion.matches("4.3.0-rc1", "4.3.0"));
        assertTrue(ProfileVersion.matches("4.3.0", "4.3.0"));
        assertFalse(ProfileVersion.matches("4.30.0", "4.3"));
        assertFalse(ProfileVersion.matches("14.3.0", "4"));
    }
}
