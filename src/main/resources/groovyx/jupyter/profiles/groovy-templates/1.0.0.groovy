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
// Groovy's groovy-templates module: template engines, including MarkupTemplateEngine
//
// It grabs the version of Groovy the kernel runs, so a notebook never mixes one module's
// version with another's, as @Grab with a fixed version would once the kernel is upgraded.
// The kernel already has Groovy and the modules it bundles, so the grab leaves those out.
groovy.grape.Grape.grab(classLoader: this.class.classLoader,
        group: 'org.apache.groovy', module: 'groovy-templates', version: GroovySystem.version,
        excludes: ['', '-csv', '-ginq', '-json', '-sql', '-xml', '-datetime', '-nio', '-macro'].collect { [group: 'org.apache.groovy', module: 'groovy' + it] })

// %%
import groovy.text.markup.MarkupTemplateEngine
import groovy.text.markup.TemplateConfiguration
"groovy-templates ${GroovySystem.version}: MarkupTemplateEngine, TemplateConfiguration imported"
