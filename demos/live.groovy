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
// %demo height=640 typing=12
// %%
langs = [[name: 'Groovy', born: 2003],
         [name: 'Java', born: 1995],
         [name: 'Kotlin', born: 2011]]
GQ { from l in langs orderby l.born select l.name, l.born }
// %%
progress(40, 'Working') { sleep 40 }
// %% pause=1500
bars = { t -> "<svg xmlns='http://www.w3.org/2000/svg' " +
  "width='520' height='130'>" + (0..<40).collect { i ->
    def h = 60 + 55 * Math.sin(i / 4 + t)
    "<rect x='${i * 13}' y='${125 - h}' width='10' " +
    "height='$h' fill='hsl(${200 + i * 3},70%,50%)'/>"
  }.join() + '</svg>' }
id = displaySvg(bars(0))
90.times { updateSvg(id, bars(it / 8)); sleep 40 }
HIDDEN
