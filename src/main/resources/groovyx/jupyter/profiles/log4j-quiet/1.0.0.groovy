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
// Log4j 2 API logging sent through SLF4J, at warnings and errors, and logLevel(...) to see more
//
// Some libraries (Apache POI, and so Fesod) log through the Log4j 2 API, which without a backend prints
// "Log4j API could not find a logging provider". This loads profile 'slf4j-quiet' and adds
// log4j-to-slf4j, at the version of the Log4j API already in the session (else a recent one), so
// those libraries log as quietly as SLF4J's do, and logLevel(...) reaches them too.
// A session with log4j-core is left as it is: Log4j has a backend already. Best loaded first, before
// the libraries: once one has logged, Log4j has chosen for the session, so restart the kernel.
profile 'slf4j-quiet:1.0.0'

// %%
def loader = this.class.classLoader
def has = { String resource -> loader.getResource(resource) != null }
def apiVersion = has('org/apache/logging/log4j/LogManager.class')
        ? Class.forName('org.apache.logging.log4j.LogManager', false, loader).package.implementationVersion : null
def quiet = "at warnings and errors; logLevel('org.example', 'debug') shows more"
if (has('org/apache/logging/log4j/core/LoggerContext.class')) {
    return "Log4j logs with log4j-core, which is left as it is: logLevel(...) doesn't reach it"
}
if (has('org/apache/logging/slf4j/SLF4JLoggerContextFactory.class')) {
    return "Log4j already logs through SLF4J, $quiet"
}
def version = apiVersion ?: '2.26.1'
def excludes = [[group: 'org.slf4j', module: 'slf4j-api']] // slf4j-quiet's, whichever SLF4J that is
if (apiVersion) {
    excludes << [group: 'org.apache.logging.log4j', module: 'log4j-api']
}
groovy.grape.Grape.grab(classLoader: loader, group: 'org.apache.logging.log4j', module: 'log4j-to-slf4j',
        version: version, excludes: excludes)
def context = Class.forName('org.apache.logging.log4j.LogManager', true, loader).getContext(false)
context.class.simpleName == 'SLF4JLoggerContext'
        ? "Log4j $version logs through SLF4J, $quiet"
        : "note: Log4j chose ${context.class.simpleName} when something first logged, so this session can't change it: " +
          "restart the kernel and load profile 'log4j-quiet' before the libraries"
