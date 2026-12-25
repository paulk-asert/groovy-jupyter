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
// SLF4J logging at warnings and errors, whatever the backend, and logLevel(...) to show more
//
// As profile 'slf4j-fallback', which brings slf4j-simple if the session has no SLF4J backend, and
// also sets a backend that was already there to warnings: slf4j-simple, Logback, Log4j 2, Log4j 1 (or
// reload4j), or java.util.logging (slf4j-jdk14). Best loaded first, before the libraries.
// Once a library has logged, SLF4J has chosen its backend for the session. If that was none, this
// can't help: restart the kernel and load it first.
//
//   logLevel('org.apache.parquet', 'debug')   one logger and those below it
//   logLevel('debug')                         everything
//   logLevel('warn')                          back to quiet, for named loggers too
profile 'slf4j-fallback:1.0.0'

// %%
def backend = Slf4jLogging.backend() // chosen now, so one a library brings later can't take over
if (Slf4jLogging.describe(backend) == 'no backend') {
    throw new IllegalStateException(Slf4jLogging.TOO_LATE)
}
Slf4jLogging.set('', 'warn')
"SLF4J logs warnings and errors with ${Slf4jLogging.describe(backend)}; logLevel('org.example', 'debug') shows more"
