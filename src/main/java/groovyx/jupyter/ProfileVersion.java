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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Profile versions: ordering and matching.
 * <p>
 * A version is dot-separated segments with an optional {@code -qualifier}
 * ({@code 4.3.0}, {@code 4.4.0-preview1}). Segments compare as numbers when both
 * are numeric, so {@code 4.10.0} comes after {@code 4.2.0}; missing segments count
 * as zero ({@code 4.3} equals {@code 4.3.0}). A version with a qualifier comes
 * before the same version without one, and qualifiers compare by their runs of
 * digits and letters, so {@code rc10} comes after {@code rc2}.
 * <p>
 * A request matches whole segments from the left: {@code 4.3} matches
 * {@code 4.3.0} and {@code 4.3.2} but not {@code 4.30.0}.
 */
final class ProfileVersion {

    /** Orders versions from oldest to newest. */
    static final Comparator<String> ORDER = ProfileVersion::compare;

    private ProfileVersion() {
    }

    static int compare(String a, String b) {
        String[] aParts = a.split("-", 2);
        String[] bParts = b.split("-", 2);
        int c = compareTokens(List.of(aParts[0].split("\\.")), List.of(bParts[0].split("\\.")), true);
        if (c != 0) {
            return c;
        }
        boolean aRelease = aParts.length == 1;
        boolean bRelease = bParts.length == 1;
        if (aRelease || bRelease) {
            return Boolean.compare(aRelease, bRelease); // a release comes after its pre-releases
        }
        return compareTokens(tokens(aParts[1]), tokens(bParts[1]), false);
    }

    /** Does {@code version} match {@code request}, segment by segment from the left? */
    static boolean matches(String version, String request) {
        return version.equals(request) || version.startsWith(request + ".") || version.startsWith(request + "-");
    }

    static boolean isRelease(String version) {
        return !version.contains("-");
    }

    private static int compareTokens(List<String> a, List<String> b, boolean padWithZero) {
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            String x = i < a.size() ? a.get(i) : (padWithZero ? "0" : null);
            String y = i < b.size() ? b.get(i) : (padWithZero ? "0" : null);
            if (x == null || y == null) {
                return x == null ? -1 : 1; // rc1 before rc1.1
            }
            int c = compareToken(x, y);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static int compareToken(String x, String y) {
        boolean xNumber = x.chars().allMatch(Character::isDigit) && !x.isEmpty();
        boolean yNumber = y.chars().allMatch(Character::isDigit) && !y.isEmpty();
        if (xNumber && yNumber) {
            return new java.math.BigInteger(x).compareTo(new java.math.BigInteger(y));
        }
        if (xNumber != yNumber) {
            return xNumber ? 1 : -1; // 4.3.1 after 4.3.beta
        }
        return x.compareToIgnoreCase(y);
    }

    /** Runs of digits and of letters: {@code rc10} is {@code [rc, 10]}. */
    private static List<String> tokens(String qualifier) {
        List<String> out = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (char ch : qualifier.toCharArray()) {
            if (!Character.isLetterOrDigit(ch)) {
                flush(run, out);
                continue;
            }
            if (run.length() > 0 && Character.isDigit(ch) != Character.isDigit(run.charAt(run.length() - 1))) {
                flush(run, out);
            }
            run.append(ch);
        }
        flush(run, out);
        return out;
    }

    private static void flush(StringBuilder run, List<String> out) {
        if (run.length() > 0) {
            out.add(run.toString());
            run.setLength(0);
        }
    }
}
