#!/usr/bin/env bash
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.

# Runs the spark-connect notebook on the kernel's zip and Spark's own server, in Docker: see README.md.
#   spark-connect-test/run.sh [kernelspec.zip]
set -euo pipefail
cd "$(dirname "$0")/.."

zips=(build/distributions/groovy-jupyter-kernelspec-*.zip)
if [ $# -gt 0 ]; then zips=("$1"); fi
if [ ${#zips[@]} -ne 1 ] || [ ! -f "${zips[0]}" ]; then
    echo "There should be one kernelspec zip to test, but there's: ${zips[*]}. Make one with ./gradlew kernelSpecZip, or name one" >&2
    exit 1
fi

# the server is Spark's at the profile's version, so a new profile is tested against its own
profile=$(ls src/main/resources/groovyx/jupyter/profiles/spark-connect/*.groovy | sort -V | tail -1)
image="spark:$(basename "$profile" .groovy)-scala2.13-java25-ubuntu"
port=${PORT:-15002}
name=spark-connect-test-$port
work=$PWD/build/$name
notebooks=$PWD/notebooks
rm -rf "$work"
mkdir -p "$work/classes"

finish() {
    docker logs "$name" > "$work/server.log" 2>&1 || true
    docker rm -f "$name" > /dev/null 2>&1 || true
}
trap finish EXIT

# as the notebook says: its folder is at the same path in the container, because the server reads the files
docker run -d --name "$name" -p "127.0.0.1:$port:15002" -e SPARK_NO_DAEMONIZE=1 \
    -v "$notebooks:$notebooks:ro" "$image" /opt/spark/sbin/start-connect-server.sh > /dev/null

# the kernel's zip, installed as its instructions say, but where only this test sees it
python3 -m venv "$work/python"
"$work/python/bin/pip" install -q --disable-pip-version-check -r spark-connect-test/requirements.txt
"$work/python/bin/python" -m zipfile -e "${zips[0]}" "$work/unzipped"
export JUPYTER_DATA_DIR="$work/jupyter"
"$work/python/bin/jupyter-kernelspec" install "$work"/unzipped/* --user --name under-test

# Docker accepts connections before Spark is ready, so its log says when it is
for _ in $(seq 120); do
    if docker logs "$name" 2>&1 | grep -q 'Spark Connect server started'; then ready=yes; break; fi
    if [ "$(docker inspect -f '{{.State.Running}}' "$name")" != true ]; then break; fi
    sleep 1
done
if [ -z "${ready:-}" ]; then
    docker logs --tail 50 "$name" >&2
    echo "Spark's server didn't start" >&2
    exit 1
fi

# the JVM flags which the notebook says to add
export JDK_JAVA_OPTIONS="-XX:+IgnoreUnrecognizedVMOptions --add-opens=java.base/java.nio=ALL-UNNAMED \
--sun-misc-unsafe-memory-access=allow -Dgroovy.jupyter.classOutputDir=$work/classes"
export SPARK_REMOTE="sc://localhost:$port"
"$work/python/bin/python" spark-connect-test/check.py notebooks/spark-connect.ipynb under-test
