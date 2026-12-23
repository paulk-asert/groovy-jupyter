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

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProxiesTest {

    @Test
    void noProxyLeavesTheJvmAlone() {
        assertEquals(Map.of(), Proxies.properties(Map.of()));
        assertEquals(Map.of(), Proxies.properties(Map.of("no_proxy", "localhost", "https_proxy", " ")));
    }

    @Test
    void environmentVariablesBecomeProperties() {
        // as on mybinder.org
        assertEquals(Map.of("http.proxyHost", "squid", "http.proxyPort", "3128",
                "https.proxyHost", "squid", "https.proxyPort", "3128",
                "http.nonProxyHosts", "localhost|127.*|[::1]|localhost|*.localhost|hub|*.hub"),
                Proxies.properties(Map.of("http_proxy", "http://squid:3128", "HTTPS_PROXY", "http://squid:3128/",
                        "no_proxy", "localhost, hub")));
    }

    @Test
    void lowerCaseWinsAndTheSchemeIsOptional() {
        assertEquals(Map.of("https.proxyHost", "one", "https.proxyPort", "80"),
                Proxies.properties(Map.of("https_proxy", "one", "HTTPS_PROXY", "http://two:8080")));
    }

    @Test
    void namesAreForSubdomainsToo() {
        assertEquals("localhost|127.*|[::1]|example.com|*.example.com|corp|*.corp|*",
                Proxies.properties(Map.of("https_proxy", "p:1", "no_proxy", ".example.com,*.corp,*")).get("http.nonProxyHosts"));
    }

    @Test
    void whatCannotBeUsedIsIgnored() {
        assertEquals(Map.of(), Proxies.properties(Map.of("https_proxy", "socks5://p:1080", "http_proxy", "not a proxy")));
    }
}
