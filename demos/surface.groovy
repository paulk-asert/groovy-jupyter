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
// %demo height=620 typing=20
// %%
profile 'plotly'
// %% wait=.js-plotly-plot drag=.js-plotly-plot:-180,120 pause=1500
z = (0..60).collect { i -> (0..60).collect { j ->
  def r = Math.hypot(i - 30, j - 30) / 3
  Math.cos(r) * Math.exp(-r / 5)
} }
displayPlotly([type: 'surface', z: z, showscale: false],
              [height: 380])
HIDDEN
