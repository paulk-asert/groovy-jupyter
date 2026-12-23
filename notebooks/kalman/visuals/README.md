<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Kalman notebook and blog post visuals

Scripts for the confidence circles and the kart race animation in the
[Kalman filter blog post](https://groovy.apache.org/blog/groovy-kalman), made from the same code and
seeds as [`kalman.ipynb`](../../kalman.ipynb), which shows them too, as `confidence.svg` and `kart-race.gif`:

```
groovy kalman_data.groovy                                       # JDK 21+; writes kalman-data.json
python3 kalman_confidence.py kalman-data.json kalman_confidence.svg
python3 kalman_race.py kalman-data.json kalman_race.gif          # needs Pillow
```

`kalman_data.groovy` prints the typical errors, which should match the notebook's: 15.7, 5.3 and 2.5 pixels for the
turnip, and 11.4, 7.1 and 5.7 for the kart.
