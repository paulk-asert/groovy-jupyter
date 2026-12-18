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

import groovy.lang.GroovyClassLoader;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Properties;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Makes JDBC drivers that a session grabs usable from the kernel's own classes, such as the
 * bundled {@code groovy.sql.Sql}.
 * <p>
 * {@link DriverManager} gives a caller only the drivers whose classes the caller's class loader
 * can see. {@code Sql} comes from the kernel's class loader, which can't see a grabbed driver in
 * the session's, so {@code Sql.newInstance('jdbc:h2:...')} would find no driver. For each driver
 * the session's jars declare, this registers a {@link SessionDriver}, a kernel class that passes
 * every call to the real one. Cell code calling {@code DriverManager} itself is unaffected.
 */
final class SessionDrivers {

    private final GroovyClassLoader loader;
    private final Set<Driver> wrapped = Collections.newSetFromMap(new IdentityHashMap<>());
    private int knownUrls = -1;

    SessionDrivers(GroovyClassLoader loader) {
        this.loader = loader;
    }

    /** Registers stand-ins for the drivers of any jars added since the last call. */
    synchronized void registerNew() {
        int urls = loader.getURLs().length;
        if (urls == knownUrls) {
            return;
        }
        knownUrls = urls;
        Iterator<Driver> drivers = ServiceLoader.load(Driver.class, loader).iterator();
        while (true) {
            Driver driver;
            try {
                if (!drivers.hasNext()) {
                    break;
                }
                driver = drivers.next();
            } catch (ServiceConfigurationError e) {
                continue; // a jar naming a driver it can't load: skip it, as DriverManager does
            }
            if (driver.getClass().getClassLoader() == SessionDrivers.class.getClassLoader()) {
                continue; // the kernel's own classes already see it
            }
            if (isNew(driver)) {
                try {
                    DriverManager.registerDriver(new SessionDriver(driver));
                } catch (SQLException e) {
                    // DriverManager only throws for a null driver
                }
            }
        }
    }

    private boolean isNew(Driver driver) {
        for (Driver known : wrapped) {
            if (known.getClass() == driver.getClass()) {
                return false;
            }
        }
        return wrapped.add(driver);
    }

    /** A grabbed driver, as a class the kernel's class loader can see. */
    static final class SessionDriver implements Driver {

        private final Driver driver;

        SessionDriver(Driver driver) {
            this.driver = driver;
        }

        @Override
        public Connection connect(String url, Properties info) throws SQLException {
            return driver.connect(url, info);
        }

        @Override
        public boolean acceptsURL(String url) throws SQLException {
            return driver.acceptsURL(url);
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) throws SQLException {
            return driver.getPropertyInfo(url, info);
        }

        @Override
        public int getMajorVersion() {
            return driver.getMajorVersion();
        }

        @Override
        public int getMinorVersion() {
            return driver.getMinorVersion();
        }

        @Override
        public boolean jdbcCompliant() {
            return driver.jdbcCompliant();
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            return driver.getParentLogger();
        }

        @Override
        public String toString() {
            return "SessionDriver[" + driver + "]";
        }
    }
}
