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

# Spark Connect test

Runs the [spark-connect](../notebooks/spark-connect.ipynb) notebook against a real server, Spark's own Docker image, and checks that
every cell gives the output saved in the notebook. That covers what the kernel's own tests can't:

* the `spark-connect` profile connects, and shows a query's result as a table
* `spark.ship` uploads a class compiled in a cell, and the server runs it

You need Docker, Python 3 and a JDK, on Linux or macOS. From the project's folder:

```
./gradlew kernelSpecZip
spark-connect-test/run.sh
```

To test another zip, such as a release's, name it after `run.sh`. `PORT=15003` before it uses another port, if you have a server on
15002 already. It installs the zip in the project's `build` folder and leaves your own Jupyter alone. The server's image is about 630 MB
to download the first time, and its container is removed at the end. Its log is kept, as `build/spark-connect-test-15002/server.log`.

The server is the version of Spark that the newest `spark-connect` profile is for. After you change the notebook, run it and save it, so
that its outputs are the ones to expect.

GitHub Actions [runs this](../.github/workflows/spark-connect.yml) for Groovy 6 and 7, when something it depends on changes.
