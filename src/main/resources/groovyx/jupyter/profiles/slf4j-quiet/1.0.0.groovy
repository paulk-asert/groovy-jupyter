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
// SLF4J logging at warnings and errors, and logLevel(...) to show more while you look into something
//
// Many libraries log through SLF4J, which needs a separate backend to write anything: without one it
// prints "No SLF4J providers were found", and with some it prints debug messages. Best loaded first,
// before the libraries; loaded later, it uses what's there. If nothing is there, it brings slf4j-simple,
// at the version that suits the SLF4J API on the classpath. A backend that was there already, or that
// a library brings later, is set to warnings:
//   slf4j-simple, Logback, Log4j 2, Log4j 1 (or reload4j), and java.util.logging (slf4j-jdk14)
// Once a library has logged, SLF4J has chosen its backend for the session. If that was none, this
// can't help: restart the kernel and load it first.
//
//   logLevel('org.apache.parquet', 'debug')   one logger and those below it
//   logLevel('debug')                         everything
//   logLevel('warn')                          back to quiet, for named loggers too
// Levels: trace, debug, info, warn, error, off. slf4j-simple loggers change even once created.

/** What logLevel needs from whichever backend SLF4J uses. */
class Slf4jQuiet {
    static final List<String> LEVELS = ['trace', 'debug', 'info', 'warn', 'error', 'off']
    private static final Map<String, Object> JUL_LOGGERS = [:] // java.util.logging only holds loggers weakly
    private static final Set<String> NAMED = [] as Set // loggers given a level of their own

    static ClassLoader loader() { groovyx.jupyter.GroovyEvaluator.current().classLoader }

    static Class loggerFactory(boolean initialize = true) {
        Class.forName('org.slf4j.LoggerFactory', initialize, loader())
    }

    static boolean isVersion2(Class factory) { factory.declaredMethods.any { it.name == 'getProvider' } }

    /** Nonzero once SLF4J has chosen its backend. */
    static int state(Class factory) {
        def field = factory.getDeclaredField('INITIALIZATION_STATE')
        field.accessible = true
        field.get(null) as int
    }

    static boolean hasBackend(Class factory) {
        isVersion2(factory)
                ? loader().getResources('META-INF/services/org.slf4j.spi.SLF4JServiceProvider').hasMoreElements()
                : loader().getResource('org/slf4j/impl/StaticLoggerBinder.class') != null
    }

    /** The backend SLF4J chose, choosing now if it hasn't yet. */
    static Object backend() { loggerFactory().getILoggerFactory() }

    static String describe(Object backend) {
        switch (backend.class.name) {
            case ~/.*\.SimpleLoggerFactory/: return 'slf4j-simple'
            case 'ch.qos.logback.classic.LoggerContext': return 'Logback'
            case ~/org\.apache\.logging\..*/: return 'Log4j 2'
            case ~/.*(Log4j|Reload4j)LoggerFactory/: return 'Log4j 1'
            case ~/.*JDK14LoggerFactory/: return 'java.util.logging'
            case ~/.*NOPLoggerFactory/: return 'no backend'
        }
        backend.class.name
    }

    static String set(String name, String level) {
        level = level.toLowerCase()
        if (!(level in LEVELS)) {
            throw new IllegalArgumentException("unknown level '$level': use one of ${LEVELS.join(', ')}")
        }
        def backend = backend()
        def what = describe(backend)
        if (what == 'no backend') {
            throw new IllegalStateException('SLF4J has no backend in this session, so nothing is logged: ' +
                    "restart the kernel and load profile 'slf4j-quiet' before the libraries")
        }
        if (name) {
            NAMED << name
        } else { // a level for all replaces those given to named loggers
            NAMED.each { apply(backend, what, it, null) }
            NAMED.clear()
        }
        apply(backend, what, name, level)
        "${name ?: 'all loggers'}: $level ($what)"
    }

    /** Sets name's level, or with level null lets it follow its parent's again. */
    private static void apply(Object backend, String what, String name, String level) {
        switch (what) {
            case 'slf4j-simple': simple(backend, name, level); break
            case 'Logback':
                backend.getLogger(name ?: 'ROOT').level = level ? loader().loadClass('ch.qos.logback.classic.Level').toLevel(level) : null
                break
            case 'Log4j 2':
                // Log4j's own Configurator picks the context from its caller, which here is Groovy's runtime: the kernel's
                def context = loader().loadClass('org.apache.logging.log4j.core.LoggerContext').getContext(loader(), false, null)
                def config = context.configuration
                def log4jLevel = level ? loader().loadClass('org.apache.logging.log4j.Level').toLevel(level) : null
                if (!name) {
                    config.rootLogger.level = log4jLevel
                } else if (config.getLoggerConfig(name).name == name) {
                    level ? (config.getLoggerConfig(name).level = log4jLevel) : config.removeLogger(name)
                } else if (level) {
                    def loggerConfig = loader().loadClass('org.apache.logging.log4j.core.config.LoggerConfig')
                    config.addLogger(name, loggerConfig.newInstance(name, log4jLevel, true))
                }
                context.updateLoggers()
                break
            case 'Log4j 1':
                def logger = loader().loadClass('org.apache.log4j.Logger')
                def root = logger.rootLogger
                if (!root.allAppenders.hasMoreElements()) { // else log4j only complains that it has nowhere to write
                    loader().loadClass('org.apache.log4j.BasicConfigurator').configure()
                }
                (name ? logger.getLogger(name) : root).level = level ? loader().loadClass('org.apache.log4j.Level').toLevel(level) : null
                break
            case 'java.util.logging':
                def julLevel = level ? java.util.logging.Level.parse([trace: 'FINEST', debug: 'FINE', info: 'INFO', warn: 'WARNING',
                                                                      error: 'SEVERE', off: 'OFF'][level]) : null
                def logger = JUL_LOGGERS.computeIfAbsent(name) { java.util.logging.Logger.getLogger(it) }
                logger.level = julLevel
                java.util.logging.Logger.getLogger('').handlers.each { it.level = java.util.logging.Level.ALL }
                break
            default:
                throw new UnsupportedOperationException("logLevel doesn't know SLF4J's backend $what")
        }
    }

    /** slf4j-simple reads a logger's level once, when it's made, so this sets the ones made already too. */
    private static void simple(Object backend, String name, String level) {
        def loggerClass = loader().loadClass(backend.class.package.name + '.SimpleLogger')
        def config = field(loggerClass, 'CONFIG_PARAMS').get(null)
        def toLevel = { String text ->
            def method = config.class.getDeclaredMethod('stringToLevel', String)
            method.accessible = true
            method.invoke(null, text) as int
        }
        if (name) { // for loggers made later
            level ? System.setProperty("org.slf4j.simpleLogger.log.$name", level) : System.clearProperty("org.slf4j.simpleLogger.log.$name")
        } else {
            // not the defaultLogLevel property, which the kernel's own logging reads too
            field(config.class, 'defaultLogLevel').set(config, toLevel(level))
        }
        def compute = loggerClass.getDeclaredMethod('recursivelyComputeLevelString')
        compute.accessible = true
        def current = field(loggerClass, 'currentLogLevel')
        field(backend.class, 'loggerMap').get(backend).values().each { logger ->
            String text = compute.invoke(logger)
            current.set(logger, text ? toLevel(text) : field(config.class, 'defaultLogLevel').get(config))
        }
    }

    private static java.lang.reflect.Field field(Class type, String name) {
        def field = type.getDeclaredField(name)
        field.accessible = true
        field
    }
}

/** Sets the level for a logger and those below it, e.g. logLevel('org.apache.parquet', 'debug'), or for all. */
String logLevel(String name = '', String level) {
    Slf4jQuiet.set(name, level)
}

// %%
def loader = this.class.classLoader
def version = null // of slf4j-simple to bring, if there's no backend
if (loader.getResource('org/slf4j/LoggerFactory.class') == null) {
    version = '2.0.20'
} else {
    def factory = Slf4jQuiet.loggerFactory(false)
    if (Slf4jQuiet.state(factory) == 0 && !Slf4jQuiet.hasBackend(factory)) {
        version = Slf4jQuiet.isVersion2(factory) ? '2.0.20' : '1.7.36'
    }
}
if (version) {
    groovy.grape.Grape.grab(classLoader: loader, group: 'org.slf4j', module: 'slf4j-simple', version: version)
}
def backend = Slf4jQuiet.backend() // chosen now, so one a library brings later can't take over
logLevel('warn')
"SLF4J logs warnings and errors with ${Slf4jQuiet.describe(backend)}${version ? " $version" : ''}; " +
        "logLevel('org.example', 'debug') shows more"
