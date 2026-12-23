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
// Pre-warms the Grape cache at Binder image-build time for the headline
// notebooks (whisky, iris and houseprices use Smile 7 and its Vega-Lite plots).
@Grab('com.github.haifengl:smile-core:7.4.0')
@Grab('com.github.haifengl:smile-plot:7.4.0')
@Grab('org.slf4j:slf4j-simple:2.0.20')
import smile.clustering.KMeans
import smile.plot.vega.View

println "Grape cache warmed: ${KMeans.name} and ${View.name} resolvable"
