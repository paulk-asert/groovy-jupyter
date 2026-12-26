#!/bin/sh
# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements.  See the NOTICE file distributed with
# this work for additional information regarding copyright ownership.
# The ASF licenses this file to You under the Apache License, Version 2.0
# (the "License"); you may not use this file except in compliance with
# the License.  You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Logs the power used by the CPU, GPU and Neural Engine for neural-engine.ipynb to read.
# Run it in a terminal, and leave it going while the notebook runs:
#
#     sh ane/watts.sh [minutes, 30 if not given]
#
# Only Apple's powermetrics runs as root. It stops by itself, or with Ctrl-C.

minutes=${1:-30}
csv="$(cd "$(dirname "$0")/.." && pwd)/models/ane/watts.csv"
mkdir -p "$(dirname "$csv")"
sudo -v || exit 1
echo "Logging to $csv for $minutes minutes; Ctrl-C to stop"
sudo -n powermetrics --samplers cpu_power,gpu_power,ane_power \
        --sample-rate 200 --sample-count $((minutes * 300)) --buffer-size 1 |
    /usr/bin/perl -MTime::HiRes=time -ne '
        BEGIN { open($out, ">", shift @ARGV) or die $!; $out->autoflush(1); $| = 1;
                print $out "end_ms,length_ms,cpu_mW,gpu_mW,ane_mW\n" }
        sub row { return unless defined $w{CPU};
            print $out join(",", $end, $length, map { $w{$_} // 0 } qw(CPU GPU ANE)), "\n";
            printf "\r%6d samples   CPU %6d mW   GPU %6d mW   Neural Engine %6d mW ", ++$n, map { $w{$_} // 0 } qw(CPU GPU ANE);
            %w = () }
        if (/\(([\d.]+)ms elapsed\)/) { row(); $length = $1; $end = int(time * 1000) }
        $w{$1} = $2 if /^(CPU|GPU|ANE) Power:\s+(\d+) mW/;
        END { row(); print $n ? "\n" : "No power figures found: powermetrics may have changed its output\n" }
    ' "$csv"
