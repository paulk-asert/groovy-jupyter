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

import groovy.grape.Grape;
import org.codehaus.groovy.runtime.InvokerHelper;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Has Java, and {@code @Grab}, use the proxy that {@code https_proxy} and its companions name, as
 * curl and pip do. The JVM ignores those environment variables, so where the only way out is through a
 * proxy, such as on mybinder.org or some company networks, nothing could be downloaded.
 * With no proxy set, this does nothing.
 */
final class Proxies {

    private static final String NON_PROXY_HOSTS = "http.nonProxyHosts"; // for https too
    private static final String LOCAL_HOSTS = "localhost|127.*|[::1]"; // the JVM's default

    private Proxies() {
    }

    static void install(Map<String, String> env) {
        properties(env).forEach((name, value) -> {
            // what's been set with -D stays
            if (System.getProperty(name) == null) {
                System.setProperty(name, value);
            }
        });
        // Grape in Groovy 6 ignores those properties too (GROOVY-12849, fixed in 7)
        try {
            useForGrabs();
        } catch (ReflectiveOperationException | RuntimeException e) {
            // another Grape engine: Ivy's uses the properties
        }
    }

    /** The JVM's proxy properties for these environment variables. */
    static Map<String, String> properties(Map<String, String> env) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (String scheme : List.of("http", "https")) {
            URI proxy = proxy(variable(env, scheme + "_proxy"));
            if (proxy != null) {
                properties.put(scheme + ".proxyHost", proxy.getHost());
                properties.put(scheme + ".proxyPort", String.valueOf(proxy.getPort() < 0 ? 80 : proxy.getPort()));
            }
        }
        String direct = variable(env, "no_proxy");
        if (!properties.isEmpty() && direct != null) {
            StringBuilder hosts = new StringBuilder(LOCAL_HOSTS);
            for (String entry : direct.split("[,\\s]+")) {
                String host = entry.replaceFirst("^\\*?\\.", "");
                if (host.equals("*")) {
                    hosts.append("|*");
                } else if (!host.isEmpty()) {
                    // a name stands for its subdomains too
                    hosts.append('|').append(host).append("|*.").append(host);
                }
            }
            properties.put(NON_PROXY_HOSTS, hosts.toString());
        }
        return properties;
    }

    private static String variable(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            value = env.get(name.toUpperCase(Locale.ROOT));
        }
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static URI proxy(String value) {
        if (value == null) {
            return null;
        }
        try {
            URI proxy = URI.create(value.contains("://") ? value : "http://" + value);
            // the properties are for HTTP proxies, not socks5:// ones
            return proxy.getHost() != null && proxy.getScheme().startsWith("http") ? proxy : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Gives each of Grape's repositories the proxy that the JVM would use for it, if any. */
    @SuppressWarnings("unchecked")
    private static void useForGrabs() throws ReflectiveOperationException {
        List<Object> repositories = (List<Object>) InvokerHelper.getProperty(Grape.getInstance(), "repos");
        for (int i = 0; i < repositories.size(); i++) {
            Object repository = repositories.get(i);
            URI url = URI.create((String) InvokerHelper.getProperty(repository, "url"));
            if (url.getHost() == null || InvokerHelper.getProperty(repository, "proxy") != null) {
                continue;
            }
            for (Proxy proxy : ProxySelector.getDefault().select(url)) {
                if (proxy.type() == Proxy.Type.HTTP && proxy.address() instanceof InetSocketAddress address) {
                    // by reflection, as the resolver is only there at run time
                    ClassLoader loader = repository.getClass().getClassLoader();
                    Object grapeProxy = loader.loadClass("org.eclipse.aether.repository.Proxy")
                            .getConstructor(String.class, String.class, int.class)
                            .newInstance("http", address.getHostString(), address.getPort());
                    Object builder = loader.loadClass("org.eclipse.aether.repository.RemoteRepository$Builder")
                            .getConstructor(repository.getClass()).newInstance(repository);
                    InvokerHelper.invokeMethod(builder, "setProxy", grapeProxy);
                    repositories.set(i, InvokerHelper.invokeMethod(builder, "build", null));
                    break;
                }
            }
        }
    }
}
